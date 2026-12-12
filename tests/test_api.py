import pytest

from callerid import importer
from tests.conftest import SAMPLE


def test_parse_skips_non_phone_and_expands_wildcards():
    rows = importer.parse(SAMPLE)
    assert len(rows) == 7
    r = next(r for r in rows if r[0] == "2030efgh")
    assert r[1:4] == (8, 20300000, 20309999)
    assert any(r[0] == "*8182efgh" and r[2] == 81820000 for r in rows)


def test_load_refuses_truncated_download(tmp_path):
    from callerid import db
    with pytest.raises(RuntimeError):
        importer.load(db.connect(tmp_path / "x.db"), importer.parse(SAMPLE))


def test_requires_api_key(client):
    assert client.get("/lookup/20301234", headers={"X-API-Key": "wrong"}).status_code == 401
    assert client.get("/health").status_code == 200


@pytest.mark.parametrize("raw", ["20301234", "+4520301234", "004520301234", "20 30 12 34"])
def test_danish_mobile_assigned_is_safe(client, raw):
    r = client.get(f"/lookup/{raw}").json()
    assert r["e164"] == "+4520301234"
    assert r["country"] == "DK"
    assert r["number_type"] == "mobile"
    assert r["operator"] == "Telenor A/S"
    assert r["assigned"] is True
    assert r["verdict"] == "safe"


def test_unassigned_series_is_spam(client):
    r = client.get("/lookup/32991234").json()
    assert r["assigned"] is False and r["range_status"] == "Ledig"
    assert r["verdict"] == "spam"


def test_narrowest_and_tildelt_wins(client):
    r = client.get("/lookup/32150123").json()
    assert r["operator"] == "New A/S" and r["verdict"] == "safe"


def test_service_number(client):
    r = client.get("/lookup/80100123").json()
    assert r["number_type"] == "service"


def test_not_in_register_is_unknown(client):
    r = client.get("/lookup/61234567").json()
    assert r["range"] is None and r["verdict"] == "unknown"


def test_foreign_is_suspicious(client):
    r = client.get("/lookup/%2B4687654321").json()  # Sweden
    assert r["country"] == "SE" and r["verdict"] == "suspicious"


def test_high_risk_country_is_spam(client):
    r = client.get("/lookup/%2B22212345678").json()  # Mauritania
    assert r["verdict"] == "spam"


def test_garbage_is_unknown(client):
    r = client.get("/lookup/hello").json()
    assert r["verdict"] == "unknown" and r["e164"] is None


def test_block_allow_roundtrip(client):
    assert client.post("/block", json={"number": "20301234", "note": "sælger"}).json()["e164"] == "+4520301234"
    assert client.get("/lookup/20301234").json()["verdict"] == "spam"
    client.post("/allow", json={"number": "+4520301234"})
    assert client.get("/lookup/20301234").json()["verdict"] == "safe"
    lists = client.get("/lists").json()
    assert lists["blocklist"] == [] and lists["allowlist"][0]["e164"] == "+4520301234"
    # allowlist beats high-risk country
    client.post("/allow", json={"number": "+22212345678"})
    assert client.get("/lookup/%2B22212345678").json()["verdict"] == "safe"
    assert client.delete("/allow/%2B22212345678").json()["removed"] == 1


def test_block_bad_number_422(client):
    assert client.post("/block", json={"number": "nope"}).status_code == 422


def test_block_bulk(client):
    r = client.post("/block/bulk", json={"numbers": ["33333333", "+46 70 123 45 67", "abc", "33333333"]})
    assert r.json() == {"added": 2, "skipped": 1}
    assert client.get("/lookup/33333333").json()["verdict"] == "spam"
    assert client.post("/block/bulk", json={"numbers": ["1"] * 1001}).status_code == 413


def test_test_numbers(client):
    for n, v in [("+4500000001", "spam"), ("+4500000002", "suspicious"), ("+45 00 00 00 03", "safe"),
                 ("+4500000004", "unknown")]:
        r = client.get(f"/lookup/{n}").json()
        assert r["verdict"] == v and r["reasons"] == ["test number"] and "test" not in r
