"""Download Nummerregister CSV and replace the `series` table.

Usage: python -m callerid.importer [--file local.csv]
"""
import argparse
import csv
import io
import re
import sys
import urllib.request
from datetime import datetime, timezone

from . import config, db

PATTERN = re.compile(r"^(\d+)([a-z]*)$")


def classify(range_type: str) -> str | None:
    t = range_type.lower()
    if "mobilkommunikation" in t:
        return "mobile"
    if "fastnetkommunikation" in t:
        return "fixed_line"
    if "m2m" in t:
        return "m2m"
    if any(k in t for k in ("frikald", "overtakserede", "kortnummer", "servicenummer")):
        return "service"
    return None  # NSPC, MNC, DNIC, IIN, ... not phone numbers


def parse(text: str) -> list[tuple]:
    rows = []
    reader = csv.reader(io.StringIO(text), delimiter=";")
    next(reader, None)  # header
    for r in reader:
        if len(r) < 5:
            continue
        pattern, range_type, status, _count, operator = (x.strip() for x in r[:5])
        kind = classify(range_type)
        m = PATTERN.match(pattern.lstrip("*"))
        if not kind or not m:
            continue
        prefix, wild = m.group(1), len(m.group(2))
        rows.append((
            pattern, len(prefix) + wild,
            int(prefix + "0" * wild), int(prefix + "9" * wild),
            range_type, kind, status, operator or None,
        ))
    return rows


def download() -> str:
    req = urllib.request.Request(config.REGISTER_CSV_URL, headers={"User-Agent": "callerid-local/1.0"})
    with urllib.request.urlopen(req, timeout=300) as resp:
        return resp.read().decode("latin-1")


def load(con, rows: list[tuple], min_series: int = config.MIN_SERIES) -> int:
    if len(rows) < min_series:
        raise RuntimeError(f"only {len(rows)} series parsed (< {min_series}); keeping old data")
    with con:
        con.execute("DELETE FROM series")
        con.executemany("INSERT INTO series VALUES (?,?,?,?,?,?,?,?)", rows)
        now = datetime.now(timezone.utc).isoformat(timespec="seconds")
        con.execute("INSERT OR REPLACE INTO meta VALUES ('register_updated', ?)", (now,))
        con.execute("INSERT OR REPLACE INTO meta VALUES ('register_series', ?)", (str(len(rows)),))
    return len(rows)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--file", help="import a local CSV instead of downloading")
    args = ap.parse_args()
    text = open(args.file, encoding="latin-1").read() if args.file else download()
    n = load(db.connect(config.DB_PATH), parse(text))
    print(f"imported {n} number series into {config.DB_PATH}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
