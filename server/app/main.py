"""GlucoWake Call — web app + background engine."""
import asyncio
import hmac
import json
import logging
import re
import time
from contextlib import asynccontextmanager
from pathlib import Path

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import HTMLResponse, PlainTextResponse, RedirectResponse, Response
from fastapi.templating import Jinja2Templates
from itsdangerous import BadSignature, URLSafeTimedSerializer

from . import config, crypto, db, dexcom, engine, pushover, twilio

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("glucowake")

TEMPLATES = Jinja2Templates(directory=str(Path(__file__).parent / "templates"))
COOKIE = "gw_admin"
REGIONS = ["United States", "Outside US", "Japan"]


@asynccontextmanager
async def lifespan(app: FastAPI):
    db.connect()
    miss = config.missing()
    if miss:
        log.warning("Missing settings: %s", ", ".join(miss))
    task = None
    if not config.missing():
        task = asyncio.create_task(engine.run_forever())
    app.state.http = httpx.AsyncClient()
    yield
    if task:
        task.cancel()
    await app.state.http.aclose()


app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)


# ---------------------------------------------------------------- template helpers

def ago(ts) -> str:
    if not ts:
        return "never"
    m = int((time.time() - ts) // 60)
    if m <= 0:
        return "just now"
    if m < 60:
        return f"{m} min ago"
    return f"{m // 60} h {m % 60} min ago"


def status_of(m) -> dict:
    """Display state for a monitor card."""
    a = db.open_alert(m["id"])
    fresh = bool(m["last_time"]) and time.time() - m["last_time"] <= engine.FRESH
    v = m["last_value"]
    color = "muted"
    if fresh and v is not None:
        color = "red" if v < m["low"] else ("amber" if m["high_enabled"] and v >= m["high"] else "ok")
    if not m["enabled"]:
        pill = ("Paused", "muted")
    elif a:
        pill = ({"LOW": "Alerting · Low", "HIGH": "Alerting · High", "NODATA": "Alerting · No data"}[a["kind"]], "red")
    elif m["auth_failed"] or m["last_error"]:
        pill = ("Needs attention", "amber")
    else:
        pill = ("Monitoring", "green")
    return {
        "value": engine.fmt(m, v) if v is not None else "--",
        "arrow": engine.TREND_ARROWS.get(m["last_trend"] or "", ""),
        "unit": engine.unit(m),
        "color": color,
        "ago": ago(m["last_time"]),
        "pill": pill,
        "alert": a,
    }


TEMPLATES.env.globals.update(ago=ago, status_of=status_of, fmt=engine.fmt, unit=engine.unit,
                             phones=db.phones, pushover_keys=db.pushover_keys, REGIONS=REGIONS,
                             twilio_on=config.twilio_enabled, pushover_on=pushover.enabled)


def render(request: Request, name: str, **ctx) -> HTMLResponse:
    return TEMPLATES.TemplateResponse(request, name, {"missing": config.missing(), **ctx})


# ---------------------------------------------------------------- admin auth

def _serializer() -> URLSafeTimedSerializer:
    return URLSafeTimedSerializer(config.SESSION_SECRET or "unset", salt="admin")


def is_admin(request: Request) -> bool:
    c = request.cookies.get(COOKIE)
    if not c or not config.ADMIN_PASSWORD:
        return False
    try:
        return _serializer().loads(c, max_age=60 * 60 * 24 * 30) == "admin"
    except BadSignature:
        return False


def need_admin(request: Request) -> RedirectResponse | None:
    return None if is_admin(request) else RedirectResponse("/login", status_code=303)


@app.get("/login", response_class=HTMLResponse)
async def login_page(request: Request):
    return render(request, "login.html", error=None)


@app.post("/login")
async def login(request: Request):
    form = await request.form()
    pw = str(form.get("password", ""))
    if config.ADMIN_PASSWORD and hmac.compare_digest(pw, config.ADMIN_PASSWORD):
        r = RedirectResponse("/", status_code=303)
        r.set_cookie(COOKIE, _serializer().dumps("admin"), max_age=60 * 60 * 24 * 30,
                     httponly=True, secure=config.BASE_URL.startswith("https"), samesite="lax")
        return r
    await asyncio.sleep(1.5)  # slow down guessing
    return render(request, "login.html", error="Wrong password.")


@app.post("/logout")
async def logout():
    r = RedirectResponse("/login", status_code=303)
    r.delete_cookie(COOKIE)
    return r


# ---------------------------------------------------------------- form handling

def parse_phones(text: str) -> tuple[list[str], list[str]]:
    good, bad = [], []
    for raw in re.split(r"[\n,;]+", text or ""):
        raw = raw.strip()
        if not raw:
            continue
        digits = re.sub(r"\D", "", raw)
        if raw.startswith("+"):
            p = "+" + digits
        elif len(digits) == 10:
            p = "+1" + digits
        elif len(digits) == 11 and digits.startswith("1"):
            p = "+" + digits
        else:
            p = "+" + digits
        (good if re.fullmatch(r"\+\d{8,15}", p) else bad).append(p if re.fullmatch(r"\+\d{8,15}", p) else raw)
    return list(dict.fromkeys(good)), bad


def _num(form, key, default=None):
    try:
        return float(str(form.get(key, "")).replace(",", ".").strip())
    except ValueError:
        return default


async def read_form(request: Request, existing=None) -> tuple[dict, list[str]]:
    f = await request.form()
    errors: list[str] = []
    units = 1 if str(f.get("units")) == "1" else 0
    to_mg = (lambda x: round(x * 18)) if units == 1 else (lambda x: round(x))

    name = str(f.get("name", "")).strip()[:60]
    dex_user = str(f.get("dex_user", "")).strip()
    dex_pass = str(f.get("dex_pass", ""))
    region = int(f.get("region", 0) or 0) if str(f.get("region", "0")) in ("0", "1", "2") else 0

    low = _num(f, "low")
    high = _num(f, "high")
    high_enabled = f.get("high_enabled") == "on"
    nodata_enabled = f.get("nodata_enabled") == "on"

    if not name:
        errors.append("Enter a name.")
    if not dex_user:
        errors.append("Enter the Dexcom username, email, or phone.")
    creds_changed = existing is None or dex_user != existing["dex_user"] or bool(dex_pass) or region != existing["region"]
    if not dex_pass and (existing is None or dex_user != existing["dex_user"]):
        errors.append("Enter the Dexcom password.")
    low_mg = to_mg(low) if low is not None else None
    if low_mg is None or not 40 <= low_mg <= 250:
        errors.append("Low alarm must be 40–250 mg/dL (2.2–13.9 mmol/L).")
    high_mg = to_mg(high) if high is not None else (existing["high"] if existing else 250)
    if high_enabled:
        if not 120 <= high_mg <= 400:
            errors.append("High alarm must be 120–400 mg/dL (6.7–22.2 mmol/L).")
        elif low_mg and high_mg <= low_mg + 20:
            errors.append("High alarm must be well above the low alarm.")
    phone_list, bad = parse_phones(str(f.get("phones", "")))
    if bad:
        errors.append("These phone numbers look wrong: " + ", ".join(bad))
    keys = list(dict.fromkeys(k.strip() for k in re.split(r"[\s,;]+", str(f.get("pushover_keys", ""))) if k.strip()))
    bad_keys = [k for k in keys if not pushover.KEY_RE.match(k)]
    if bad_keys:
        errors.append("Pushover user keys are 30 letters and numbers. These look wrong: " + ", ".join(bad_keys))
    if config.PUSHOVER_APP_TOKEN and config.PUSHOVER_APP_TOKEN in keys:
        errors.append("That's this server's Pushover API Token, not a User Key. Each person's User Key is shown "
                      "at the top of pushover.net after they sign in (or in the Pushover app's settings).")
    if phone_list and not config.twilio_enabled():
        errors.append("Phone calls aren't set up on this server (no Twilio settings). Remove the phone numbers or use Pushover.")
    if keys and not pushover.enabled():
        errors.append("Pushover isn't set up on this server (no PUSHOVER_APP_TOKEN). Remove the keys or use phone calls.")
    if not phone_list and not keys:
        errors.append("Add at least one phone number or Pushover user key to alert.")

    def clamp(key, lo, hi, default):
        v = _num(f, key)
        return int(min(hi, max(lo, v))) if v is not None else default

    fields = dict(
        name=name, dex_user=dex_user, region=region, units=units,
        low=low_mg or 70, high=high_mg if 120 <= (high_mg or 0) <= 400 else 250, high_enabled=int(high_enabled),
        low_repeat=clamp("low_repeat", 5, 120, 15), high_repeat=clamp("high_repeat", 15, 240, 60),
        nodata_enabled=int(nodata_enabled), nodata_min=clamp("nodata_min", 15, 240, 30),
        call_interval=clamp("call_interval", 1, 10, 2), phones=phone_list, pushover_keys=keys,
    )
    if dex_pass:
        fields["_password"] = dex_pass
    fields["_creds_changed"] = creds_changed
    return fields, errors


async def verify_and_store(request: Request, fields: dict, existing=None) -> tuple[int | None, list[str]]:
    """Checks the Dexcom sign-in when credentials changed, then creates/updates the monitor."""
    import json
    password = fields.pop("_password", None) or (crypto.decrypt(existing["dex_pass_enc"]) if existing else "")
    creds_changed = fields.pop("_creds_changed")
    phones = fields.pop("phones")
    keys = fields.pop("pushover_keys")
    known = set(db.pushover_keys(existing)) if existing else set()
    for k in keys:
        if k not in known:
            err = await pushover.validate(request.app.state.http, k)
            if err:
                return None, [f"Pushover rejected the user key {k[:5]}…: {err}. Check that you copied the person's "
                              "User Key (top of pushover.net after signing in), not an API Token."]
    session_id = existing["session_id"] if existing else None
    if creds_changed:
        try:
            session_id = await dexcom.login(request.app.state.http, fields["dex_user"], password, fields["region"])
        except dexcom.DexcomError as e:
            if not e.is_http:
                return None, ["Dexcom rejected this sign-in. Use the account of the person wearing the sensor "
                              "(not a Follow account), and check the region."]
            return None, [f"Couldn't reach Dexcom right now ({e.code}). Try again in a minute."]
        except Exception:
            return None, ["Couldn't reach Dexcom right now. Try again in a minute."]

    common = dict(fields, phones=json.dumps(phones), pushover_keys=json.dumps(keys), next_poll=0, low_snooze_until=0, low_snoozed_urgent=0,
                  high_snooze_until=0, nodata_snooze_until=0, last_error="")
    if creds_changed:
        common.update(dex_pass_enc=crypto.encrypt(password), session_id=session_id, auth_failed=0,
                      started_at=time.time())
    if existing is None:
        mid = db.create_monitor(**common)
        db.log(mid, "Created.")
    else:
        mid = existing["id"]
        db.update("monitors", mid, **common)
        db.log(mid, "Settings updated.")
    return mid, []


def form_defaults(m=None) -> dict:
    if m is None:
        return dict(name="", dex_user="", region=0, units=0, low="70", high="250", high_enabled=False,
                    low_repeat=15, high_repeat=60, nodata_enabled=True, nodata_min=30, call_interval=2, phones="",
                    pushover_keys="")
    return dict(name=m["name"], dex_user=m["dex_user"], region=m["region"], units=m["units"],
                low=engine.fmt(m, m["low"]), high=engine.fmt(m, m["high"]), high_enabled=bool(m["high_enabled"]),
                low_repeat=m["low_repeat"], high_repeat=m["high_repeat"], nodata_enabled=bool(m["nodata_enabled"]),
                nodata_min=m["nodata_min"], call_interval=m["call_interval"], phones="\n".join(db.phones(m)),
                pushover_keys="\n".join(db.pushover_keys(m)))


async def echo_form(request: Request) -> dict:
    f = await request.form()
    d = {k: f.get(k, "") for k in ("name", "dex_user", "region", "units", "low", "high", "low_repeat",
                                   "high_repeat", "nodata_min", "call_interval", "phones", "pushover_keys")}
    d["region"] = int(d["region"] or 0) if str(d["region"]) in ("0", "1", "2") else 0
    d["units"] = 1 if str(d["units"]) == "1" else 0
    d["high_enabled"] = f.get("high_enabled") == "on"
    d["nodata_enabled"] = f.get("nodata_enabled") == "on"
    return d


# ---------------------------------------------------------------- admin pages

@app.get("/", response_class=HTMLResponse)
async def dashboard(request: Request):
    if r := need_admin(request):
        return r
    return render(request, "dashboard.html", monitors=db.monitors())


@app.get("/monitors/new", response_class=HTMLResponse)
async def new_monitor(request: Request):
    if r := need_admin(request):
        return r
    return render(request, "edit.html", m=None, v=form_defaults(), errors=[], action="/monitors", personal=False)


@app.post("/monitors")
async def create_monitor(request: Request):
    if r := need_admin(request):
        return r
    fields, errors = await read_form(request)
    if not errors:
        mid, errors = await verify_and_store(request, fields)
        if mid:
            return RedirectResponse(f"/monitors/{mid}", status_code=303)
    return render(request, "edit.html", m=None, v=await echo_form(request), errors=errors, action="/monitors",
                  personal=False)


def _admin_monitor(request: Request, mid: int):
    if r := need_admin(request):
        return None, r
    m = db.monitor(mid)
    if not m:
        return None, RedirectResponse("/", status_code=303)
    return m, None


@app.get("/monitors/{mid}", response_class=HTMLResponse)
async def view_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    return render(request, "monitor.html", m=m, events=db.events(mid), base=f"/monitors/{mid}", personal=False,
                  share_url=f"{config.BASE_URL}/p/{m['token']}")


@app.get("/monitors/{mid}/edit", response_class=HTMLResponse)
async def edit_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    return render(request, "edit.html", m=m, v=form_defaults(m), errors=[], action=f"/monitors/{mid}/edit",
                  personal=False)


@app.post("/monitors/{mid}/edit")
async def save_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    fields, errors = await read_form(request, m)
    if not errors:
        _, errors = await verify_and_store(request, fields, m)
        if not errors:
            return RedirectResponse(f"/monitors/{mid}", status_code=303)
    return render(request, "edit.html", m=m, v=await echo_form(request), errors=errors,
                  action=f"/monitors/{mid}/edit", personal=False)


async def _toggle(m):
    on = 0 if m["enabled"] else 1
    db.update("monitors", m["id"], enabled=on, next_poll=0, started_at=time.time())
    if not on:
        a = db.open_alert(m["id"])
        if a:
            await engine.close_alert(app.state.http, a, "paused")
    db.log(m["id"], "Monitoring resumed." if on else "Monitoring paused.")


async def _delete(m):
    a = db.open_alert(m["id"])
    if a:
        await engine.close_alert(app.state.http, a, "deleted")
    db.run("DELETE FROM monitors WHERE id = ?", m["id"])


@app.post("/monitors/{mid}/toggle")
async def toggle_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    await _toggle(m)
    return RedirectResponse(f"/monitors/{mid}", status_code=303)


@app.post("/monitors/{mid}/test")
async def test_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    await engine.test_call(request.app.state.http, m)
    return RedirectResponse(f"/monitors/{mid}", status_code=303)


@app.post("/monitors/{mid}/newlink")
async def new_link(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    db.update("monitors", mid, token=db.new_token())
    db.log(mid, "Personal link replaced; the old link no longer works.")
    return RedirectResponse(f"/monitors/{mid}", status_code=303)


@app.post("/monitors/{mid}/delete")
async def delete_monitor(request: Request, mid: int):
    m, r = _admin_monitor(request, mid)
    if r:
        return r
    await _delete(m)
    return RedirectResponse("/", status_code=303)


# ---------------------------------------------------------------- personal link pages (no admin login)

def _personal(token: str):
    return db.monitor_by_token(token) if token and len(token) >= 20 else None


@app.get("/p/{token}", response_class=HTMLResponse)
async def personal_view(request: Request, token: str):
    m = _personal(token)
    if not m:
        return render(request, "gone.html")
    return render(request, "monitor.html", m=m, events=db.events(m["id"]), base=f"/p/{token}", personal=True,
                  share_url=None)


@app.get("/p/{token}/edit", response_class=HTMLResponse)
async def personal_edit(request: Request, token: str):
    m = _personal(token)
    if not m:
        return render(request, "gone.html")
    return render(request, "edit.html", m=m, v=form_defaults(m), errors=[], action=f"/p/{token}/edit", personal=True)


@app.post("/p/{token}/edit")
async def personal_save(request: Request, token: str):
    m = _personal(token)
    if not m:
        return render(request, "gone.html")
    fields, errors = await read_form(request, m)
    if not errors:
        _, errors = await verify_and_store(request, fields, m)
        if not errors:
            return RedirectResponse(f"/p/{token}", status_code=303)
    return render(request, "edit.html", m=m, v=await echo_form(request), errors=errors, action=f"/p/{token}/edit",
                  personal=True)


@app.post("/p/{token}/toggle")
async def personal_toggle(token: str):
    m = _personal(token)
    if m:
        await _toggle(m)
    return RedirectResponse(f"/p/{token}", status_code=303)


@app.post("/p/{token}/test")
async def personal_test(request: Request, token: str):
    m = _personal(token)
    if m:
        await engine.test_call(request.app.state.http, m)
    return RedirectResponse(f"/p/{token}", status_code=303)


@app.post("/p/{token}/delete")
async def personal_delete(request: Request, token: str):
    m = _personal(token)
    if m:
        await _delete(m)
    return render(request, "gone.html", deleted=True)


# ---------------------------------------------------------------- Twilio webhook

@app.post("/twilio/gather/{token}")
async def twilio_gather(request: Request, token: str):
    form = await request.form()
    params = {k: str(v) for k, v in form.items()}
    url = f"{config.BASE_URL}/twilio/gather/{token}"
    if not twilio.signature_ok(url, params, request.headers.get("X-Twilio-Signature", "")):
        return PlainTextResponse("forbidden", status_code=403)
    a = db.alert_by_token(token)
    if a is None:
        return Response(twilio.say_twiml("This alert no longer exists. Goodbye."), media_type="application/xml")
    if params.get("Digits") == "1":
        await engine.acknowledge(request.app.state.http, a, params.get("To", "phone"))
        msg = "Confirmed. Calls stopped. Please check on them now." if a["kind"] != "TEST" else \
            "Confirmed. Your GlucoWake calls are working."
        return Response(twilio.say_twiml(msg), media_type="application/xml")
    m = db.monitor(a["monitor_id"])
    return Response(twilio.alert_twiml(engine.message_for(m, a["kind"]) if m else "Press 1 to confirm.", url),
                    media_type="application/xml")


@app.post("/pushover/ack/{token}")
async def pushover_ack(request: Request, token: str):
    """Pushover calls this when someone taps Acknowledge on an emergency alert."""
    form = await request.form()
    a = db.alert_by_token(token)
    if a is None or str(form.get("acknowledged", "1")) != "1":
        return PlainTextResponse("ok")
    receipts = set(json.loads(a["push_receipts"] or "[]"))
    if form.get("receipt") and receipts and str(form.get("receipt")) not in receipts:
        return PlainTextResponse("unknown receipt", status_code=403)
    who = str(form.get("acknowledged_by_device") or "") or "Pushover"
    await engine.acknowledge(request.app.state.http, a, f"Pushover ({who})")
    return PlainTextResponse("ok")


@app.get("/healthz")
async def healthz():
    return {"ok": True, "missing_settings": config.missing()}
