"""Background engine: polls Dexcom, decides when to alert, places and repeats phone calls."""
import asyncio
import json
import logging
import time

import httpx

from . import config, crypto, db, dexcom, pushover, twilio

log = logging.getLogger("glucowake")

MIN = 60.0
# Pushover stops retrying after 50 retries (~50 min at 60 s), so send a fresh alarm before that.
PUSH_RESEND = 45 * MIN
FIVE_MIN = 5 * MIN
FRESH = 15 * MIN  # a reading older than this is not used for alarms


def now() -> float:  # patched in tests
    return time.time()


# ---------------------------------------------------------------- formatting

TREND_WORDS = {
    "DoubleUp": "rising fast", "SingleUp": "rising", "FortyFiveUp": "rising slowly",
    "Flat": "steady", "FortyFiveDown": "falling slowly", "SingleDown": "falling",
    "DoubleDown": "falling fast",
}
TREND_ARROWS = {
    "DoubleUp": "⇈", "SingleUp": "↑", "FortyFiveUp": "↗", "Flat": "→",
    "FortyFiveDown": "↘", "SingleDown": "↓", "DoubleDown": "⇊",
}


def unit(m) -> str:
    return "mmol/L" if m["units"] == 1 else "mg/dL"


def fmt(m, mg) -> str:
    if mg is None:
        return "--"
    return f"{mg / 18.0:.1f}" if m["units"] == 1 else str(int(mg))


def spoken_unit(m) -> str:
    return "millimoles" if m["units"] == 1 else ""


def message_for(m, kind: str) -> str:
    name = m["name"]
    v = fmt(m, m["last_value"])
    trend = TREND_WORDS.get(m["last_trend"] or "", "")
    trend = f", {trend}" if trend else ""
    u = spoken_unit(m)
    u = f" {u}" if u else ""
    if kind == "LOW":
        return f"Glucose alert. {name} is low: {v}{u}{trend}. Press 1 to confirm."
    if kind == "HIGH":
        return f"Glucose alert. {name} is high: {v}{u}{trend}. Press 1 to confirm."
    if kind == "NODATA":
        mins = int((now() - (m["last_time"] or m["started_at"])) // MIN)
        return f"Glucose alert. No new readings for {name} in {mins} minutes. Check the sensor and phone. Press 1 to confirm."
    return f"This is a test call from GlucoWake for {name}. Press 1 to confirm it works."


def push_text(m, kind: str) -> tuple[str, str]:
    """Title and body for a Pushover alert."""
    name = m["name"]
    v = f"{fmt(m, m['last_value'])} {unit(m)}"
    arrow = TREND_ARROWS.get(m["last_trend"] or "", "")
    trend = TREND_WORDS.get(m["last_trend"] or "", "")
    if kind == "LOW":
        return f"{name} is LOW: {v} {arrow}".strip(), f"Glucose {v}{', ' + trend if trend else ''}. Tap Acknowledge to stop the alarm."
    if kind == "HIGH":
        return f"{name} is HIGH: {v} {arrow}".strip(), f"Glucose {v}{', ' + trend if trend else ''}. Tap Acknowledge to stop the alarm."
    if kind == "NODATA":
        mins = int((now() - (m["last_time"] or m["started_at"])) // MIN)
        return f"No readings for {name}", f"No new glucose reading in {mins} minutes. Check the sensor and phone. Tap Acknowledge to stop."
    return f"GlucoWake test for {name}", "Tap Acknowledge to confirm alerts reach this device."


def channels_text(m) -> str:
    parts = []
    if db.phones(m) and config.twilio_enabled():
        parts.append("calling " + ", ".join(db.phones(m)))
    keys = db.pushover_keys(m)
    if keys and pushover.enabled():
        parts.append(f"Pushover to {len(keys)} account(s)")
    return " and ".join(parts) or "nobody (no phones or Pushover keys set)"


# ---------------------------------------------------------------- polling

def next_poll_time(m) -> float:
    t = now()
    last = m["last_time"]
    if not last or t - last > FRESH:
        return t + FIVE_MIN
    expected = last + FIVE_MIN + 45  # Dexcom uploads ~every 5 min; allow time to reach Share
    if expected > t + MIN:
        return min(expected, t + FIVE_MIN)
    return t + 2 * MIN  # reading is late, look again soon


async def poll(client: httpx.AsyncClient, m) -> None:
    mid = m["id"]
    fields: dict = {"last_check": now()}
    try:
        if m["auth_failed"]:
            fields["last_error"] = "Sign-in failed. Fix the Dexcom username/password to resume."
            return
        password = crypto.decrypt(m["dex_pass_enc"])
        if not password:
            fields["last_error"] = "Stored password can't be decrypted (was ENCRYPTION_KEY changed?)."
            return

        async def do_login() -> str:
            try:
                sid = await dexcom.login(client, m["dex_user"], password, m["region"])
            except dexcom.DexcomError as e:
                if not e.is_http:  # wrong credentials: stop so the account doesn't get locked
                    fields["auth_failed"] = 1
                    fields["session_id"] = None
                    db.log(mid, f"Dexcom sign-in failed ({e.code}). Polling paused until credentials are updated.")
                raise
            fields["session_id"] = sid
            return sid

        sid = m["session_id"] or await do_login()
        try:
            r = await dexcom.latest(client, sid, m["region"])
        except dexcom.DexcomError as e:
            if e.is_http:
                raise
            r = await dexcom.latest(client, await do_login(), m["region"])  # session expired
        if r:
            fields.update(last_value=r.value, last_trend=r.trend, last_time=r.time)
        fields["last_error"] = ""
    except dexcom.DexcomError as e:
        fields["last_error"] = f"Dexcom: {e}"
    except Exception as e:  # network etc.
        fields["last_error"] = f"Network error: {type(e).__name__}"
    finally:
        db.update("monitors", mid, **fields)
        m2 = db.monitor(mid)
        if m2:
            db.update("monitors", mid, next_poll=next_poll_time(m2))


# ---------------------------------------------------------------- deciding

def wanted_alert(m) -> str | None:
    """Which alert the current state calls for (ignoring any open alert). Also clears stale snoozes."""
    t = now()
    v = m["last_value"]
    fresh = bool(m["last_time"]) and t - m["last_time"] <= FRESH
    upd = {}
    if fresh and v >= m["low"] and (m["low_snooze_until"] or m["low_snoozed_urgent"]):
        upd.update(low_snooze_until=0, low_snoozed_urgent=0)
    if fresh and (not m["high_enabled"] or v < m["high"]) and m["high_snooze_until"]:
        upd.update(high_snooze_until=0)
    if upd:
        db.update("monitors", m["id"], **upd)
        m = db.monitor(m["id"])

    if fresh and v < m["low"]:
        urgent = v < m["urgent_low"]
        snoozed = t < m["low_snooze_until"] and not (urgent and not m["low_snoozed_urgent"])
        return None if snoozed else "LOW"
    if fresh and m["high_enabled"] and v >= m["high"]:
        return None if t < m["high_snooze_until"] else "HIGH"
    if not fresh and m["nodata_enabled"]:
        ref = max(m["last_time"] or 0, m["started_at"])
        if t - ref > m["nodata_min"] * MIN and t >= m["nodata_snooze_until"]:
            return "NODATA"
    return None


def condition_cleared(m, kind: str) -> bool:
    t = now()
    fresh = bool(m["last_time"]) and t - m["last_time"] <= FRESH
    v = m["last_value"]
    if kind == "LOW":
        return fresh and v >= m["low"]
    if kind == "HIGH":
        return fresh and (not m["high_enabled"] or v < m["high"])
    if kind == "NODATA":
        return fresh or not m["nodata_enabled"]
    return False


def open_new_alert(m, kind: str) -> int:
    aid = db.run(
        "INSERT INTO alerts (monitor_id, kind, token, started_at, value, next_call_at) VALUES (?, ?, ?, ?, ?, ?)",
        m["id"], kind, db.new_token(), now(), m["last_value"], now(),
    )
    label = {"LOW": "Low", "HIGH": "High", "NODATA": "No data"}[kind]
    val = f" at {fmt(m, m['last_value'])} {unit(m)}" if kind != "NODATA" else ""
    db.log(m["id"], f"{label} alert started{val}. Alerting: {channels_text(m)}.")
    return aid


async def stop_ringing(client: httpx.AsyncClient | None, alert) -> None:
    """Hangs up calls and stops Pushover repeats for this alert."""
    if not client:
        return
    a = db.one("SELECT * FROM alerts WHERE id = ?", alert["id"]) or alert
    for sid in json.loads(a["call_sids"] or "[]"):
        await twilio.end_call(client, sid)
    for receipt in json.loads(a["push_receipts"] or "[]"):
        await pushover.cancel(client, receipt)


async def close_alert(client: httpx.AsyncClient | None, alert, reason: str) -> None:
    db.update("alerts", alert["id"], closed_at=now(), close_reason=reason)
    await stop_ringing(client, alert)


async def check(client: httpx.AsyncClient | None, m) -> None:
    """Opens/closes alerts for one monitor based on its latest state."""
    if not m["enabled"]:
        return
    a = db.open_alert(m["id"])
    want = wanted_alert(m)
    m = db.monitor(m["id"])
    if a:
        if condition_cleared(m, a["kind"]):
            await close_alert(client, a, "resolved")
            db.log(m["id"], f"{a['kind'].title()} alert resolved before anyone confirmed (now {fmt(m, m['last_value'])}).")
            a = None
        elif want == "LOW" and a["kind"] != "LOW":
            await close_alert(client, a, "superseded")
            a = None
    if not a and want:
        open_new_alert(m, want)


# ---------------------------------------------------------------- calling

async def send_pushover(client: httpx.AsyncClient, m, alert, kind: str) -> int:
    if not pushover.enabled():
        return 0
    title, body = push_text(m, kind)
    cb = f"{config.BASE_URL}/pushover/ack/{alert['token']}"
    receipts = []
    for key in db.pushover_keys(m):
        try:
            r = await pushover.send(client, key, title, body, cb, expire=300 if kind == "TEST" else 10800)
            if r:
                receipts.append(r)
        except Exception as e:
            db.log(m["id"], f"Pushover to {key[:5]}… failed: {e}")
    if receipts:
        fresh = db.one("SELECT push_receipts FROM alerts WHERE id = ?", alert["id"])
        old = json.loads((fresh or alert)["push_receipts"] or "[]")
        db.update("alerts", alert["id"], push_receipts=json.dumps((old + receipts)[-20:]), push_sent_at=now())
    return len(receipts)


async def call_round(client: httpx.AsyncClient, m, alert) -> None:
    rounds = alert["rounds"] + 1
    interval = max(1, m["call_interval"]) * MIN
    if rounds > config.MAX_CALL_ROUNDS:
        db.update("alerts", alert["id"], closed_at=now(), close_reason="gave_up")
        await stop_ringing(client, alert)
        apply_snooze(m, alert["kind"])
        db.log(m["id"], f"No one confirmed after {config.MAX_CALL_ROUNDS} rounds. "
                        f"Pausing, then alerting again if it's still happening.")
        return
    db.update("alerts", alert["id"], rounds=rounds, next_call_at=now() + interval)

    # Pushover repeats on its own every 60 s until acknowledged, so send it once per alert,
    # then again every PUSH_RESEND because Pushover stops retrying after 50 tries.
    pushed = 0
    if rounds == 1:
        pushed = await send_pushover(client, m, alert, alert["kind"])
    elif alert["push_sent_at"] and now() - alert["push_sent_at"] >= PUSH_RESEND:
        for receipt in json.loads(alert["push_receipts"] or "[]"):
            await pushover.cancel(client, receipt)
        pushed = await send_pushover(client, m, alert, alert["kind"])
        if pushed:
            db.log(m["id"], f"Still not confirmed. Sent a fresh Pushover alarm to {pushed} user(s).")

    phones = db.phones(m) if config.twilio_enabled() else []
    sids = []
    if phones:
        gather_url = f"{config.BASE_URL}/twilio/gather/{alert['token']}"
        twiml = twilio.alert_twiml(message_for(m, alert["kind"]), gather_url)
        for p in phones:
            try:
                sids.append(await twilio.place_call(client, p, twiml))
            except Exception as e:
                db.log(m["id"], f"Call to {p} failed: {e}")
        if sids:
            fresh = db.one("SELECT call_sids FROM alerts WHERE id = ?", alert["id"])
            old = json.loads(fresh["call_sids"] or "[]")
            db.update("alerts", alert["id"], call_sids=json.dumps((old + sids)[-20:]))
    if rounds == 1:
        db.log(m["id"], f"Round 1: {len(sids)} call(s), {pushed} Pushover alert(s) sent.")
    elif sids and rounds % 5 == 0:
        db.log(m["id"], f"Call round {rounds} placed to {len(sids)} phone(s).")


async def test_call(client: httpx.AsyncClient, m) -> int:
    aid = db.run(
        "INSERT INTO alerts (monitor_id, kind, token, started_at, rounds) VALUES (?, 'TEST', ?, ?, 1)",
        m["id"], db.new_token(), now(),
    )
    a = db.one("SELECT * FROM alerts WHERE id = ?", aid)
    n = 0
    if config.twilio_enabled():
        twiml = twilio.alert_twiml(message_for(m, "TEST"), f"{config.BASE_URL}/twilio/gather/{a['token']}")
        for p in db.phones(m):
            try:
                await twilio.place_call(client, p, twiml)
                n += 1
            except Exception as e:
                db.log(m["id"], f"Test call to {p} failed: {e}")
    pushed = await send_pushover(client, m, a, "TEST")
    db.log(m["id"], f"Test sent: {n} call(s), {pushed} Pushover alert(s).")
    return n + pushed


def apply_snooze(m, kind: str) -> None:
    t = now()
    if kind == "LOW":
        db.update("monitors", m["id"], low_snooze_until=t + m["low_repeat"] * MIN,
                  low_snoozed_urgent=int((m["last_value"] or 999) < m["urgent_low"]))
    elif kind == "HIGH":
        db.update("monitors", m["id"], high_snooze_until=t + m["high_repeat"] * MIN)
    elif kind == "NODATA":
        db.update("monitors", m["id"], nodata_snooze_until=t + m["nodata_min"] * MIN)


async def acknowledge(client: httpx.AsyncClient | None, alert, by: str) -> None:
    """Someone pressed 1: stop calling and snooze this kind of alert."""
    if alert["closed_at"] is not None:
        return
    t = now()
    db.update("alerts", alert["id"], ack_at=t, ack_by=by, closed_at=t, close_reason="acknowledged")
    m = db.monitor(alert["monitor_id"])
    if not m:
        return
    kind = alert["kind"]
    apply_snooze(m, kind)
    if kind != "TEST":
        db.log(m["id"], f"{kind.title()} alert confirmed by {by}. Alerts stopped.")
    else:
        db.log(m["id"], f"Test confirmed by {by}.")
    await stop_ringing(client, alert)  # hang up other phones, stop other Pushover repeats


# ---------------------------------------------------------------- loop

async def tick(client: httpx.AsyncClient) -> None:
    t = now()
    for m in db.monitors():
        if not m["enabled"]:
            continue
        if m["next_poll"] <= t:
            await poll(client, m)
            m = db.monitor(m["id"])
        await check(client, m)
        a = db.open_alert(m["id"])
        if a and a["next_call_at"] <= now():
            await call_round(client, db.monitor(m["id"]), a)


async def run_forever() -> None:
    async with httpx.AsyncClient() as client:
        while True:
            try:
                await tick(client)
            except Exception:
                log.exception("tick failed")
            await asyncio.sleep(config.TICK_SECONDS)
