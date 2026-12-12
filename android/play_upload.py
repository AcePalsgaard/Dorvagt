#!/usr/bin/env python3
"""Upload the release AAB to a Google Play track with the Play Developer API.

  ../.venv/bin/python play_upload.py [--track internal] [--aab PATH] [--dry-run]

Release notes come from app/src/main/play/release-notes/<lang>/<track>.txt
(en-GB is also sent as en-US). Credentials: the service account JSON in
~/.config/callerid/ (env CALLERID_PLAY_PUBLISHER_SA overrides). The account must be
invited in Play Console (Users and permissions) with release rights for this app,
and "Google Play Android Developer API" must be enabled in its Cloud project.
"""
import argparse
import os
import pathlib
import sys

import httpx
from google.auth.transport.requests import Request
from google.oauth2 import service_account

PKG = "dk.rhea.callerid"
HERE = pathlib.Path(__file__).resolve().parent
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PKG}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PKG}"
CFG = pathlib.Path.home() / ".config" / "callerid"


def creds_file() -> pathlib.Path:
    env = os.environ.get("CALLERID_PLAY_PUBLISHER_SA")
    for p in ([pathlib.Path(env)] if env else []) + [CFG / "play-publisher-sa.json",
                                                    CFG / "play-integrity-sa.json"]:
        if p.exists():
            return p
    sys.exit("no service account JSON found in ~/.config/callerid/")


def release_notes(track: str) -> list[dict]:
    notes = []
    base = HERE / "app/src/main/play/release-notes"
    for d in sorted(base.glob("*")):
        f = d / f"{track}.txt"
        if f.exists():
            text = f.read_text(encoding="utf-8").strip()[:500]
            notes.append({"language": d.name, "text": text})
            if d.name == "en-GB":
                notes.append({"language": "en-US", "text": text})
    return notes


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", default="internal")
    ap.add_argument("--aab", default=str(HERE / "app/build/outputs/bundle/release/app-release.aab"))
    ap.add_argument("--dry-run", action="store_true", help="upload and validate, but do not commit")
    a = ap.parse_args()

    aab = pathlib.Path(a.aab)
    if not aab.exists():
        sys.exit(f"missing {aab}: run ./build-release.sh first")
    c = service_account.Credentials.from_service_account_file(
        str(creds_file()), scopes=["https://www.googleapis.com/auth/androidpublisher"])
    c.refresh(Request())
    h = {"Authorization": f"Bearer {c.token}"}

    with httpx.Client(timeout=300, headers=h) as s:
        r = s.post(f"{API}/edits")
        r.raise_for_status()
        edit = r.json()["id"]
        try:
            r = s.post(f"{UPLOAD}/edits/{edit}/bundles", params={"uploadType": "media"},
                       content=aab.read_bytes(), headers={"Content-Type": "application/octet-stream"})
            r.raise_for_status()
            vc = r.json()["versionCode"]
            print(f"uploaded versionCode {vc}")
            body = {"track": a.track, "releases": [{
                "versionCodes": [str(vc)], "status": "completed",
                "releaseNotes": release_notes(a.track)}]}
            r = s.put(f"{API}/edits/{edit}/tracks/{a.track}", json=body)
            r.raise_for_status()
            if a.dry_run:
                r = s.post(f"{API}/edits/{edit}:validate")
                r.raise_for_status()
                print("validated (dry run, not committed)")
                s.delete(f"{API}/edits/{edit}")
                return
            r = s.post(f"{API}/edits/{edit}:commit")
            r.raise_for_status()
            print(f"published versionCode {vc} to {a.track}")
        except httpx.HTTPStatusError as e:
            s.delete(f"{API}/edits/{edit}")
            sys.exit(f"{e.response.status_code}: {e.response.text[:500]}")


if __name__ == "__main__":
    main()
