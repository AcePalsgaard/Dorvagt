def test_env_report_roundtrip(pg_client):
    r = pg_client.post("/telemetry/env", json={"app_ver": "2.0", "sdk": 34, "maker": "Samsung!", "dialer":
        "com.samsung.android.dialer", "role_held": True, "others": ["com.truecaller", "evil.pkg"]})
    assert r.status_code == 200
    pg_client.post("/telemetry/env", json={"dialer": "x.y", "sdk": 5})
    s = pg_client.get("/env-stats").json()
    assert s["reports"] == 2 and s["dialer"]["com.samsung.android.dialer"] == 1 and s["dialer"]["other"] == 1
    assert s["others"] == {"com.truecaller": 1} and s["maker"]["samsung"] == 1


def test_env_needs_auth(pg_client):
    assert pg_client.post("/telemetry/env", json={}, headers={"X-API-Key": "bad"}).status_code == 401
    assert pg_client.get("/env-stats", headers={"X-API-Key": "bad"}).status_code == 401
