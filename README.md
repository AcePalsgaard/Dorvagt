# Dørvagt / Call Bouncer

Local caller-ID/spam API (FastAPI + SQLite) on Digitaliseringsstyrelsens Nummerregister (CC0), plus an Android CallScreeningService app (`android/`).

[Watch the Dørvagt 1.12 demo](https://rhea.dk/dorvagt-1.12-demo.mp4) · [Test instructions](android/PLAY_REVIEW.md)

The 36-second walkthrough shows four offline simulations on Android 10. No live calls were made.

## Install (services)
```bash
sudo apt install python3.14-venv   # once
./install.sh                        # venv, API key, import, systemd --user units
```
Key: `~/.config/callerid/env`. API: `:8099`. Weekly import: `callerid-update.timer`.

## curl
```bash
KEY=$(grep -oP 'CALLERID_API_KEY=\K.*' ~/.config/callerid/env)
curl -s http://localhost:8099/health
curl -s -H "X-API-Key: $KEY" http://localhost:8099/lookup/20301234
curl -s -H "X-API-Key: $KEY" http://localhost:8099/lookup/%2B22212345678
curl -s -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{"number":"+4533333333","note":"sælger"}' http://localhost:8099/block
curl -s -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{"number":"33333333"}' http://localhost:8099/allow
curl -s -H "X-API-Key: $KEY" -X DELETE http://localhost:8099/allow/33333333
curl -s -H "X-API-Key: $KEY" http://localhost:8099/lists
```

## Verdict
allowlist → safe · blocklist → spam · foreign: high-risk code → spam, else suspicious · DK: series Tildelt → safe, Ledig/Historisk/Ansøgt → spam, not in register → unknown.
`operator` is the range holder; a ported number may now be with another operator.

## Tests
`.venv/bin/pytest -q`

## Android
`android/`, build on Titan: `gradlew.bat assembleDebug`. Emulator test: `adb emu gsm call <number>`.
