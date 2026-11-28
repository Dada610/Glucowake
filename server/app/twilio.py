"""Twilio Voice over plain REST (no SDK) + webhook signature validation."""
import base64
import hashlib
import hmac
from xml.sax.saxutils import escape

import httpx

from . import config

API = "https://api.twilio.com/2010-04-01/Accounts/{sid}/Calls.json"
CALL = "https://api.twilio.com/2010-04-01/Accounts/{sid}/Calls/{call}.json"


async def place_call(client: httpx.AsyncClient, to: str, twiml: str) -> str:
    """Starts an outbound call. Returns the Call SID."""
    r = await client.post(
        API.format(sid=config.TWILIO_ACCOUNT_SID),
        auth=(config.TWILIO_ACCOUNT_SID, config.TWILIO_AUTH_TOKEN),
        data={
            "To": to,
            "From": config.TWILIO_FROM_NUMBER,
            "Twiml": twiml,
            "Timeout": "45",  # ring up to 45 s before giving up
        },
        timeout=20,
    )
    if r.status_code >= 300:
        try:
            msg = r.json().get("message", r.text)
        except Exception:
            msg = r.text
        raise RuntimeError(f"Twilio {r.status_code}: {msg[:200]}")
    return r.json()["sid"]


async def end_call(client: httpx.AsyncClient, call_sid: str) -> None:
    """Stops a call that is still ringing or in progress (best effort)."""
    url = CALL.format(sid=config.TWILIO_ACCOUNT_SID, call=call_sid)
    auth = (config.TWILIO_ACCOUNT_SID, config.TWILIO_AUTH_TOKEN)
    for status in ("canceled", "completed"):
        try:
            r = await client.post(url, auth=auth, data={"Status": status}, timeout=15)
            if r.status_code < 300:
                return
        except Exception:
            pass


def alert_twiml(message: str, gather_url: str) -> str:
    """Speaks the message three times and waits for the listener to press 1."""
    msg = escape(message)
    return (
        "<Response>"
        f'<Gather numDigits="1" timeout="8" action="{escape(gather_url)}" method="POST">'
        f'<Say voice="Polly.Joanna">{msg}</Say><Pause length="1"/>'
        f'<Say voice="Polly.Joanna">{msg}</Say><Pause length="1"/>'
        f'<Say voice="Polly.Joanna">{msg}</Say>'
        "</Gather>"
        '<Say voice="Polly.Joanna">No key pressed. We will call again.</Say>'
        "</Response>"
    )


def say_twiml(message: str) -> str:
    return f'<Response><Say voice="Polly.Joanna">{escape(message)}</Say><Hangup/></Response>'


def signature_ok(url: str, params: dict[str, str], signature: str) -> bool:
    """Validates X-Twilio-Signature (HMAC-SHA1 of URL + sorted POST params, keyed by the auth token)."""
    if config.INSECURE_SKIP_TWILIO_SIGNATURE:
        return True
    if not signature or not config.TWILIO_AUTH_TOKEN:
        return False
    data = url + "".join(k + params[k] for k in sorted(params))
    digest = hmac.new(config.TWILIO_AUTH_TOKEN.encode(), data.encode(), hashlib.sha1).digest()
    expected = base64.b64encode(digest).decode()
    return hmac.compare_digest(expected, signature)
