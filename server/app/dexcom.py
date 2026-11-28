"""Minimal async client for Dexcom Share (the service behind the Dexcom Follow app).

Uses the Dexcom account of the person wearing the sensor (the "publisher").
"""
import re
from dataclasses import dataclass

import httpx

BASE = [
    "https://share2.dexcom.com/ShareWebServices/Services/",   # US
    "https://shareous1.dexcom.com/ShareWebServices/Services/",  # outside US
    "https://share.dexcom.jp/ShareWebServices/Services/",      # Japan
]
APP_ID = [
    "d89443d2-327c-4a6f-89e5-496bbb0317db",
    "d89443d2-327c-4a6f-89e5-496bbb0317db",
    "d8665ade-9673-4e27-9ff6-92db4ce13d13",
]
NULL_ID = "00000000-0000-0000-0000-000000000000"
TRENDS = ["None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown",
          "SingleDown", "DoubleDown", "NotComputable", "RateOutOfRange"]


class DexcomError(Exception):
    """An error reported by Dexcom (bad password, expired session...), not a network failure."""

    def __init__(self, code: str, message: str = ""):
        super().__init__(f"{code}: {message}".strip(": "))
        self.code = code

    @property
    def is_http(self) -> bool:
        return self.code.startswith("HTTP")


@dataclass
class Reading:
    value: int
    trend: str
    time: float  # epoch seconds


async def _post(client: httpx.AsyncClient, url: str, body: dict | None = None, params: dict | None = None) -> str:
    r = await client.post(url, json=body, params=params, headers={"Accept": "application/json"}, timeout=20)
    if r.status_code >= 300:
        code, msg = f"HTTP{r.status_code}", r.text[:200]
        try:
            j = r.json()
            code, msg = j.get("Code", code), j.get("Message", msg)
        except Exception:
            pass
        raise DexcomError(code, msg)
    return r.text


def _unquote(s: str) -> str:
    return s.strip().strip('"')


async def login(client: httpx.AsyncClient, username: str, password: str, region: int) -> str:
    app_id = APP_ID[region]
    account_id = _unquote(await _post(
        client, BASE[region] + "General/AuthenticatePublisherAccount",
        {"accountName": username, "password": password, "applicationId": app_id},
    ))
    if not account_id or account_id == NULL_ID:
        raise DexcomError("AccountNotFound", "Account not found")
    session_id = _unquote(await _post(
        client, BASE[region] + "General/LoginPublisherAccountById",
        {"accountId": account_id, "password": password, "applicationId": app_id},
    ))
    if not session_id or session_id == NULL_ID:
        raise DexcomError("AccountPasswordInvalid", "Invalid password")
    return session_id


async def latest(client: httpx.AsyncClient, session_id: str, region: int) -> Reading | None:
    text = await _post(
        client, BASE[region] + "Publisher/ReadPublisherLatestGlucoseValues",
        params={"sessionId": session_id, "minutes": 1440, "maxCount": 1},
    )
    import json
    arr = json.loads(text or "[]")
    if not arr:
        return None
    return parse(arr[0])


def parse(o: dict) -> Reading | None:
    wt = str(o.get("WT") or o.get("ST") or "")
    m = re.search(r"-?\d+", wt)
    value = o.get("Value")
    if not m or not isinstance(value, (int, float)) or value <= 0:
        return None
    trend = o.get("Trend")
    if isinstance(trend, (int, float)) or (isinstance(trend, str) and trend.isdigit()):
        i = int(trend)
        trend = TRENDS[i] if 0 <= i < len(TRENDS) else "None"
    return Reading(int(value), str(trend or "None"), int(m.group()) / 1000.0)
