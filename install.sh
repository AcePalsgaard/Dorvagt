#!/usr/bin/env bash
# Needs once: sudo apt install python3.14-venv
set -euo pipefail
cd "$(dirname "$0")"
[ -x .venv/bin/python ] || python3 -m venv .venv
.venv/bin/pip install -q -r requirements.txt
mkdir -p ~/.config/callerid && chmod 700 ~/.config/callerid
if [ ! -f ~/.config/callerid/env ]; then
  umask 077
  echo "CALLERID_API_KEY=$(python3 -c 'import secrets;print(secrets.token_urlsafe(32))')" > ~/.config/callerid/env
fi
mkdir -p ~/.config/systemd/user
cp systemd/callerid-* ~/.config/systemd/user/
systemctl --user daemon-reload
.venv/bin/python -m callerid.importer
systemctl --user enable --now callerid-api.service callerid-update.timer
systemctl --user --no-pager status callerid-api.service | head -5
