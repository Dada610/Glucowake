"""Encrypts Dexcom passwords at rest (Fernet = AES-128-CBC + HMAC)."""
from cryptography.fernet import Fernet, InvalidToken

from . import config

_f: Fernet | None = None


def _fernet() -> Fernet:
    global _f
    if _f is None:
        if not config.ENCRYPTION_KEY:
            raise RuntimeError("ENCRYPTION_KEY is not set")
        _f = Fernet(config.ENCRYPTION_KEY.encode())
    return _f


def encrypt(plain: str) -> str:
    return _fernet().encrypt(plain.encode()).decode()


def decrypt(token: str) -> str:
    try:
        return _fernet().decrypt(token.encode()).decode()
    except (InvalidToken, ValueError):
        return ""
