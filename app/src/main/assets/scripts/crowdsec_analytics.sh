# Аналитика CrowdSec из локальной БД /var/lib/crowdsec/data/crowdsec.db (read-only) + счётчики дропов nftables. Root.
# Параметр: DAYS (1 | 7 | 30, по умолчанию 1).
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

DAYS="${DAYS:-1}"
case "$DAYS" in 1|7|30) ;; *) DAYS=1 ;; esac

DB="/var/lib/crowdsec/data/crowdsec.db"

if [ -r "$DB" ] && command -v python3 >/dev/null 2>&1; then
  python3 - "$DB" "$DAYS" <<'PY'
import sqlite3, sys
from datetime import datetime, timedelta, timezone

db_path = sys.argv[1]
days = int(sys.argv[2])

con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=5.0)
cur = con.cursor()

now = datetime.now(timezone.utc)
cutoff_dt = now - timedelta(days=days)
cutoff = cutoff_dt.strftime("%Y-%m-%d %H:%M:%S")

base_where = "source_ip IS NOT NULL AND source_ip != '' AND (simulated = 0 OR simulated IS NULL) AND substr(created_at, 1, 19) >= ?"

total, uniq = cur.execute(
    f"SELECT COUNT(*), COUNT(DISTINCT source_ip) FROM alerts WHERE {base_where}",
    (cutoff,),
).fetchone()

print("@@SUMMARY")
print(f"source=sqlite")
print(f"days={days}")
print(f"total_alerts={total or 0}")
print(f"unique_ips={uniq or 0}")

print("@@TIMELINE")
if days == 1:
    # 24 часовых интервала (UTC)
    buckets = {}
    start_h = (now - timedelta(hours=23)).replace(minute=0, second=0, microsecond=0)
    keys = []
    for i in range(24):
        dt = start_h + timedelta(hours=i)
        k = dt.strftime("%Y-%m-%d %H")
        keys.append((k, dt.strftime("%H:00")))
        buckets[k] = 0
    for k, c in cur.execute(
        f"SELECT substr(created_at, 1, 13) AS b, COUNT(*) FROM alerts WHERE {base_where} GROUP BY b",
        (cutoff,),
    ):
        if k in buckets:
            buckets[k] = c
    for k, label in keys:
        print(f"{label}\t{buckets[k]}")
else:
    buckets = {}
    start_d = (now - timedelta(days=days - 1)).replace(hour=0, minute=0, second=0, microsecond=0)
    keys = []
    for i in range(days):
        dt = start_d + timedelta(days=i)
        k = dt.strftime("%Y-%m-%d")
        keys.append((k, dt.strftime("%d.%m")))
        buckets[k] = 0
    for k, c in cur.execute(
        f"SELECT substr(created_at, 1, 10) AS b, COUNT(*) FROM alerts WHERE {base_where} GROUP BY b",
        (cutoff,),
    ):
        if k in buckets:
            buckets[k] = c
    for k, label in keys:
        print(f"{label}\t{buckets[k]}")

print("@@TOP_SCENARIOS")
for sc, c in cur.execute(
    f"SELECT scenario, COUNT(*) AS cnt FROM alerts WHERE {base_where} GROUP BY scenario ORDER BY cnt DESC LIMIT 10",
    (cutoff,),
):
    print(f"{sc}\t{c}")

print("@@TOP_COUNTRIES")
for cc, c in cur.execute(
    f"SELECT CASE WHEN source_country IS NULL OR source_country = '' THEN '??' ELSE source_country END AS cc, COUNT(*) AS cnt FROM alerts WHERE {base_where} GROUP BY cc ORDER BY cnt DESC LIMIT 10",
    (cutoff,),
):
    print(f"{cc}\t{c}")

print("@@TOP_IPS")
for ip, cc, c, sc, asn in cur.execute(
    f"""SELECT source_ip,
               COALESCE(NULLIF(source_country, ''), '??'),
               COUNT(*) AS cnt,
               MAX(scenario),
               COALESCE(source_as_name, '')
        FROM alerts
        WHERE {base_where}
        GROUP BY source_ip
        ORDER BY cnt DESC
        LIMIT 10""",
    (cutoff,),
):
    asn_clean = str(asn).replace("\t", " ").replace("\n", " ")
    print(f"{ip}\t{cc}\t{c}\t{sc}\t{asn_clean}")

print("@@HISTORY")
for row in cur.execute(
    """SELECT a.id,
              substr(a.created_at, 1, 19),
              a.source_ip,
              a.scenario,
              COALESCE(NULLIF(a.source_country, ''), ''),
              COALESCE(a.events_count, 0),
              (SELECT COUNT(*) FROM decisions d WHERE d.alert_decisions = a.id) AS dec_cnt,
              COALESCE(a.source_as_name, '')
       FROM alerts a
       WHERE a.source_ip IS NOT NULL AND a.source_ip != '' AND (a.simulated = 0 OR a.simulated IS NULL)
       ORDER BY a.id DESC
       LIMIT 120"""
):
    aid, ts, ip, sc, cc, ev, dcnt, asn = row
    asn_clean = str(asn).replace("\t", " ").replace("\n", " ")
    print(f"{aid}\t{ts}\t{ip}\t{sc}\t{cc}\t{ev}\t{dcnt}\t{asn_clean}")

con.close()
PY
else
  echo '@@SUMMARY'
  echo 'source=none'
  echo "days=$DAYS"
  echo 'total_alerts=0'
  echo 'unique_ips=0'
fi

echo '@@NFT_DROPS'
if command -v nft >/dev/null 2>&1; then
  parse_nft_table() {
    fam=$1; tbl=$2; pref=$3
    nft -t list table "$fam" "$tbl" 2>/dev/null | awk -v p="$pref" '
      /^[[:space:]]*counter[[:space:]]+[A-Za-z0-9_.-]+[[:space:]]*\{/ {
        name=$2
      }
      /packets[[:space:]]+[0-9]+[[:space:]]+bytes[[:space:]]+[0-9]+/ && name != "" {
        pk=$2; by=$4
        if (name == "processed") { proc_p += pk; proc_b += by }
        else if (index(name, "CAPI") > 0 || index(name, "-lists") > 0) { capi_p += pk; capi_b += by }
        else { loc_p += pk; loc_b += by }
        name=""
      }
      END {
        printf "%s_processed_pkts=%.0f\n%s_processed_bytes=%.0f\n", p, proc_p+0, p, proc_b+0
        printf "%s_capi_pkts=%.0f\n%s_capi_bytes=%.0f\n", p, capi_p+0, p, capi_b+0
        printf "%s_local_pkts=%.0f\n%s_local_bytes=%.0f\n", p, loc_p+0, p, loc_b+0
      }
    '
  }
  parse_nft_table ip crowdsec v4
  parse_nft_table ip6 crowdsec6 v6
fi

echo '@@END'
