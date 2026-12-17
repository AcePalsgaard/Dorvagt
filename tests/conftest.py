import pytest
from fastapi.testclient import TestClient

from callerid import app as app_mod, config, db, importer

SAMPLE = """Nummerserie;Nummerressource;Status;Antal;Udbyder;CVR;Kundenummer;Kundeadresse
2030efgh;8-cifrede numre fortrinsvis til mobilkommunikation;Tildelt;10000;Telenor A/S;1;2;x
3210efgh;8-cifrede numre fortrinsvis til fastnetkommunikation;Tildelt;10000;TDC A/S;1;2;x
3299efgh;8-cifrede numre fortrinsvis til fastnetkommunikation;Ledig;10000;;1;2;x
32150fgh;8-cifrede numre fortrinsvis til fastnetkommunikation;Historisk;1000;Old A/S;1;2;x
32150fgh;8-cifrede numre fortrinsvis til fastnetkommunikation;Tildelt;1000;New A/S;1;2;x
80100fgh;Frikaldsnumre;Tildelt;1000;Svc A/S;1;2;x
*8182efgh;8-cifrede numre fortrinsvis til mobilkommunikation;Tildelt;10000;Star ApS;1;2;x
NSPC0-1-12;NSPC-kode;Tildelt;1;Foo;1;2;x
MNC01;MNC-kode;Tildelt;1;Foo;1;2;x
"""
KEY = "test-key"


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(config, "API_KEY", KEY)
    monkeypatch.setattr(config, "DB_PATH", tmp_path / "t.db")
    monkeypatch.setattr(app_mod, "_con", None)
    monkeypatch.setattr(config, "PG_DSN", "")
    monkeypatch.setattr(app_mod, "_log", None)
    importer.load(db.connect(config.DB_PATH), importer.parse(SAMPLE), min_series=1)
    c = TestClient(app_mod.app)
    c.headers["X-API-Key"] = KEY
    return c


@pytest.fixture
def pg_client(client, monkeypatch):
    """client with the call log on a throwaway Postgres DB (CALLERID_TEST_PG_DSN)."""
    import os
    dsn = os.environ.get("CALLERID_TEST_PG_DSN")
    if not dsn:
        pytest.skip("CALLERID_TEST_PG_DSN not set")
    import psycopg
    from callerid import calllog
    with psycopg.connect(dsn, autocommit=True) as c:
        c.execute(calllog.SCHEMA)
        c.execute("TRUNCATE call_log, env_report")
    monkeypatch.setattr(config, "PG_DSN", dsn)
    monkeypatch.setattr(app_mod, "_log", None)
    yield client
    monkeypatch.setattr(app_mod, "_log", None)
