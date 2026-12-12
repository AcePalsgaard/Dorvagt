"""App authentication: Google Play Integrity -> short-lived session token.

Flow (app side):
  1. POST /auth/nonce                       -> {"nonce": ...}
  2. Play Integrity standard request with requestHash = nonce
  3. POST /auth/session {"nonce", "token"}  -> {"session": ..., "expires": ...}
  4. Authorization: Bearer <session> on API calls.

Debug builds skip 2-3 with POST /auth/session + X-Debug-Key (CALLERID_DEBUG_KEY;
empty = off). The admin key (X-API-Key, CALLERID_API_KEY) stays for curl/scripts
and is never shipped in a release build.
"""
import base64
import hashlib
import hmac
import logging
import secrets
import threading
import time
from collections import deque

from fastapi import APIRouter, Header, HTTPException, Request
from pydantic import BaseModel

from . import config

log = logging.getLogger("callerid.auth")
router = APIRouter(prefix="/auth")

NONCE_TTL = 300          # seconds a nonce stays valid
MAX_NONCES = 5000        # outstanding nonces (cheap DoS guard)
TOKEN_MAX_AGE = 300      # Play Integrity token must be this fresh
RATE_WINDOW = 600        # per-session rate limit window (s)

_lock = threading.Lock()
_nonces: dict[str, float] = {}
_hits: dict[str, deque] = {}


# ---------- session tokens (HMAC, stateless) ----------

def _secret() -> bytes:
    s = config.SESSION_SECRET
    if not s:
        raise HTTPException(503, "sessions not configured")
    return s.encode()


def _b64(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def owner_id(installation: str | None) -> str | None:
    """Stable, non-reversible id of an app installation (the app's random UUID, hashed)."""
    if not installation or not 16 <= len(installation) <= 80:
        return None
    return "i" + hashlib.sha256(installation.encode()).hexdigest()[:24]


def issue(kind: str, installation: str | None = None) -> dict:
    # sid doubles as list owner: per installation when the app sent its id, else random
    sid = owner_id(installation) or secrets.token_urlsafe(12)
    exp = int(time.time()) + config.SESSION_TTL
    body = f"v1.{kind}.{sid}.{exp}"
    sig = _b64(hmac.new(_secret(), body.encode(), hashlib.sha256).digest())
    return {"session": f"{body}.{sig}", "expires": exp, "kind": kind}


def verify(token: str) -> tuple[str, str] | None:
    """Return (kind, sid) for a valid, unexpired session token."""
    if not config.SESSION_SECRET:
        return None
    parts = token.split(".")
    if len(parts) != 5 or parts[0] != "v1":
        return None
    body, sig = ".".join(parts[:4]), parts[4]
    good = _b64(hmac.new(_secret(), body.encode(), hashlib.sha256).digest())
    if not hmac.compare_digest(sig, good):
        return None
    try:
        if int(parts[3]) < time.time():
            return None
    except ValueError:
        return None
    if parts[1] == "debug" and not config.DEBUG_KEY:
        return None  # debug sessions die the moment the debug key is switched off
    return parts[1], parts[2]


def rate_ok(sid: str, kind: str = "play") -> bool:
    limit = config.SESSION_RATE_LOW if kind == "playlow" else config.SESSION_RATE
    now = time.time()
    with _lock:
        q = _hits.setdefault(sid, deque())
        while q and q[0] < now - RATE_WINDOW:
            q.popleft()
        if len(q) >= limit:
            return False
        q.append(now)
        if len(_hits) > 50000:  # forget idle sessions
            for k in [k for k, v in _hits.items() if not v or v[-1] < now - RATE_WINDOW]:
                del _hits[k]
    return True


# ---------- nonces ----------

def _new_nonce() -> str:
    now = time.time()
    with _lock:
        for k in [k for k, exp in _nonces.items() if exp < now]:
            del _nonces[k]
        if len(_nonces) >= MAX_NONCES:
            raise HTTPException(429, "too many pending nonces")
        n = secrets.token_urlsafe(32)
        _nonces[n] = now + NONCE_TTL
    return n


def _take_nonce(n: str) -> bool:
    with _lock:
        exp = _nonces.pop(n, None)
    return exp is not None and exp >= time.time()


# ---------- Google Play Integrity ----------

_creds = None


def _google_token() -> str:
    global _creds
    from google.auth.transport.requests import Request as GRequest
    from google.oauth2 import service_account
    if _creds is None:
        if not config.PLAY_SA_FILE.exists():
            raise HTTPException(503, "Play Integrity not configured")
        _creds = service_account.Credentials.from_service_account_file(
            str(config.PLAY_SA_FILE), scopes=["https://www.googleapis.com/auth/playintegrity"])
    if not _creds.valid:
        _creds.refresh(GRequest())
    return _creds.token


def decode_play_token(token: str) -> dict:
    """Ask Google to decrypt + verify the integrity token. Returns tokenPayloadExternal."""
    import httpx
    url = (f"https://playintegrity.googleapis.com/v1/{config.PLAY_PACKAGE}"
           ":decodeIntegrityToken")
    r = httpx.post(url, json={"integrity_token": token}, timeout=10,
                   headers={"Authorization": f"Bearer {_google_token()}"})
    if r.status_code != 200:
        log.warning("decodeIntegrityToken HTTP %s", r.status_code)
        raise HTTPException(401, "integrity token rejected by Google")
    return r.json().get("tokenPayloadExternal", {})


def check_verdict(p: dict, nonce: str) -> str | None:
    """Return None if the verdict is acceptable, else the reason."""
    req = p.get("requestDetails", {})
    app = p.get("appIntegrity", {})
    dev = p.get("deviceIntegrity", {})
    acc = p.get("accountDetails", {})
    if req.get("requestPackageName") != config.PLAY_PACKAGE:
        return "wrong package"
    if req.get("requestHash") != nonce:
        return "nonce mismatch"
    try:
        age = time.time() - int(req.get("timestampMillis", "0")) / 1000
    except ValueError:
        age = 1e9
    if not -60 <= age <= TOKEN_MAX_AGE:
        return "stale token"
    if app.get("appRecognitionVerdict") != "PLAY_RECOGNIZED":
        return f"app not from Play ({app.get('appRecognitionVerdict')})"
    if app.get("packageName") != config.PLAY_PACKAGE:
        return "wrong app package"
    if config.PLAY_CERT_SHA256 and config.PLAY_CERT_SHA256 not in app.get(
            "certificateSha256Digest", []):
        return "wrong signing certificate"
    if config.PLAY_REQUIRE_LICENSED and acc.get("appLicensingVerdict") != "LICENSED":
        return f"not licensed ({acc.get('appLicensingVerdict')})"
    if DEVICE_LEVELS.index(device_level(dev)) < DEVICE_LEVELS.index(config.PLAY_MIN_DEVICE):
        return f"device integrity below {config.PLAY_MIN_DEVICE}"
    return None


DEVICE_LEVELS = ["none", "basic", "device", "strong"]


def device_level(dev: dict) -> str:
    v = dev.get("deviceRecognitionVerdict", [])
    for level, label in (("strong", "MEETS_STRONG_INTEGRITY"), ("device", "MEETS_DEVICE_INTEGRITY"),
                         ("basic", "MEETS_BASIC_INTEGRITY")):
        if label in v:
            return level
    return "none"


# ---------- endpoints ----------

class SessionReq(BaseModel):
    nonce: str | None = None
    token: str | None = None
    installation: str | None = None


@router.post("/nonce")
def nonce():
    return {"nonce": _new_nonce(), "ttl": NONCE_TTL}


@router.post("/session")
def session(body: SessionReq, request: Request, x_debug_key: str = Header(default="")):
    if x_debug_key:
        if config.DEBUG_KEY and secrets.compare_digest(x_debug_key, config.DEBUG_KEY):
            return issue("debug", body.installation)
        raise HTTPException(401, "invalid debug key")
    if not body.nonce or not body.token:
        raise HTTPException(422, "nonce and token required")
    if not _take_nonce(body.nonce):
        raise HTTPException(401, "unknown or expired nonce")
    p = decode_play_token(body.token)
    why = check_verdict(p, body.nonce)
    if why:
        log.warning("Play Integrity refused: %s", why)
        raise HTTPException(401, f"integrity check failed: {why}")
    level = device_level(p.get("deviceIntegrity", {}))
    log.info("Play session issued, device=%s", level)
    # Rooted / unrecognised devices are allowed but get a tighter rate limit.
    return issue("play" if level in ("device", "strong") else "playlow", body.installation)
