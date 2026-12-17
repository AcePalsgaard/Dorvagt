"""Call log in the homelab Postgres (DB `callerid`) and the history-based assessment.

Privacy: only number, time, source and verdict are stored; rows older than
config.LOG_DAYS are deleted. If Postgres is down, lookups still work (no log).
"""
import logging
import threading
import time
from datetime import datetime, timedelta, timezone

from . import config

log = logging.getLogger("callerid.calllog")

SCHEMA = """
CREATE TABLE IF NOT EXISTS call_log (
    id           BIGSERIAL PRIMARY KEY,
    ts           TIMESTAMPTZ NOT NULL DEFAULT now(),
    e164         TEXT,            -- NULL if the number could not be parsed
    raw          TEXT NOT NULL,
    src          TEXT NOT NULL,   -- call (CallScreeningService) / manual (app button)
    verdict      TEXT NOT NULL,   -- final verdict returned to the phone
    base_verdict TEXT NOT NULL,   -- verdict before the history assessment
    reason       TEXT
);
CREATE INDEX IF NOT EXISTS ix_call_log_e164_ts ON call_log (e164, ts);
CREATE INDEX IF NOT EXISTS ix_call_log_ts ON call_log (ts);

-- Opt-in, anonymous phone-setup reports (no number, no device id, no IP, no installation id).
CREATE TABLE IF NOT EXISTS env_report (
    id         BIGSERIAL PRIMARY KEY,
    ts         TIMESTAMPTZ NOT NULL DEFAULT now(),
    app_ver    TEXT,
    sdk        INT,
    maker      TEXT,
    dialer     TEXT,       -- known dialer package, else 'other'
    role_held  BOOLEAN,
    others     TEXT[]      -- known competing apps found, plus 'other' for unknown screening apps
);
CREATE INDEX IF NOT EXISTS ix_env_report_ts ON env_report (ts);
"""

# Burst = many calls from one number in a short time (robocall / pressure tactics).
BURST_1H = 3
BURST_24H = 5
REGULAR_DAYS = 3


class CallLog:
    def __init__(self, dsn: str):
        self.dsn = dsn
        self._con = None
        self._lock = threading.Lock()
        self._last_purge = 0.0

    def _conn(self):
        import psycopg
        from psycopg.rows import dict_row
        if self._con is None or self._con.closed:
            self._con = psycopg.connect(self.dsn, autocommit=True, connect_timeout=2,
                                        row_factory=dict_row)
            self._con.execute(SCHEMA)
        return self._con

    def _run(self, fn):
        with self._lock:
            try:
                return fn(self._conn())
            except Exception as e:  # never break a lookup because of the log
                log.warning("call log unavailable: %s", type(e).__name__)
                if self._con is not None:
                    try:
                        self._con.close()
                    except Exception:
                        pass
                self._con = None
                return None

    def calls(self, e164: str, limit: int | None = None) -> list[dict] | None:
        """Logged screening calls for a number, newest first (None if DB down)."""
        q = "SELECT ts, verdict, reason FROM call_log WHERE e164=%s AND src='call' ORDER BY ts DESC"
        if limit:
            q += f" LIMIT {int(limit)}"
        return self._run(lambda c: c.execute(q, (e164,)).fetchall())

    def add(self, raw: str, e164: str | None, src: str, verdict: str, base: str, reason: str | None):
        def ins(c):
            c.execute("INSERT INTO call_log (e164, raw, src, verdict, base_verdict, reason) "
                      "VALUES (%s,%s,%s,%s,%s,%s)", (e164, raw, src, verdict, base, reason))
            if time.monotonic() - self._last_purge > 3600:
                self._last_purge = time.monotonic()
                self._purge(c)
        self._run(ins)

    def _purge(self, c) -> int:
        c.execute("DELETE FROM env_report WHERE ts < now() - make_interval(days => %s)", (config.LOG_DAYS,))
        return c.execute("DELETE FROM call_log WHERE ts < now() - make_interval(days => %s)",
                         (config.LOG_DAYS,)).rowcount

    def add_env(self, r: dict):
        return self._run(lambda c: c.execute(
            "INSERT INTO env_report (app_ver, sdk, maker, dialer, role_held, others) VALUES (%s,%s,%s,%s,%s,%s)",
            (r["app_ver"], r["sdk"], r["maker"], r["dialer"], r["role_held"], r["others"])).rowcount)

    def env_summary(self) -> dict | None:
        def f(c):
            n = c.execute("SELECT count(*) AS n FROM env_report").fetchone()["n"]
            by = lambda col: {str(x["k"]): x["n"] for x in c.execute(
                f"SELECT {col} AS k, count(*) AS n FROM env_report GROUP BY 1 ORDER BY 2 DESC").fetchall()}
            others = {x["k"]: x["n"] for x in c.execute(
                "SELECT u AS k, count(*) AS n FROM env_report, unnest(others) u GROUP BY 1 ORDER BY 2 DESC").fetchall()}
            return {"reports": n, "dialer": by("dialer"), "maker": by("maker"), "role_held": by("role_held"),
                    "others": others, "sdk": by("sdk")}
        return self._run(f)

    def forget(self, e164: str) -> int | None:
        """GDPR erasure (art. 17): delete every logged call from one number."""
        return self._run(lambda c: c.execute("DELETE FROM call_log WHERE e164=%s", (e164,)).rowcount)

    def purge(self) -> int | None:
        return self._run(self._purge)

    def query(self, sql: str, params=()) -> list[dict] | None:
        return self._run(lambda c: c.execute(sql, params).fetchall())

    def recent(self, limit: int = 50) -> list[dict] | None:
        return self._run(lambda c: c.execute(
            "SELECT ts, e164, raw, src, verdict, base_verdict, reason FROM call_log "
            "ORDER BY ts DESC LIMIT %s", (limit,)).fetchall())


def summarize(calls: list[dict], now: datetime | None = None) -> dict:
    """History summary from earlier screening calls (newest first), excluding the current one."""
    now = now or datetime.now(timezone.utc)
    ts = [c["ts"] for c in calls]
    return {
        "calls": len(ts),
        "calls_1h": sum(t > now - timedelta(hours=1) for t in ts),
        "calls_24h": sum(t > now - timedelta(days=1) for t in ts),
        "calls_7d": sum(t > now - timedelta(days=7) for t in ts),
        "days_seen": len({t.date() for t in ts}),
        "first_seen": min(ts).isoformat() if ts else None,
        "last_seen": max(ts).isoformat() if ts else None,
        "times_spam": sum(c["verdict"] == "spam" for c in calls),
        "retention_days": config.LOG_DAYS,
    }


def assess(res: dict, hist: dict, counting_current: bool = True) -> dict:
    """Adjust the verdict from the history. Only escalates unknown -> suspicious;
    never overrides allow/blocklist and never blocks on history alone."""
    extra = 1 if counting_current else 0
    h1, h24 = hist["calls_1h"] + extra, hist["calls_24h"] + extra
    on_list = any(r.startswith("on ") and r.endswith("list") for r in res["reasons"])
    if hist["calls"] == 0:
        hist["assessment"] = "first call"
    elif h1 >= BURST_1H or h24 >= BURST_24H:
        hist["assessment"] = "burst"
        if not on_list and res["verdict"] == "unknown":
            res["verdict"] = "suspicious"
        if not on_list:
            res["reasons"].append(f"called {h1}x in 1 h / {h24}x in 24 h")
    elif hist["times_spam"]:
        hist["assessment"] = "earlier spam"
    elif hist["days_seen"] >= REGULAR_DAYS:
        hist["assessment"] = "regular caller"
    else:
        hist["assessment"] = "seen before"
    res["history"] = hist
    return res
