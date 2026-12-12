"""Dørmand: internal dashboard at /dashboard (LAN only, no login) and the public overview at /.

The full log is only served to direct LAN clients. Anything that came through the
reverse proxy (NPM at config.GATEWAY_IPS, or carrying forwarding headers) is public
and only gets the aggregated overview."""
import ipaddress
from datetime import date, datetime, timedelta
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import FileResponse

from . import calllog, config

router = APIRouter()
STATIC = Path(__file__).parent / "static"
VERDICTS = ("spam", "suspicious", "unknown", "safe")
PROXY_HEADERS = ("x-forwarded-for", "x-real-ip", "forwarded", "cf-connecting-ip", "x-forwarded-host")
# Reasons that come from the register / country rules. Numbers spam only because
# they are on the user's own blocklist are never shown publicly.
PUBLIC_SPAM_REASONS = ("Danish series not assigned%", "high-risk country code%")


def public_number(e164: str, reason: str | None) -> str:
    """Numbers from unassigned Danish series belong to nobody and are shown in full.
    Foreign high-risk numbers may be real private subscribers, so the public page
    only shows the country code and the last two digits (GDPR data minimisation)."""
    if (reason or "").startswith("Danish series not assigned"):
        return e164
    import phonenumbers
    try:
        cc = str(phonenumbers.parse(e164).country_code)
    except Exception:
        return "+" + "\u2022" * 6
    nat = e164[1 + len(cc):]
    return f"+{cc} " + "\u2022" * max(len(nat) - 2, 0) + nat[-2:]


def is_internal(request: Request) -> bool:
    if any(h in request.headers for h in PROXY_HEADERS):
        return False
    host = request.client.host if request.client else ""
    try:
        ip = ipaddress.ip_address(host)
    except ValueError:
        return host == "testclient" and config.INTERNAL_ALLOW_TESTCLIENT
    if str(ip) in config.GATEWAY_IPS:
        return False
    return any(ip in net for net in config.INTERNAL_NETS)


def require_internal(request: Request):
    if not is_internal(request):
        raise HTTPException(404)


def require_csrf(request: Request):
    # Blocks cross-site form posts from a page on the LAN user's browser.
    if request.headers.get("x-requested-with") != "callerid":
        raise HTTPException(403, "bad request origin")


def _log():
    from .app import get_log
    cl = get_log()
    if cl is None:
        raise HTTPException(503, "call log not configured")
    return cl


def _q(cl, sql, params=()):
    rows = cl.query(sql, params)
    if rows is None:
        raise HTTPException(503, "call log unavailable")
    return rows


def _iso(rows):
    return [{k: (v.isoformat() if isinstance(v, (datetime, date)) else v) for k, v in r.items()}
            for r in rows]


# ---------- pages ----------

def _file(name):
    return FileResponse(STATIC / name, headers={"Cache-Control": "no-cache"})


@router.get("/", include_in_schema=False)
def public_page():
    return _file("public.html")


@router.get("/dashboard", include_in_schema=False, dependencies=[Depends(require_internal)])
def page():
    return _file("dashboard.html")


@router.get("/dashboard/{name}.{ext}", include_in_schema=False)
def asset(name: str, ext: str):
    f = STATIC / f"{name}.{ext}"
    if ext not in ("css", "js") or not f.is_file() or f.parent != STATIC:
        raise HTTPException(404)
    return _file(f.name)


@router.get("/public/api/stats")
def public_stats(days: int = Query(30, ge=1, le=366)):
    """Aggregates only. Numbers listed: register/country-rule spam, never allowlisted."""
    from .app import get_con
    cl = _log()
    since = f"now() - make_interval(days => {int(days)})"
    per_day = _q(cl, f"""SELECT (ts AT TIME ZONE 'Europe/Copenhagen')::date AS day, verdict, count(*) AS n
                         FROM call_log WHERE src='call' AND ts > {since} GROUP BY 1, 2 ORDER BY 1""")
    totals = _q(cl, f"""SELECT verdict, count(*) AS n FROM call_log
                        WHERE src='call' AND ts > {since} GROUP BY 1""")
    spam = _q(cl, f"""SELECT e164, count(*) AS n, max(ts) AS last,
                             (array_agg(reason ORDER BY ts DESC))[1] AS reason
                      FROM call_log WHERE src='call' AND ts > {since} AND verdict='spam'
                        AND e164 IS NOT NULL AND (reason LIKE %s OR reason LIKE %s)
                      GROUP BY e164 ORDER BY n DESC, last DESC LIMIT 40""", PUBLIC_SPAM_REASONS)
    con = get_con()
    allowed = {r[0] for r in con.execute("SELECT e164 FROM allowlist")}  # any installation's allowlist
    spam = [{"e164": public_number(r["e164"], r["reason"]), "n": r["n"], "last": r["last"].date().isoformat(), "reason": r["reason"]}
            for r in spam if r["e164"] not in allowed][:20]
    return {"days": days, "per_day": _iso(per_day), "totals": totals, "spam_numbers": spam}


# ---------- data ----------

api = APIRouter(prefix="/dash/api", dependencies=[Depends(require_internal)])


@api.get("/stats")
def stats(days: int = Query(30, ge=1, le=366)):
    cl = _log()
    since = f"now() - make_interval(days => {int(days)})"
    per_day = _q(cl, f"""SELECT (ts AT TIME ZONE 'Europe/Copenhagen')::date AS day, verdict, count(*) AS n
                         FROM call_log WHERE src='call' AND ts > {since}
                         GROUP BY 1, 2 ORDER BY 1""")
    totals = _q(cl, f"""SELECT verdict, count(*) AS n, count(DISTINCT e164) AS numbers
                        FROM call_log WHERE src='call' AND ts > {since} GROUP BY 1""")
    top = _q(cl, f"""SELECT e164, count(*) AS n, max(ts) AS last,
                            (array_agg(verdict ORDER BY ts DESC))[1] AS verdict
                     FROM call_log WHERE src='call' AND ts > {since} AND e164 IS NOT NULL
                     GROUP BY e164 ORDER BY n DESC, last DESC LIMIT 10""")
    rejected = _q(cl, f"""SELECT count(*) AS n FROM call_log
                          WHERE src='call' AND ts > {since} AND verdict='spam'""")[0]["n"]
    oldest = _q(cl, "SELECT min(ts) AS t FROM call_log")[0]["t"]
    return {"days": days, "per_day": _iso(per_day), "totals": totals, "top": _iso(top),
            "spam": rejected, "retention_days": config.LOG_DAYS,
            "oldest": oldest.isoformat() if oldest else None}


@api.get("/calls")
def calls(q: str = "", verdict: str = "", src: str = "call", since: str = "", until: str = "",
          limit: int = Query(100, ge=1, le=500), offset: int = Query(0, ge=0)):
    cl = _log()
    where, params = [], []
    if src in ("call", "manual"):
        where.append("src = %s")
        params.append(src)
    if verdict:
        vs = [v for v in verdict.split(",") if v in VERDICTS]
        if vs:
            where.append("verdict = ANY(%s)")
            params.append(vs)
    digits = "".join(ch for ch in q if ch.isdigit())
    if digits:
        where.append("(e164 LIKE %s OR raw LIKE %s)")
        params += [f"%{digits}%", f"%{digits}%"]
    for col, val, op in (("since", since, ">="), ("until", until, "<")):
        if val:
            try:
                d = date.fromisoformat(val) + (timedelta(days=1) if col == "until" else timedelta())
            except ValueError:
                raise HTTPException(422, f"bad {col} date")
            where.append(f"(ts AT TIME ZONE 'Europe/Copenhagen')::date {op} %s")
            params.append(d)
    w = ("WHERE " + " AND ".join(where)) if where else ""
    total = _q(cl, f"SELECT count(*) AS n FROM call_log {w}", params)[0]["n"]
    rows = _q(cl, f"""SELECT id, ts, e164, raw, src, verdict, base_verdict, reason FROM call_log {w}
                      ORDER BY ts DESC LIMIT %s OFFSET %s""", params + [limit, offset])
    return {"total": total, "rows": _iso(rows)}


@api.get("/number/{number}")
def number(number: str):
    from .app import _to_e164, get_con, lookup_number
    cl = _log()
    e164 = _to_e164(number)
    info = lookup_number(e164, get_con())
    rows = _q(cl, "SELECT ts, src, verdict, base_verdict, reason FROM call_log "
                  "WHERE e164=%s ORDER BY ts DESC LIMIT 500", (e164,))
    summary = calllog.summarize([r for r in rows if r["src"] == "call"])
    calllog.assess({"verdict": "unknown", "reasons": []}, summary, counting_current=False)
    con = get_con()
    lists = {t: dict(r) if (r := con.execute(f"SELECT note, added FROM {t} WHERE owner='legacy' AND e164=?",
                                             (e164,)).fetchone()) else None
             for t in ("blocklist", "allowlist")}
    return {"info": info, "summary": summary, "lists": lists, "calls": _iso(rows)}


@api.post("/list/{action}/{number}", dependencies=[Depends(require_csrf)])
def set_list(action: str, number: str):
    from .app import ListEntry, _add, _to_e164, get_con
    con = get_con()
    if action == "block":
        return _add("blocklist", "allowlist", ListEntry(number=number, note="dashboard"), con)
    if action == "allow":
        return _add("allowlist", "blocklist", ListEntry(number=number, note="dashboard"), con)
    if action == "clear":
        e164 = _to_e164(number)
        with con:
            n = sum(con.execute(f"DELETE FROM {t} WHERE owner='legacy' AND e164=?", (e164,)).rowcount
                    for t in ("blocklist", "allowlist"))
        return {"removed": n}
    raise HTTPException(404)


router.include_router(api)
