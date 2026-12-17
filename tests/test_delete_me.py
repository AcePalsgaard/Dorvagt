from callerid import auth, config


def test_delete_me_only_own_lists(client, monkeypatch):
    monkeypatch.setattr(config, "SESSION_SECRET", "s3cret")
    monkeypatch.setattr(config, "DEBUG_KEY", "dbg")
    s1 = auth.issue("debug", "a" * 20)["session"]
    s2 = auth.issue("debug", "b" * 20)["session"]
    h1, h2 = {"Authorization": f"Bearer {s1}", "X-API-Key": ""}, {"Authorization": f"Bearer {s2}", "X-API-Key": ""}
    assert client.post("/block", json={"number": "+4520301234"}, headers=h1).status_code == 200
    assert client.post("/allow", json={"number": "+4520301235"}, headers=h1).status_code == 200
    assert client.post("/block", json={"number": "+4520301236"}, headers=h2).status_code == 200
    r = client.delete("/me", headers=h1)
    assert r.json() == {"blocked": 1, "allowed": 1}
    assert client.delete("/me", headers=h2).json() == {"blocked": 1, "allowed": 0}
    assert client.delete("/me", headers=h2).json() == {"blocked": 0, "allowed": 0}
