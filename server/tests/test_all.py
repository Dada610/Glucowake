import asyncio
import base64
import hashlib
import hmac
import json
import os

import pytest
from cryptography.fernet import Fernet

os.environ.update(
    ADMIN_PASSWORD="admin-pw",
    ENCRYPTION_KEY=Fernet.generate_key().decode(),
    BASE_URL="https://gw.example.com",
    TWILIO_ACCOUNT_SID="AC123",
    TWILIO_AUTH_TOKEN="authtoken",
    TWILIO_FROM_NUMBER="+15025550000",
    DB_PATH=":memory:",
)

from app import config, crypto, db, dexcom, engine, twilio  # noqa: E402

MIN = 60.0


class Clock:
    def __init__(self):
        self.t = 1_800_000_000.0

    def __call__(self):
        return self.t

    def adv(self, minutes):
        self.t += minutes * MIN


@pytest.fixture
def env(monkeypatch):
    db.connect(":memory:")
    clock = Clock()
    monkeypatch.setattr(engine, "now", clock)
    calls, ended = [], []

    async def fake_place(client, to, twiml):
        calls.append((to, twiml))
        return f"CA{len(calls)}"

    async def fake_end(client, sid):
        ended.append(sid)

    monkeypatch.setattr(twilio, "place_call", fake_place)
    monkeypatch.setattr(twilio, "end_call", fake_end)

    readings = {"r": None, "fail": None}

    async def fake_login(client, u, p, region):
        if readings["fail"] == "auth":
            raise dexcom.DexcomError("AccountPasswordInvalid", "bad")
        return "SID"

    async def fake_latest(client, sid, region):
        return readings["r"]

    monkeypatch.setattr(dexcom, "login", fake_login)
    monkeypatch.setattr(dexcom, "latest", fake_latest)

    mid = db.create_monitor(
        name="Sara", dex_user="sara@example.com", dex_pass_enc=crypto.encrypt("pw"),
        phones=["+15025551111", "+15025552222"], started_at=clock.t, created_at=clock.t,
    )
    return dict(clock=clock, calls=calls, ended=ended, readings=readings, mid=mid)


def reading(env, value, trend="Flat", age_min=1):
    env["readings"]["r"] = dexcom.Reading(value, trend, env["clock"].t - age_min * MIN)


def tick(env):
    db.update("monitors", env["mid"], next_poll=0)
    asyncio.run(engine.tick(None))


def open_alert(env):
    return db.open_alert(env["mid"])


# ------------------------------------------------------------------ engine

def test_in_range_no_calls(env):
    reading(env, 120)
    tick(env)
    assert open_alert(env) is None and env["calls"] == []


def test_low_calls_everyone_and_repeats_until_ack(env):
    reading(env, 62, "SingleDown")
    tick(env)
    a = open_alert(env)
    assert a["kind"] == "LOW"
    assert [c[0] for c in env["calls"]] == ["+15025551111", "+15025552222"]
    assert "Sara is low: 62, falling" in env["calls"][0][1]
    assert f"{config.BASE_URL}/twilio/gather/{a['token']}" in env["calls"][0][1]

    env["clock"].adv(1)
    tick(env)
    assert len(env["calls"]) == 2  # interval is 2 min
    env["clock"].adv(1.1)
    tick(env)
    assert len(env["calls"]) == 4  # second round

    asyncio.run(engine.acknowledge(None, open_alert(env), "+15025551111"))
    assert open_alert(env) is None
    env["clock"].adv(5)
    reading(env, 64)
    tick(env)
    assert len(env["calls"]) == 4  # snoozed for 15 min

    env["clock"].adv(11)
    reading(env, 63)
    tick(env)
    assert open_alert(env)["kind"] == "LOW"  # snooze over, still low -> calls again
    assert len(env["calls"]) == 6


def test_urgent_low_breaks_snooze(env):
    reading(env, 65)
    tick(env)
    asyncio.run(engine.acknowledge(None, open_alert(env), "x"))
    env["clock"].adv(3)
    reading(env, 52, "DoubleDown")
    tick(env)
    assert open_alert(env)["kind"] == "LOW"


def test_recovery_closes_alert_and_clears_snooze(env):
    reading(env, 60)
    tick(env)
    reading(env, 85)
    env["clock"].adv(5)
    tick(env)
    assert open_alert(env) is None
    m = db.monitor(env["mid"])
    assert m["low_snooze_until"] == 0
    reading(env, 66)
    env["clock"].adv(5)
    tick(env)
    assert open_alert(env)["kind"] == "LOW"  # new drop rings again right away


def test_high_only_when_enabled(env):
    reading(env, 300, "SingleUp")
    tick(env)
    assert open_alert(env) is None
    db.update("monitors", env["mid"], high_enabled=1, high=250)
    tick(env)
    a = open_alert(env)
    assert a["kind"] == "HIGH"
    assert "Sara is high: 300, rising" in env["calls"][-1][1]
    asyncio.run(engine.acknowledge(None, a, "x"))
    env["clock"].adv(30)
    tick(env)
    assert open_alert(env) is None  # high repeat is 60 min
    env["clock"].adv(31)
    tick(env)  # reading now stale-ish? keep it fresh
    reading(env, 290)
    tick(env)
    assert open_alert(env)["kind"] == "HIGH"


def test_low_supersedes_nodata(env):
    tick(env)  # no readings at all
    env["clock"].adv(31)
    tick(env)
    assert open_alert(env)["kind"] == "NODATA"
    reading(env, 58)
    tick(env)
    assert open_alert(env)["kind"] == "LOW"


def test_nodata_resolves_when_data_returns(env):
    env["clock"].adv(31)
    tick(env)
    assert open_alert(env)["kind"] == "NODATA"
    reading(env, 110)
    tick(env)
    assert open_alert(env) is None


def test_bad_credentials_stop_logins(env):
    env["readings"]["fail"] = "auth"
    db.update("monitors", env["mid"], session_id=None)
    tick(env)
    m = db.monitor(env["mid"])
    assert m["auth_failed"] == 1 and "Dexcom" in m["last_error"]


def test_gives_up_after_max_rounds(env, monkeypatch):
    monkeypatch.setattr(config, "MAX_CALL_ROUNDS", 3)
    reading(env, 60)
    for _ in range(5):
        tick(env)
        env["clock"].adv(2.1)
        reading(env, 60)
    assert len(env["calls"]) == 6  # 3 rounds x 2 phones
    assert any("No one pressed 1" in e["text"] for e in db.events(env["mid"]))
    env["clock"].adv(15)
    reading(env, 60)
    tick(env)
    assert len(env["calls"]) == 8  # resumes after the low repeat period


def test_paused_monitor_ignored(env):
    db.update("monitors", env["mid"], enabled=0)
    reading(env, 50)
    tick(env)
    assert env["calls"] == []


def test_mmol_message(env):
    db.update("monitors", env["mid"], units=1)
    reading(env, 63)
    tick(env)
    assert "3.5 millimoles" in env["calls"][0][1]


def test_dexcom_parse():
    r = dexcom.parse({"WT": "Date(1700000000000)", "Value": 95, "Trend": "Flat"})
    assert r.value == 95 and r.trend == "Flat" and r.time == 1_700_000_000
    assert dexcom.parse({"WT": "Date(1700000000000)", "Value": 95, "Trend": 6}).trend == "SingleDown"


def test_crypto_roundtrip():
    assert crypto.decrypt(crypto.encrypt("s3cret")) == "s3cret"
    assert crypto.decrypt("garbage") == ""


# ------------------------------------------------------------------ web

@pytest.fixture
def web(env, monkeypatch):
    from fastapi.testclient import TestClient
    from app import main

    async def idle():
        await asyncio.sleep(3600)

    monkeypatch.setattr(engine, "run_forever", idle)
    monkeypatch.setattr(main.db, "connect", lambda *a, **k: None)  # keep the in-memory test DB
    with TestClient(main.app) as c:
        yield c


def sign(url, params):
    data = url + "".join(k + params[k] for k in sorted(params))
    return base64.b64encode(hmac.new(b"authtoken", data.encode(), hashlib.sha1).digest()).decode()


def test_twilio_webhook_signature_and_ack(env, web):
    reading(env, 60)
    tick(env)
    a = open_alert(env)
    url = f"{config.BASE_URL}/twilio/gather/{a['token']}"
    params = {"Digits": "1", "To": "+15025551111", "CallSid": "CA1"}

    r = web.post(f"/twilio/gather/{a['token']}", data=params, headers={"X-Twilio-Signature": "bad"})
    assert r.status_code == 403
    assert open_alert(env) is not None

    r = web.post(f"/twilio/gather/{a['token']}", data=params, headers={"X-Twilio-Signature": sign(url, params)})
    assert r.status_code == 200 and "Calls stopped" in r.text
    assert open_alert(env) is None
    assert "CA1" in env["ended"] and "CA2" in env["ended"]  # other phone hung up

    p2 = {"Digits": "5", "To": "+1"}
    r = web.post(f"/twilio/gather/{a['token']}", data=p2, headers={"X-Twilio-Signature": sign(url, p2)})
    assert "<Gather" in r.text  # wrong key: message repeats


def test_admin_login_and_pages(env, web):
    assert web.get("/", follow_redirects=False).status_code == 303
    r = web.post("/login", data={"password": "nope"})
    assert "Wrong password" in r.text
    r = web.post("/login", data={"password": "admin-pw"}, follow_redirects=False)
    assert r.status_code == 303
    web.cookies.set("gw_admin", r.cookies["gw_admin"])
    assert "Sara" in web.get("/").text
    page = web.get(f"/monitors/{env['mid']}").text
    assert "sa••••@example.com" in page and "pw" not in page.replace("pwd", "")
    assert web.get("/monitors/new").status_code == 200

    # create a person (Dexcom login is faked)
    form = {"name": "Omar", "dex_user": "omar@example.com", "dex_pass": "x", "region": "0", "units": "0",
            "low": "70", "high": "250", "low_repeat": "15", "high_repeat": "60", "nodata_enabled": "on",
            "nodata_min": "30", "call_interval": "2", "phones": "502 555 3333\n+44 7700 900123"}
    r = web.post("/monitors", data=form, follow_redirects=False)
    assert r.status_code == 303, r.text
    om = [m for m in db.monitors() if m["name"] == "Omar"][0]
    assert db.phones(om) == ["+15025553333", "+447700900123"]
    assert crypto.decrypt(om["dex_pass_enc"]) == "x"

    # validation
    bad = dict(form, phones="12", low="300")
    r = web.post("/monitors", data=bad)
    assert "Low alarm must be" in r.text and "look wrong" in r.text


def test_personal_link(env, web):
    m = db.monitor(env["mid"])
    assert web.get("/p/not-a-real-token-xxxxxxxxx").text.count("isn't valid") == 1
    page = web.get(f"/p/{m['token']}").text
    assert "Sara" in page and "Personal link" not in page
    form = {"name": "Sara", "dex_user": "sara@example.com", "dex_pass": "", "region": "0", "units": "1",
            "low": "4.0", "high": "13.9", "high_enabled": "on", "low_repeat": "15", "high_repeat": "60",
            "nodata_min": "30", "call_interval": "3", "phones": "+15025551111"}
    r = web.post(f"/p/{m['token']}/edit", data=form, follow_redirects=False)
    assert r.status_code == 303, r.text
    m2 = db.monitor(env["mid"])
    assert m2["low"] == 72 and m2["high"] == 250 and m2["units"] == 1 and m2["high_enabled"] == 1
    assert m2["nodata_enabled"] == 0 and crypto.decrypt(m2["dex_pass_enc"]) == "pw"  # password kept
    r = web.post(f"/p/{m['token']}/delete")
    assert "deleted" in r.text and db.monitor(env["mid"]) is None
