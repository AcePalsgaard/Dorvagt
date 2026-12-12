from datetime import datetime, timedelta, timezone

import psycopg

from callerid import app as app_mod, calllog, config

NOW = datetime(2026, 12, 12, 12, 0, tzinfo=timezone.utc)


def _calls(*ages, verdict="unknown"):
    return [{"ts": NOW - a, "verdict": verdict, "reason": None} for a in ages]


def _res(verdict="unknown", reasons=None):
    return {"verdict": verdict, "reasons": list(reasons or ["series not in Nummerregister"])}


def test_first_call():
    r = calllog.assess(_res(), calllog.summarize([], NOW))
    assert r["history"]["assessment"] == "first call" and r["verdict"] == "unknown"


def test_burst_escalates_unknown_to_suspicious():
    h = calllog.summarize(_calls(timedelta(minutes=5), timedelta(minutes=20)), NOW)
    r = calllog.assess(_res(), h)
    assert r["history"]["assessment"] == "burst"
    assert r["verdict"] == "suspicious"
    assert "3x in 1 h" in r["reasons"][-1]


def test_burst_never_blocks_and_respects_lists():
    h = calllog.summarize(_calls(timedelta(minutes=5), timedelta(minutes=20)), NOW)
    assert calllog.assess(_res("safe", ["Danish series is assigned"]), h)["verdict"] == "safe"
    r = calllog.assess(_res("safe", ["on allowlist"]), dict(h))
    assert r["verdict"] == "safe" and r["reasons"] == ["on allowlist"]


def test_regular_caller_and_earlier_spam():
    h = calllog.summarize(_calls(*(timedelta(days=d) for d in (1, 3, 9))), NOW)
    assert h["days_seen"] == 3 and h["calls_7d"] == 2
    assert calllog.assess(_res(), h)["history"]["assessment"] == "regular caller"
    h = calllog.summarize(_calls(timedelta(days=2), verdict="spam"), NOW)
    assert calllog.assess(_res(), h)["history"]["assessment"] == "earlier spam"


def test_lookup_works_without_log(client):
    r = client.get("/lookup/20301234").json()
    assert r["verdict"] == "safe" and "history" not in r


def test_lookup_survives_db_down(client, monkeypatch):
    monkeypatch.setattr(config, "PG_DSN", "postgresql://x:y@127.0.0.1:1/none")
    monkeypatch.setattr(app_mod, "_log", None)
    r = client.get("/lookup/20301234")
    assert r.status_code == 200 and r.json()["verdict"] == "safe"
    monkeypatch.setattr(app_mod, "_log", None)


def test_log_and_history(pg_client):
    for _ in range(3):
        r = pg_client.get("/lookup/+4532101234").json()  # assigned -> safe
    assert r["history"]["calls"] == 2 and r["history"]["assessment"] == "burst"
    assert r["verdict"] == "safe"
    pg_client.get("/lookup/32101234?src=manual")
    h = pg_client.get("/history/32101234").json()
    assert h["e164"] == "+4532101234" and h["summary"]["calls"] == 3  # manual not counted
    recent = pg_client.get("/calls").json()
    assert len(recent) == 4 and recent[0]["src"] == "manual"


def test_burst_on_unknown_series(pg_client):
    verdicts = [pg_client.get("/lookup/+4570701234").json()["verdict"] for _ in range(3)]
    assert verdicts == ["unknown", "unknown", "suspicious"]


def test_retention_purge(pg_client):
    pg_client.get("/lookup/20301234")
    with psycopg.connect(config.PG_DSN, autocommit=True) as c:
        c.execute("UPDATE call_log SET ts = now() - make_interval(days => %s)", (config.LOG_DAYS + 1,))
    assert app_mod.get_log().purge() == 1
    assert pg_client.get("/calls").json() == []


def test_access_log_masks_numbers():
    import logging
    rec = logging.LogRecord("uvicorn.access", 20, "", 0, '%s - "%s %s"', ("ip", "GET", "/lookup/+4520301234?src=call"), None)
    app_mod._MaskNumbers().filter(rec)
    assert "4520301234" not in rec.getMessage()


def test_forget_number(pg_client):
    pg_client.get("/lookup/20301234")
    assert pg_client.delete("/calls/20301234").json()["removed"] >= 1
    assert pg_client.get("/history/20301234").json()["summary"]["calls"] == 0
    assert pg_client.delete("/calls/20301234", headers={"X-API-Key": "wrong"}).status_code == 401
