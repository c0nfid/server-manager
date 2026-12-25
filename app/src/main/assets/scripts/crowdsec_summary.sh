# Быстрая сводка CrowdSec с одного сервера для мультисерверного экрана (читает SQLite read-only + nftables). Root.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

echo '@@INSTALLED'
if command -v cscli >/dev/null 2>&1; then echo yes; else echo no; echo '@@END'; exit 0; fi

echo '@@STATE'
VER=$(cscli version 2>/dev/null | sed -n 's/^version:[[:space:]]*//p' | head -n 1)
ENG=$(systemctl is-active crowdsec 2>/dev/null || echo inactive)
if systemctl list-unit-files 2>/dev/null | grep -q '^crowdsec-firewall-bouncer\.service'; then
  BNC=$(systemctl is-active crowdsec-firewall-bouncer 2>/dev/null || echo inactive)
else
  BNC=none
fi
echo "version=$VER"
echo "engine=$ENG"
echo "bouncer=$BNC"

DB="/var/lib/crowdsec/data/crowdsec.db"
if [ -r "$DB" ] && command -v python3 >/dev/null 2>&1; then
  python3 - "$DB" <<'PY'
import sqlite3, sys
from datetime import datetime, timedelta, timezone

con = sqlite3.connect(f"file:{sys.argv[1]}?mode=ro", uri=True, timeout=5.0)
cur = con.cursor()
now = datetime.now(timezone.utc)
now_s = now.strftime("%Y-%m-%d %H:%M:%S")
cut24 = (now - timedelta(hours=24)).strftime("%Y-%m-%d %H:%M:%S")

local_bans = cur.execute(
    "SELECT COUNT(*) FROM decisions WHERE (simulated = 0 OR simulated IS NULL) AND origin NOT IN ('CAPI', 'lists') AND substr(until, 1, 19) > ?",
    (now_s,),
).fetchone()[0] or 0
capi_bans = cur.execute(
    "SELECT COUNT(*) FROM decisions WHERE (simulated = 0 OR simulated IS NULL) AND origin IN ('CAPI', 'lists') AND substr(until, 1, 19) > ?",
    (now_s,),
).fetchone()[0] or 0

w24 = "source_ip IS NOT NULL AND source_ip != '' AND (simulated = 0 OR simulated IS NULL) AND substr(created_at, 1, 19) >= ?"
a24, u24 = cur.execute(f"SELECT COUNT(*), COUNT(DISTINCT source_ip) FROM alerts WHERE {w24}", (cut24,)).fetchone()

print(f"local_bans={local_bans}")
print(f"capi_decisions={capi_bans}")
print(f"alerts_24h={a24 or 0}")
print(f"unique_ips_24h={u24 or 0}")

print("@@TIMELINE")
start_h = (now - timedelta(hours=23)).replace(minute=0, second=0, microsecond=0)
buckets = {}
keys = []
for i in range(24):
    dt = start_h + timedelta(hours=i)
    k = dt.strftime("%Y-%m-%d %H")
    keys.append((k, dt.strftime("%H:00")))
    buckets[k] = 0
for k, c in cur.execute(f"SELECT substr(created_at, 1, 13) AS b, COUNT(*) FROM alerts WHERE {w24} GROUP BY b", (cut24,)):
    if k in buckets:
        buckets[k] = c
for k, label in keys:
    print(f"{label}\t{buckets[k]}")

print("@@TOP_SCENARIOS")
for sc, c in cur.execute(f"SELECT scenario, COUNT(*) AS cnt FROM alerts WHERE {w24} GROUP BY scenario ORDER BY cnt DESC LIMIT 8", (cut24,)):
    print(f"{sc}\t{c}")

print("@@TOP_COUNTRIES")
for cc, c in cur.execute(f"SELECT CASE WHEN source_country IS NULL OR source_country = '' THEN '??' ELSE source_country END AS cc, COUNT(*) AS cnt FROM alerts WHERE {w24} GROUP BY cc ORDER BY cnt DESC LIMIT 8", (cut24,)):
    print(f"{cc}\t{c}")

print("@@TOP_IPS")
for ip, cc, c, sc in cur.execute(f"SELECT source_ip, COALESCE(NULLIF(source_country, ''), '??'), COUNT(*) AS cnt, MAX(scenario) FROM alerts WHERE {w24} GROUP BY source_ip ORDER BY cnt DESC LIMIT 10", (cut24,)):
    print(f"{ip}\t{cc}\t{c}\t{sc}")

con.close()
PY
fi

echo '@@NFT_DROPS'
if command -v nft >/dev/null 2>&1; then
  {
    nft -t list table ip crowdsec 2>/dev/null || true
    nft -t list table ip6 crowdsec6 2>/dev/null || true
  } | awk '
    /^[[:space:]]*counter[[:space:]]+[A-Za-z0-9_.-]+[[:space:]]*\{/ { name=$2 }
    /packets[[:space:]]+[0-9]+[[:space:]]+bytes[[:space:]]+[0-9]+/ && name != "" {
      pk=$2; by=$4
      if (name == "processed") { proc_p += pk; proc_b += by }
      else if (index(name, "CAPI") > 0 || index(name, "-lists") > 0) { capi_p += pk; capi_b += by }
      else { loc_p += pk; loc_b += by }
      name=""
    }
    END {
      printf "capi_pkts=%.0f\ncapi_bytes=%.0f\nlocal_pkts=%.0f\nlocal_bytes=%.0f\nprocessed_pkts=%.0f\nprocessed_bytes=%.0f\n", capi_p+0, capi_b+0, loc_p+0, loc_b+0, proc_p+0, proc_b+0
    }
  '
fi

echo '@@END'
