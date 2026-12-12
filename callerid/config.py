import ipaddress
import os
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
DB_PATH = Path(os.environ.get("CALLERID_DB", BASE_DIR / "data" / "callerid.db"))
# Admin key (curl/scripts, X-API-Key). Never shipped in a release app build.
# Old app builds (<= 1.2) have it baked in: rotate it once the Play build runs.
API_KEY = os.environ.get("CALLERID_API_KEY", "")

# App sessions (see auth.py). Empty secret = sessions off.
SESSION_SECRET = os.environ.get("CALLERID_SESSION_SECRET", "")
SESSION_TTL = int(os.environ.get("CALLERID_SESSION_TTL", str(24 * 3600)))
SESSION_RATE = int(os.environ.get("CALLERID_SESSION_RATE", "300"))  # requests / 10 min
# Debug builds trade this for a session. Empty = debug access off.
DEBUG_KEY = os.environ.get("CALLERID_DEBUG_KEY", "")

# Google Play Integrity.
PLAY_PACKAGE = "dk.rhea.callerid"
PLAY_SA_FILE = Path(os.environ.get(
    "CALLERID_PLAY_SA_FILE", Path.home() / ".config" / "callerid" / "play-integrity-sa.json"))
PLAY_CERT_SHA256 = os.environ.get("CALLERID_PLAY_CERT_SHA256", "")  # optional extra pin
PLAY_REQUIRE_LICENSED = os.environ.get("CALLERID_PLAY_REQUIRE_LICENSED", "1") == "1"
# Minimum device verdict: none (rooted phones allowed, user decision 2026-12-12), basic, device, strong.
# Below "device" the session is low-trust and gets CALLERID_SESSION_RATE_LOW instead.
PLAY_MIN_DEVICE = os.environ.get("CALLERID_PLAY_MIN_DEVICE", "none")
SESSION_RATE_LOW = int(os.environ.get("CALLERID_SESSION_RATE_LOW", "100"))  # requests / 10 min

# Digitaliseringsstyrelsens Nummerregister (CC0). Found in the SPA at
# https://nummerregister.sdfi.dk/App/nlfilter -> spa.config.txt (ApiUrl=/Api/NL/) -> ExportCsv.
# Empty filters = full register.
REGISTER_CSV_URL = (
    "https://nummerregister.sdfi.dk/Api/NL/ExportCsv?NumberSerie=&CustomerNumber="
    "&NumberRessource=&Provider=&CvrNumber=&State="
    "&legend=Nummerserie;Nummerressource;Status;Antal;Udbyder;CVR;Kundenummer;Kundeadresse"
)
# Refuse to replace the table if the download looks truncated.
MIN_SERIES = 5000

# Country calling codes known for wangiri / premium-rate call-back fraud.
# Override with CALLERID_HIGH_RISK="216,222,..." if needed.
_DEFAULT_HIGH_RISK = (
    # Africa
    "216,222,223,224,225,226,227,228,229,231,232,233,234,235,236,237,238,239,"
    "240,241,242,243,244,245,247,252,253,257,261,269,"
    # Pacific / small island premium ranges
    "675,676,677,678,679,682,683,685,686,687,688,689,690,691,692,"
    # International networks, satellite, premium
    "870,881,882,883,979,"
    # Other frequent wangiri origins
    "960,992,993,994,996,998"
)
HIGH_RISK_CC = {
    int(x) for x in os.environ.get("CALLERID_HIGH_RISK", _DEFAULT_HIGH_RISK).split(",") if x.strip()
}
HOME_REGION = "DK"

# Test numbers: always the same verdict, logged with src=test (kept out of stats and history).
# +45 00 00 00 0x is not a Danish number series, so no real caller can hit these.
TEST_NUMBERS = {
    "+4500000001": "spam",
    "+4500000002": "suspicious",
    "+4500000003": "safe",
    "+4500000004": "unknown",
}

# Call log (homelab Postgres). Empty DSN = no logging.
PG_DSN = os.environ.get("CALLERID_PG_DSN", "")
# 90 days: enough for the history assessment (burst = 1 h / 24 h, regular = 3 days),
# kept short for GDPR data minimisation (art. 5(1)(e)).
LOG_DAYS = int(os.environ.get("CALLERID_LOG_DAYS", "90"))

# Dashboard (/dashboard): only direct clients from these networks, never via the proxy.
INTERNAL_NETS = [ipaddress.ip_network(n.strip()) for n in
                 os.environ.get("CALLERID_INTERNAL_NETS", "10.0.0.0/24,127.0.0.0/8").split(",") if n.strip()]
GATEWAY_IPS = {x.strip() for x in os.environ.get("CALLERID_GATEWAY_IPS", "10.0.0.121").split(",") if x.strip()}
INTERNAL_ALLOW_TESTCLIENT = False
