import time

import pytest

from callerid import auth, config

PKG = "dk.rhea.callerid"


@pytest.fixture
def app_client(client, monkeypatch):
    monkeypatch.setattr(config, "SESSION_SECRET", "s3cret")
    monkeypatch.setattr(config, "DEBUG_KEY", "dbg")
    monkeypatch.setattr(config, "PLAY_CERT_SHA256", "")
    monkeypatch.setattr(config, "PLAY_REQUIRE_LICENSED", True)
    monkeypatch.setattr(config, "PLAY_MIN_DEVICE", "none")
    monkeypatch.setattr(auth, "_nonces", {})
    monkeypatch.setattr(auth, "_hits", {})
    client.headers.pop("X-API-Key")
    return client


def payload(nonce, **over):
    p = {
        "requestDetails": {"requestPackageName": PKG, "requestHash": nonce,
                           "timestampMillis": str(int(time.time() * 1000))},
        "appIntegrity": {"appRecognitionVerdict": "PLAY_RECOGNIZED", "packageName": PKG,
                         "certificateSha256Digest": ["abc"]},
        "deviceIntegrity": {"deviceRecognitionVerdict": ["MEETS_DEVICE_INTEGRITY"]},
        "accountDetails": {"appLicensingVerdict": "LICENSED"},
    }
    for k, v in over.items():
        p[k] = {**p[k], **v}
    return p


def play_session(c, monkeypatch, **over):
    n = c.post("/auth/nonce").json()["nonce"]
    monkeypatch.setattr(auth, "decode_play_token", lambda t: payload(n, **over))
    return c.post("/auth/session", json={"nonce": n, "token": "tok"})


def test_no_credentials_rejected(app_client):
    assert app_client.get("/lookup/20301234").status_code == 401


def test_admin_key_still_works(app_client):
    r = app_client.get("/lookup/20301234", headers={"X-API-Key": "test-key"})
    assert r.status_code == 200


def test_play_session_flow(app_client, monkeypatch):
    r = play_session(app_client, monkeypatch)
    assert r.status_code == 200 and r.json()["kind"] == "play"
    h = {"Authorization": "Bearer " + r.json()["session"]}
    assert app_client.get("/lookup/20301234", headers=h).json()["verdict"] == "safe"
    assert app_client.post("/block", json={"number": "33333333"}, headers=h).status_code == 200
    # admin-only endpoints stay closed to app sessions
    assert app_client.get("/lists", headers=h).status_code == 401
    assert app_client.get("/calls", headers=h).status_code == 401


@pytest.mark.parametrize("over", [
    {"appIntegrity": {"appRecognitionVerdict": "UNRECOGNIZED_VERSION"}},
    {"accountDetails": {"appLicensingVerdict": "UNLICENSED"}},
    {"requestDetails": {"requestPackageName": "evil.app"}},
    {"requestDetails": {"requestHash": "other"}},
    {"requestDetails": {"timestampMillis": "1000"}},
])
def test_bad_verdicts_rejected(app_client, monkeypatch, over):
    assert play_session(app_client, monkeypatch, **over).status_code == 401


def test_nonce_single_use(app_client, monkeypatch):
    n = app_client.post("/auth/nonce").json()["nonce"]
    monkeypatch.setattr(auth, "decode_play_token", lambda t: payload(n))
    assert app_client.post("/auth/session", json={"nonce": n, "token": "t"}).status_code == 200
    assert app_client.post("/auth/session", json={"nonce": n, "token": "t"}).status_code == 401


def test_unknown_nonce_never_reaches_google(app_client, monkeypatch):
    def boom(t):
        raise AssertionError("called Google")
    monkeypatch.setattr(auth, "decode_play_token", boom)
    assert app_client.post("/auth/session", json={"nonce": "x", "token": "t"}).status_code == 401


def test_debug_key(app_client, monkeypatch):
    assert app_client.post("/auth/session", json={}, headers={"X-Debug-Key": "nope"}).status_code == 401
    r = app_client.post("/auth/session", json={}, headers={"X-Debug-Key": "dbg"})
    assert r.status_code == 200 and r.json()["kind"] == "debug"
    h = {"Authorization": "Bearer " + r.json()["session"]}
    assert app_client.get("/lookup/20301234", headers=h).status_code == 200
    # switching the debug key off kills existing debug sessions too
    monkeypatch.setattr(config, "DEBUG_KEY", "")
    assert app_client.get("/lookup/20301234", headers=h).status_code == 401
    assert app_client.post("/auth/session", json={}, headers={"X-Debug-Key": "dbg"}).status_code == 401


def test_tampered_and_expired_sessions(app_client, monkeypatch):
    s = auth.issue("play")["session"]
    parts = s.split(".")
    parts[3] = str(int(parts[3]) + 999999)
    h = {"Authorization": "Bearer " + ".".join(parts)}
    assert app_client.get("/lookup/20301234", headers=h).status_code == 401
    monkeypatch.setattr(config, "SESSION_TTL", -1)
    h = {"Authorization": "Bearer " + auth.issue("play")["session"]}
    assert app_client.get("/lookup/20301234", headers=h).status_code == 401


def test_rate_limit(app_client, monkeypatch):
    monkeypatch.setattr(config, "SESSION_RATE", 2)
    h = {"Authorization": "Bearer " + auth.issue("play")["session"]}
    codes = [app_client.get("/lookup/20301234", headers=h).status_code for _ in range(3)]
    assert codes == [200, 200, 429]


@pytest.mark.parametrize("verdicts,kind", [
    (["MEETS_DEVICE_INTEGRITY"], "play"),
    (["MEETS_BASIC_INTEGRITY"], "playlow"),
    ([], "playlow"),
])
def test_rooted_allowed_but_low_trust(app_client, monkeypatch, verdicts, kind):
    r = play_session(app_client, monkeypatch, deviceIntegrity={"deviceRecognitionVerdict": verdicts})
    assert r.status_code == 200 and r.json()["kind"] == kind


def test_min_device_configurable(app_client, monkeypatch):
    monkeypatch.setattr(config, "PLAY_MIN_DEVICE", "device")
    r = play_session(app_client, monkeypatch, deviceIntegrity={"deviceRecognitionVerdict": ["MEETS_BASIC_INTEGRITY"]})
    assert r.status_code == 401


def test_low_trust_rate_limit(app_client, monkeypatch):
    monkeypatch.setattr(config, "SESSION_RATE_LOW", 1)
    h = {"Authorization": "Bearer " + auth.issue("playlow")["session"]}
    codes = [app_client.get("/lookup/20301234", headers=h).status_code for _ in range(2)]
    assert codes == [200, 429]


def test_lists_are_per_installation(app_client, monkeypatch):
    def sess(inst):
        n = app_client.post("/auth/nonce").json()["nonce"]
        monkeypatch.setattr(auth, "decode_play_token", lambda t: payload(n))
        r = app_client.post("/auth/session", json={"nonce": n, "token": "t", "installation": inst})
        return {"Authorization": "Bearer " + r.json()["session"]}
    a, b = sess("a" * 36), sess("b" * 36)
    assert app_client.post("/block", json={"number": "20301234"}, headers=a).status_code == 200
    assert app_client.get("/lookup/20301234", headers=a).json()["verdict"] == "spam"
    # other installation and the shared list are unaffected; global data still applies
    assert app_client.get("/lookup/20301234", headers=b).json()["verdict"] == "safe"
    assert app_client.get("/lookup/20301234", headers={"X-API-Key": "test-key"}).json()["verdict"] == "safe"
    # same installation, new session -> same list
    assert app_client.get("/lookup/20301234", headers=sess("a" * 36)).json()["verdict"] == "spam"
