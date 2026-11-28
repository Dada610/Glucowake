"""Settings, all from environment variables."""
import os


def _env(name: str, default: str = "") -> str:
    return os.environ.get(name, default).strip()


ADMIN_PASSWORD = _env("ADMIN_PASSWORD")
# Fernet key used to encrypt Dexcom passwords at rest. Generate with:
#   python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())"
ENCRYPTION_KEY = _env("ENCRYPTION_KEY")
# Random string used to sign the admin login cookie.
SESSION_SECRET = _env("SESSION_SECRET")

# Public https URL of this server, e.g. https://glucowake.up.railway.app (no trailing slash).
# Twilio calls it back when someone presses 1.
BASE_URL = _env("BASE_URL").rstrip("/")
if not BASE_URL and _env("RAILWAY_PUBLIC_DOMAIN"):
    # On Railway the public domain is provided automatically.
    BASE_URL = "https://" + _env("RAILWAY_PUBLIC_DOMAIN")

TWILIO_ACCOUNT_SID = _env("TWILIO_ACCOUNT_SID")
TWILIO_AUTH_TOKEN = _env("TWILIO_AUTH_TOKEN")
TWILIO_FROM_NUMBER = _env("TWILIO_FROM_NUMBER")  # your Twilio number, +1XXXXXXXXXX

# Optional: Pushover application token (create one free at https://pushover.net/apps/build).
PUSHOVER_APP_TOKEN = _env("PUSHOVER_APP_TOKEN")

DB_PATH = _env("DB_PATH", "/data/glucowake.db")


def _load_or_create(filename: str, make) -> str:
    """Keeps a generated secret next to the database so it survives restarts."""
    import os
    from pathlib import Path
    if DB_PATH == ":memory:":
        return make()
    p = Path(DB_PATH).parent / filename
    if p.exists():
        return p.read_text().strip()
    p.parent.mkdir(parents=True, exist_ok=True)
    value = make()
    p.write_text(value)
    os.chmod(p, 0o600)
    return value


if not ENCRYPTION_KEY:
    from cryptography.fernet import Fernet
    ENCRYPTION_KEY = _load_or_create("encryption.key", lambda: Fernet.generate_key().decode())
if not SESSION_SECRET:
    import secrets as _secrets
    SESSION_SECRET = _load_or_create("session.secret", lambda: _secrets.token_urlsafe(32))
TICK_SECONDS = int(_env("TICK_SECONDS", "15"))
# Set to 1 only for local testing: skips Twilio signature checks.
INSECURE_SKIP_TWILIO_SIGNATURE = _env("INSECURE_SKIP_TWILIO_SIGNATURE") == "1"

MAX_CALL_ROUNDS = int(_env("MAX_CALL_ROUNDS", "30"))


def twilio_enabled() -> bool:
    return bool(TWILIO_ACCOUNT_SID and TWILIO_AUTH_TOKEN and TWILIO_FROM_NUMBER)


def missing() -> list[str]:
    """Settings that must be fixed before alerts can go out."""
    out = [k for k, v in {"ADMIN_PASSWORD": ADMIN_PASSWORD, "BASE_URL": BASE_URL}.items() if not v]
    tw = {"TWILIO_ACCOUNT_SID": TWILIO_ACCOUNT_SID, "TWILIO_AUTH_TOKEN": TWILIO_AUTH_TOKEN,
          "TWILIO_FROM_NUMBER": TWILIO_FROM_NUMBER}
    if any(tw.values()) and not all(tw.values()):
        out += [k for k, v in tw.items() if not v]
    if not any(tw.values()) and not PUSHOVER_APP_TOKEN:
        out.append("PUSHOVER_APP_TOKEN (or the three TWILIO_ settings)")
    return out
