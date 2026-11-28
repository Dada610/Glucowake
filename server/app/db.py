"""Tiny SQLite layer. One file, no ORM."""
import json
import secrets
import sqlite3
import threading
import time
from pathlib import Path

from . import config

_lock = threading.RLock()
_conn: sqlite3.Connection | None = None

SCHEMA = """
CREATE TABLE IF NOT EXISTS monitors (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    dex_user TEXT NOT NULL,
    dex_pass_enc TEXT NOT NULL,
    region INTEGER NOT NULL DEFAULT 0,
    units INTEGER NOT NULL DEFAULT 0,
    low INTEGER NOT NULL DEFAULT 70,
    urgent_low INTEGER NOT NULL DEFAULT 55,
    low_repeat INTEGER NOT NULL DEFAULT 15,
    high_enabled INTEGER NOT NULL DEFAULT 0,
    high INTEGER NOT NULL DEFAULT 250,
    high_repeat INTEGER NOT NULL DEFAULT 60,
    nodata_enabled INTEGER NOT NULL DEFAULT 1,
    nodata_min INTEGER NOT NULL DEFAULT 30,
    call_interval INTEGER NOT NULL DEFAULT 2,
    phones TEXT NOT NULL DEFAULT '[]',
    pushover_keys TEXT NOT NULL DEFAULT '[]',
    enabled INTEGER NOT NULL DEFAULT 1,
    token TEXT NOT NULL UNIQUE,
    created_at REAL NOT NULL,
    started_at REAL NOT NULL,
    -- runtime
    session_id TEXT,
    auth_failed INTEGER NOT NULL DEFAULT 0,
    last_value INTEGER,
    last_trend TEXT,
    last_time REAL,
    last_check REAL,
    last_error TEXT NOT NULL DEFAULT '',
    next_poll REAL NOT NULL DEFAULT 0,
    low_snooze_until REAL NOT NULL DEFAULT 0,
    low_snoozed_urgent INTEGER NOT NULL DEFAULT 0,
    high_snooze_until REAL NOT NULL DEFAULT 0,
    nodata_snooze_until REAL NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS alerts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    monitor_id INTEGER NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    kind TEXT NOT NULL,              -- LOW / HIGH / NODATA / TEST
    token TEXT NOT NULL UNIQUE,
    started_at REAL NOT NULL,
    value INTEGER,
    rounds INTEGER NOT NULL DEFAULT 0,
    next_call_at REAL NOT NULL DEFAULT 0,
    call_sids TEXT NOT NULL DEFAULT '[]',
    push_receipts TEXT NOT NULL DEFAULT '[]',
    push_sent_at REAL NOT NULL DEFAULT 0,
    ack_at REAL,
    ack_by TEXT,
    closed_at REAL,
    close_reason TEXT
);
CREATE TABLE IF NOT EXISTS events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    monitor_id INTEGER NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    ts REAL NOT NULL,
    text TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_alerts_open ON alerts(monitor_id, closed_at);
CREATE INDEX IF NOT EXISTS ix_events_monitor ON events(monitor_id, ts);
"""


def connect(path: str | None = None) -> sqlite3.Connection:
    global _conn
    with _lock:
        p = path or config.DB_PATH
        if p != ":memory:":
            Path(p).parent.mkdir(parents=True, exist_ok=True)
        _conn = sqlite3.connect(p, check_same_thread=False, isolation_level=None)
        _conn.row_factory = sqlite3.Row
        _conn.execute("PRAGMA foreign_keys = ON")
        _conn.execute("PRAGMA journal_mode = WAL")
        _conn.executescript(SCHEMA)
        _migrate(_conn)
        return _conn


MIGRATIONS = [
    ("monitors", "pushover_keys", "TEXT NOT NULL DEFAULT '[]'"),
    ("alerts", "push_receipts", "TEXT NOT NULL DEFAULT '[]'"),
    ("alerts", "push_sent_at", "REAL NOT NULL DEFAULT 0"),
]


def _migrate(c: sqlite3.Connection) -> None:
    """Adds columns introduced after the first release to existing databases."""
    for table, col, decl in MIGRATIONS:
        cols = {r[1] for r in c.execute(f"PRAGMA table_info({table})")}
        if col not in cols:
            c.execute(f"ALTER TABLE {table} ADD COLUMN {col} {decl}")


def conn() -> sqlite3.Connection:
    if _conn is None:
        connect()
    return _conn  # type: ignore[return-value]


def q(sql: str, *args) -> list[sqlite3.Row]:
    with _lock:
        return conn().execute(sql, args).fetchall()


def one(sql: str, *args) -> sqlite3.Row | None:
    rows = q(sql, *args)
    return rows[0] if rows else None


def run(sql: str, *args) -> int:
    with _lock:
        cur = conn().execute(sql, args)
        return cur.lastrowid or 0


def update(table: str, row_id: int, **fields) -> None:
    if not fields:
        return
    cols = ", ".join(f"{k} = ?" for k in fields)
    run(f"UPDATE {table} SET {cols} WHERE id = ?", *fields.values(), row_id)


# ---------------------------------------------------------------- monitors

def new_token() -> str:
    return secrets.token_urlsafe(24)


def create_monitor(**fields) -> int:
    now = time.time()
    fields.setdefault("token", new_token())
    fields.setdefault("created_at", now)
    fields.setdefault("started_at", now)
    for k in ("phones", "pushover_keys"):
        if isinstance(fields.get(k), list):
            fields[k] = json.dumps(fields[k])
    cols = ", ".join(fields)
    marks = ", ".join("?" for _ in fields)
    return run(f"INSERT INTO monitors ({cols}) VALUES ({marks})", *fields.values())


def monitor(mid: int) -> sqlite3.Row | None:
    return one("SELECT * FROM monitors WHERE id = ?", mid)


def monitor_by_token(token: str) -> sqlite3.Row | None:
    return one("SELECT * FROM monitors WHERE token = ?", token)


def monitors() -> list[sqlite3.Row]:
    return q("SELECT * FROM monitors ORDER BY name COLLATE NOCASE")


def _jlist(v) -> list[str]:
    try:
        return list(json.loads(v or "[]"))
    except Exception:
        return []


def phones(m: sqlite3.Row) -> list[str]:
    """Phone numbers to call (empty when Twilio isn't configured)."""
    return _jlist(m["phones"])


def pushover_keys(m: sqlite3.Row) -> list[str]:
    return _jlist(m["pushover_keys"])


# ---------------------------------------------------------------- alerts / events

def open_alert(mid: int) -> sqlite3.Row | None:
    return one(
        "SELECT * FROM alerts WHERE monitor_id = ? AND closed_at IS NULL AND kind != 'TEST' ORDER BY id DESC LIMIT 1",
        mid,
    )


def alert_by_token(token: str) -> sqlite3.Row | None:
    return one("SELECT * FROM alerts WHERE token = ?", token)


def log(mid: int, text: str) -> None:
    run("INSERT INTO events (monitor_id, ts, text) VALUES (?, ?, ?)", mid, time.time(), text)
    # keep the last 200 events per monitor
    run(
        "DELETE FROM events WHERE monitor_id = ? AND id NOT IN "
        "(SELECT id FROM events WHERE monitor_id = ? ORDER BY id DESC LIMIT 200)",
        mid, mid,
    )


def events(mid: int, limit: int = 30) -> list[sqlite3.Row]:
    return q("SELECT * FROM events WHERE monitor_id = ? ORDER BY id DESC LIMIT ?", mid, limit)
