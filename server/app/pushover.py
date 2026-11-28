"""Pushover emergency-priority alerts (repeat until acknowledged; iOS Critical Alerts capable)."""
import re

import httpx

from . import config

API = "https://api.pushover.net/1/"
KEY_RE = re.compile(r"^[A-Za-z0-9]{30}$")


def enabled() -> bool:
    return bool(config.PUSHOVER_APP_TOKEN)


async def send(client: httpx.AsyncClient, user_key: str, title: str, message: str, callback: str,
               emergency: bool = True, expire: int = 10800) -> str | None:
    """Sends an alert. Emergency messages repeat every 60 s for up to 3 h until acknowledged.
    Returns the receipt id (emergency only)."""
    data = {
        "token": config.PUSHOVER_APP_TOKEN,
        "user": user_key,
        "title": title[:250],
        "message": message[:1024],
        "priority": "2" if emergency else "1",
        "sound": "persistent",
    }
    if emergency:
        data.update(retry="60", expire=str(min(10800, max(60, expire))), callback=callback)
    r = await client.post(API + "messages.json", data=data, timeout=20)
    j = {}
    try:
        j = r.json()
    except Exception:
        pass
    if r.status_code >= 300 or j.get("status") != 1:
        raise RuntimeError("Pushover: " + "; ".join(j.get("errors", [r.text[:200]])))
    return j.get("receipt")


async def cancel(client: httpx.AsyncClient, receipt: str) -> None:
    """Stops an emergency message from repeating (best effort)."""
    try:
        await client.post(API + f"receipts/{receipt}/cancel.json", data={"token": config.PUSHOVER_APP_TOKEN},
                          timeout=15)
    except Exception:
        pass


async def validate(client: httpx.AsyncClient, user_key: str) -> str | None:
    """Returns None if the user key is valid, else an error message."""
    try:
        r = await client.post(API + "users/validate.json",
                              data={"token": config.PUSHOVER_APP_TOKEN, "user": user_key}, timeout=15)
        j = r.json()
    except Exception:
        return None  # can't check right now; don't block saving
    if j.get("status") == 1:
        return None
    return "; ".join(j.get("errors", ["invalid user key"]))
