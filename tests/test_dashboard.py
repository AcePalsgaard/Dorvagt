import pytest
from starlette.requests import Request

from callerid import config, dashboard

H = {"X-Requested-With": "callerid"}
VIA_PROXY = {"X-Forwarded-For": "203.0.113.5"}


@pytest.fixture
def dash(pg_client, monkeypatch):
    monkeypatch.setattr(config, "INTERNAL_ALLOW_TESTCLIENT", True)
    for n in ("+4532991234", "+4532991234", "20301234", "+2252001234"):
        pg_client.get(f"/lookup/{n}")
    pg_client.post("/block", json={"number": "40112233"})
    pg_client.get("/lookup/40112233")  # spam only because of the user's own blocklist
    pg_client.headers.pop("X-API-Key")
    return pg_client


def _req(host, headers=()):
    return Request({"type": "http", "client": (host, 1234),
                    "headers": [(k.lower().encode(), v.encode()) for k, v in headers]})


@pytest.mark.parametrize("host,headers,ok", [
    ("10.0.0.250", (), True),
    ("127.0.0.1", (), True),
    ("10.0.0.121", (), False),                         # NPM gateway = public traffic
    ("10.0.0.250", (("X-Forwarded-For", "1.2.3.4"),), False),
    ("10.0.0.250", (("CF-Connecting-IP", "1.2.3.4"),), False),
    ("192.168.50.20", (), False),                      # other networks over VPN
    ("203.0.113.5", (), False),
])
def test_is_internal(host, headers, ok):
    assert dashboard.is_internal(_req(host, headers)) is ok


def test_dashboard_hidden_from_public(dash):
    assert dash.get("/dashboard", headers=VIA_PROXY).status_code == 404
    assert dash.get("/dash/api/calls", headers=VIA_PROXY).status_code == 404
    assert dash.get("/dash/api/number/32991234", headers=VIA_PROXY).status_code == 404
    assert dash.post("/dash/api/list/allow/32991234", headers={**VIA_PROXY, **H}).status_code == 404


def test_public_page_and_stats(dash):
    assert "Dørvagt" in dash.get("/", headers=VIA_PROXY).text
    s = dash.get("/public/api/stats?days=7", headers=VIA_PROXY).json()
    assert sum(t["n"] for t in s["totals"]) == 5
    shown = {n["e164"] for n in s["spam_numbers"]}
    # not the blocklisted one, not safe ones; foreign high-risk numbers masked
    assert shown == {"+4532991234", "+225 \u2022\u2022\u2022\u2022\u202234"}
    assert set(s["spam_numbers"][0]) == {"e164", "n", "last", "reason"}  # no timestamps of single calls


def test_public_never_lists_allowlisted(dash):
    dash.post("/dash/api/list/allow/32991234", headers=H)
    s = dash.get("/public/api/stats", headers=VIA_PROXY).json()
    assert "+4532991234" not in {n["e164"] for n in s["spam_numbers"]}


def test_internal_stats_search_detail_and_lists(dash):
    assert 'id="rows"' in dash.get("/dashboard").text
    s = dash.get("/dash/api/stats?days=7").json()
    assert s["top"][0]["e164"] == "+4532991234" and s["top"][0]["n"] == 2
    assert dash.get("/dash/api/calls?verdict=spam").json()["total"] == 4
    assert dash.get("/dash/api/calls?q=2030").json()["total"] == 1
    assert dash.get("/dash/api/calls?since=2000-01-01&until=2000-01-02").json()["total"] == 0
    d = dash.get("/dash/api/number/32991234").json()
    assert d["summary"]["calls"] == 2 and d["info"]["verdict"] == "spam"
    assert dash.post("/dash/api/list/allow/32991234").status_code == 403  # CSRF header missing
    assert dash.post("/dash/api/list/allow/32991234", headers=H).status_code == 200
    assert dash.get("/dash/api/number/32991234").json()["info"]["verdict"] == "safe"
    assert dash.post("/dash/api/list/clear/32991234", headers=H).json() == {"removed": 1}


def test_static_assets_no_traversal(dash):
    assert dash.get("/dashboard/dash.css").status_code == 200
    assert dash.get("/dashboard/chart.js").status_code == 200
    assert dash.get("/dashboard/..%2Fapp.py").status_code == 404
    assert dash.get("/dashboard/public.html").status_code == 404


def test_public_number_masking():
    assert dashboard.public_number("+4532991234", "Danish series not assigned (Ledig): likely spoofed") == "+4532991234"
    assert dashboard.public_number("+2342012345678", "high-risk country code +234").startswith("+234 \u2022")
    assert dashboard.public_number("+2342012345678", "high-risk country code +234").endswith("78")
    assert "2012345" not in dashboard.public_number("+2342012345678", "x")
