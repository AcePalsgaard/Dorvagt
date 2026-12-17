import logging
import re
import secrets

import phonenumbers
from fastapi import Depends, FastAPI, Header, HTTPException, Query
from phonenumbers import NumberParseException, PhoneNumberFormat, PhoneNumberType
from pydantic import BaseModel

from . import auth, calllog, config, db

app = FastAPI(title="callerid", version="1.1")
_con = None
_log = None


class _MaskNumbers(logging.Filter):
    """Keep phone numbers out of the journald access log (the call log has its own retention)."""
    _re = re.compile(r"/(lookup|history|block|allow)/[^ ?]+")

    def filter(self, record):
        if isinstance(record.args, tuple) and len(record.args) >= 3:
            a = list(record.args)
            a[2] = self._re.sub(r"/\1/***", str(a[2]))
            record.args = tuple(a)
        return True


logging.getLogger("uvicorn.access").addFilter(_MaskNumbers())


def get_log() -> calllog.CallLog | None:
    global _log
    if _log is None and config.PG_DSN:
        _log = calllog.CallLog(config.PG_DSN)
    return _log


def get_con():
    global _con
    if _con is None:
        _con = db.connect(config.DB_PATH)
    return _con


def _is_admin(x_api_key: str) -> bool:
    return bool(config.API_KEY) and secrets.compare_digest(x_api_key, config.API_KEY)


def require_key(x_api_key: str = Header(default="")):
    """Admin only (X-API-Key): endpoints that expose everyone's data or delete."""
    if not _is_admin(x_api_key):
        raise HTTPException(401, "invalid or missing X-API-Key")


def require_app(authorization: str = Header(default=""), x_api_key: str = Header(default="")):
    """App endpoints: a Play Integrity / debug session (Bearer), or the admin key."""
    if authorization.lower().startswith("bearer "):
        s = auth.verify(authorization[7:].strip())
        if s is None:
            raise HTTPException(401, "invalid or expired session")
        if not auth.rate_ok(s[1], s[0]):
            raise HTTPException(429, "rate limit")
        # lists belong to the installation; sessions without one share the legacy list
        return s[1] if s[1].startswith("i") and len(s[1]) == 25 else db.LEGACY
    if x_api_key and _is_admin(x_api_key):
        return db.LEGACY
    raise HTTPException(401, "missing session (Authorization: Bearer) or X-API-Key")


def normalize(raw: str) -> phonenumbers.PhoneNumber | None:
    raw = raw.strip()
    if raw.startswith("00"):
        raw = "+" + raw[2:]
    try:
        return phonenumbers.parse(raw, config.HOME_REGION)
    except NumberParseException:
        return None


_PN_KIND = {
    PhoneNumberType.MOBILE: "mobile",
    PhoneNumberType.FIXED_LINE: "fixed_line",
    PhoneNumberType.FIXED_LINE_OR_MOBILE: "fixed_line_or_mobile",
    PhoneNumberType.TOLL_FREE: "service",
    PhoneNumberType.PREMIUM_RATE: "service",
    PhoneNumberType.SHARED_COST: "service",
    PhoneNumberType.VOIP: "voip",
}


def lookup_number(raw: str, con, owner: str = db.LEGACY) -> dict:
    res = {"input": raw, "e164": None, "country": None, "country_code": None, "valid": False,
           "number_type": "unknown", "operator": None, "range": None, "range_status": None,
           "assigned": None, "verdict": "unknown", "reasons": []}
    num = normalize(raw)
    if num is None:
        res["reasons"].append("could not parse number")
        return res

    e164 = phonenumbers.format_number(num, PhoneNumberFormat.E164)
    if e164 in config.TEST_NUMBERS:
        res.update(e164=e164, country_code=45, country="DK", valid=True, number_type="mobile",
                   operator="Test", verdict=config.TEST_NUMBERS[e164], reasons=["test number"],
                   test=True)
        return res
    res.update(e164=e164, country_code=num.country_code,
               country=phonenumbers.region_code_for_number(num),
               valid=phonenumbers.is_valid_number(num),
               number_type=_PN_KIND.get(phonenumbers.number_type(num), "unknown"))

    if num.country_code == 45:
        s = db.find_series(con, str(num.national_number))
        if s:
            res.update(number_type=s["kind"], operator=s["operator"], range=s["pattern"],
                       range_status=s["status"], assigned=s["status"] == "Tildelt")

    if con.execute("SELECT 1 FROM allowlist WHERE owner=? AND e164=?", (owner, e164)).fetchone():
        res.update(verdict="safe", reasons=["on allowlist"])
        return res
    if con.execute("SELECT 1 FROM blocklist WHERE owner=? AND e164=?", (owner, e164)).fetchone():
        res.update(verdict="spam", reasons=["on blocklist"])
        return res

    if num.country_code != 45:
        if num.country_code in config.HIGH_RISK_CC:
            res.update(verdict="spam", reasons=[f"high-risk country code +{num.country_code}"])
        else:
            res.update(verdict="suspicious", reasons=["foreign number"])
        return res

    if res["assigned"] is True:
        res.update(verdict="safe", reasons=["Danish series is assigned"])
    elif res["assigned"] is False:
        res.update(verdict="spam",
                   reasons=[f"Danish series not assigned ({res['range_status']}): likely spoofed"])
    elif not res["valid"]:
        res.update(verdict="suspicious", reasons=["invalid Danish number"])
    else:
        res.update(verdict="unknown", reasons=["series not in Nummerregister"])
    return res


class ListEntry(BaseModel):
    number: str
    note: str | None = None


def _to_e164(raw: str) -> str:
    num = normalize(raw)
    if num is None:
        raise HTTPException(422, "could not parse number")
    return phonenumbers.format_number(num, PhoneNumberFormat.E164)


def _add(table: str, other: str, entry: ListEntry, con, owner: str = db.LEGACY) -> dict:
    e164 = _to_e164(entry.number)
    with con:
        con.execute(f"DELETE FROM {other} WHERE owner=? AND e164=?", (owner, e164))
        con.execute(f"INSERT OR REPLACE INTO {table}(owner, e164, note) VALUES (?, ?, ?)",
                    (owner, e164, entry.note))
    return {"e164": e164, "list": table}


@app.get("/health")
def health():
    con = get_con()
    meta = dict(con.execute("SELECT key, value FROM meta").fetchall())
    return {"ok": True, **meta}


@app.get("/lookup/{number}")
def lookup(number: str, src: str = Query("call", pattern="^(call|manual)$"),
           owner: str = Depends(require_app)):
    """src=call: from the phone's call screening (logged and counted in the history);
    src=manual: the app's lookup button (logged, not counted)."""
    res = lookup_number(number, get_con(), owner)
    if res.pop("test", False):
        src = "test"
    cl = get_log()
    if cl is None:
        return res
    base = res["verdict"]
    if res["e164"] and src != "test":
        calls = cl.calls(res["e164"])
        if calls is not None:
            calllog.assess(res, calllog.summarize(calls), counting_current=src == "call")
    cl.add(number, res["e164"], src, res["verdict"], base,
           res["reasons"][0] if res["reasons"] else None)
    return res


@app.get("/history/{number}", dependencies=[Depends(require_app)])
def history(number: str, limit: int = Query(50, ge=1, le=1000)):
    cl = get_log()
    if cl is None:
        raise HTTPException(503, "call log not configured")
    e164 = _to_e164(number)
    calls = cl.calls(e164)
    if calls is None:
        raise HTTPException(503, "call log unavailable")
    summary = calllog.summarize(calls)
    calllog.assess({"verdict": "unknown", "reasons": []}, summary, counting_current=False)
    return {"e164": e164, "summary": summary,
            "calls": [{**c, "ts": c["ts"].isoformat()} for c in calls[:limit]]}


@app.get("/calls", dependencies=[Depends(require_key)])
def calls(limit: int = Query(50, ge=1, le=1000)):
    cl = get_log()
    rows = cl.recent(limit) if cl else None
    if rows is None:
        raise HTTPException(503, "call log unavailable")
    return [{**r, "ts": r["ts"].isoformat()} for r in rows]


@app.delete("/me")
def delete_me(owner: str = Depends(require_app)):
    """In-app "delete my data" (GDPR art. 17): this installation's block and allow lists.
    Call log and setup reports are not linked to an installation, so they cannot be selected here
    (they are deleted automatically after config.LOG_DAYS). The shared legacy list is never touched."""
    if owner == db.LEGACY:
        return {"blocked": 0, "allowed": 0}
    con = get_con()
    out = {}
    for t, k in (("blocklist", "blocked"), ("allowlist", "allowed")):
        out[k] = con.execute(f"DELETE FROM {t} WHERE owner=?", (owner,)).rowcount
    con.commit()
    return out


KNOWN_DIALERS = {"com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer",
                 "com.truecaller", "com.miui.voip", "com.oneplus.dialer", "com.sec.android.app.dialertab"}
KNOWN_OTHERS = {"com.truecaller", "com.hiya.star", "com.callapp.contacts", "com.eyecon.global",
                "com.mrnumber.blocker", "other"}


class EnvReport(BaseModel):
    app_ver: str = ""
    sdk: int = 0
    maker: str = ""
    dialer: str = ""
    role_held: bool = False
    others: list[str] = []


@app.post("/telemetry/env")
def telemetry_env(r: EnvReport, owner: str = Depends(require_app)):
    """Opt-in anonymous setup report. Values are whitelisted/clamped so nothing identifying can be stored."""
    clean = {
        "app_ver": re.sub(r"[^0-9A-Za-z.\-]", "", r.app_ver)[:12],
        "sdk": r.sdk if 21 <= r.sdk <= 99 else 0,
        "maker": re.sub(r"[^a-z0-9]", "", r.maker.lower())[:20],
        "dialer": r.dialer if r.dialer in KNOWN_DIALERS else "other",
        "role_held": r.role_held,
        "others": sorted({o for o in r.others if o in KNOWN_OTHERS}),
    }
    cl = get_log()
    if cl is None or cl.add_env(clean) is None:
        raise HTTPException(503, "unavailable")
    return {"ok": True}


@app.get("/env-stats", dependencies=[Depends(require_key)])
def env_stats():
    cl = get_log()
    s = cl.env_summary() if cl else None
    if s is None:
        raise HTTPException(503, "unavailable")
    return s


@app.delete("/calls/{number}", dependencies=[Depends(require_key)])
def forget_calls(number: str):
    """GDPR erasure request: delete a number's call log (lists are separate: DELETE /block|/allow)."""
    cl = get_log()
    n = cl.forget(_to_e164(number)) if cl else None
    if n is None:
        raise HTTPException(503, "call log unavailable")
    return {"removed": n}


@app.post("/block")
def block(entry: ListEntry, owner: str = Depends(require_app)):
    return _add("blocklist", "allowlist", entry, get_con(), owner)


class BulkEntry(BaseModel):
    numbers: list[str]
    note: str | None = None


@app.post("/block/bulk")
def block_bulk(entry: BulkEntry, owner: str = Depends(require_app)):
    """Import a list (e.g. the phone's old block list). Unparseable entries are skipped."""
    if len(entry.numbers) > 1000:
        raise HTTPException(413, "max 1000 numbers per request")
    con = get_con()
    added, skipped = [], []
    with con:
        for raw in entry.numbers:
            num = normalize(raw)
            if num is None or not phonenumbers.is_possible_number(num):
                skipped.append(raw)
                continue
            e164 = phonenumbers.format_number(num, PhoneNumberFormat.E164)
            con.execute("DELETE FROM allowlist WHERE owner=? AND e164=?", (owner, e164))
            con.execute("INSERT OR REPLACE INTO blocklist(owner, e164, note) VALUES (?, ?, ?)",
                        (owner, e164, entry.note or "import"))
            added.append(e164)
    return {"added": len(set(added)), "skipped": len(skipped)}


@app.post("/allow")
def allow(entry: ListEntry, owner: str = Depends(require_app)):
    return _add("allowlist", "blocklist", entry, get_con(), owner)


@app.delete("/block/{number}", dependencies=[Depends(require_key)])
def unblock(number: str, owner: str = db.LEGACY):
    con = get_con()
    with con:
        n = con.execute("DELETE FROM blocklist WHERE owner=? AND e164=?", (owner, _to_e164(number))).rowcount
    return {"removed": n}


@app.delete("/allow/{number}", dependencies=[Depends(require_key)])
def unallow(number: str, owner: str = db.LEGACY):
    con = get_con()
    with con:
        n = con.execute("DELETE FROM allowlist WHERE owner=? AND e164=?", (owner, _to_e164(number))).rowcount
    return {"removed": n}


@app.get("/lists", dependencies=[Depends(require_key)])
def lists(owner: str = db.LEGACY):
    """Admin: one owner's lists (default: the shared legacy list)."""
    con = get_con()
    return {t: [dict(r) for r in con.execute(f"SELECT * FROM {t} WHERE owner=? ORDER BY added DESC", (owner,))]
            for t in ("blocklist", "allowlist")}


from . import dashboard  # noqa: E402

app.include_router(dashboard.router)
app.include_router(auth.router)
