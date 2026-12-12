import sqlite3
from pathlib import Path

SCHEMA = """
CREATE TABLE IF NOT EXISTS series (
    pattern    TEXT NOT NULL,      -- as in register, e.g. 2030efgh
    digits     INTEGER NOT NULL,   -- length of numbers in the series
    from_num   INTEGER NOT NULL,
    to_num     INTEGER NOT NULL,
    range_type TEXT NOT NULL,      -- Nummerressource (Danish)
    kind       TEXT NOT NULL,      -- mobile / fixed_line / service / m2m
    status     TEXT NOT NULL,      -- Tildelt / Ledig / Ansøgt / Historisk
    operator   TEXT
);
CREATE INDEX IF NOT EXISTS ix_series ON series(digits, from_num, to_num);

CREATE TABLE IF NOT EXISTS meta (
    key   TEXT PRIMARY KEY,
    value TEXT
);
"""


LEGACY = "legacy"  # owner of the shared list (admin key, dashboard, old app builds)


def _list_tables(con):
    for t in ("blocklist", "allowlist"):
        cols = [r[1] for r in con.execute(f"PRAGMA table_info({t})")]
        if cols and "owner" not in cols:  # migrate the old shared table
            con.executescript(f"""ALTER TABLE {t} RENAME TO {t}_old;
                CREATE TABLE {t} (owner TEXT NOT NULL, e164 TEXT NOT NULL, note TEXT,
                                  added TEXT NOT NULL DEFAULT (datetime('now')),
                                  PRIMARY KEY (owner, e164));
                INSERT INTO {t}(owner,e164,note,added) SELECT '{LEGACY}',e164,note,added FROM {t}_old;
                DROP TABLE {t}_old;""")
        elif not cols:
            con.execute(f"""CREATE TABLE {t} (owner TEXT NOT NULL, e164 TEXT NOT NULL, note TEXT,
                            added TEXT NOT NULL DEFAULT (datetime('now')), PRIMARY KEY (owner, e164))""")


def connect(path: Path | str) -> sqlite3.Connection:
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    con = sqlite3.connect(path, timeout=10, check_same_thread=False)
    con.row_factory = sqlite3.Row
    con.execute("PRAGMA journal_mode=WAL")
    con.executescript(SCHEMA)
    _list_tables(con)
    return con


STATUS_RANK = "CASE status WHEN 'Tildelt' THEN 0 WHEN 'Ansøgt' THEN 1 WHEN 'Ledig' THEN 2 ELSE 3 END"


def find_series(con: sqlite3.Connection, national: str):
    """Narrowest matching series; on ties prefer Tildelt."""
    return con.execute(
        f"""SELECT * FROM series
            WHERE digits = ? AND from_num <= ? AND to_num >= ?
            ORDER BY (to_num - from_num), {STATUS_RANK} LIMIT 1""",
        (len(national), int(national), int(national)),
    ).fetchone()
