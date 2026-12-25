# Поиск IP/подсети по всем активным решениям CrowdSec (включая Community Blocklist CAPI), истории алертов и белым спискам. Root.
# Параметр: TARGET=<ip или CIDR>.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

[ -n "$TARGET" ] || { echo "Укажите IP или CIDR" >&2; exit 1; }
command -v cscli >/dev/null 2>&1 || { echo "CrowdSec не установлен" >&2; exit 1; }

echo '@@DECISIONS'
case "$TARGET" in
  */*) cscli decisions list -a -r "$TARGET" -o raw 2>/dev/null || true ;;
  *)   cscli decisions list -a -i "$TARGET" -o raw 2>/dev/null || true ;;
esac

echo '@@WHITELIST'
WL1=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
WL2=/etc/crowdsec/parsers/s02-enrich/02-portbind-whitelist.yaml
IN_LOCAL=no
IN_PB=no
[ -f "$WL1" ] && grep -qF "\"$TARGET\"" "$WL1" 2>/dev/null && IN_LOCAL=yes
[ -f "$WL2" ] && grep -qF "\"$TARGET\"" "$WL2" 2>/dev/null && IN_PB=yes
echo "local=$IN_LOCAL"
echo "portbind=$IN_PB"

echo '@@ALERTS'
DB="/var/lib/crowdsec/data/crowdsec.db"
if [ -r "$DB" ] && command -v python3 >/dev/null 2>&1; then
  python3 - "$DB" "$TARGET" <<'PY'
import sqlite3, sys
db_path, target = sys.argv[1], sys.argv[2]
con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=5.0)
for row in con.execute(
    """SELECT id, substr(created_at, 1, 19), source_ip, scenario,
              COALESCE(NULLIF(source_country, ''), ''), COALESCE(events_count, 0),
              (SELECT COUNT(*) FROM decisions d WHERE d.alert_decisions = alerts.id),
              COALESCE(source_as_name, '')
       FROM alerts
       WHERE source_ip = ? OR source_value = ? OR source_range = ?
       ORDER BY id DESC
       LIMIT 25""",
    (target, target, target),
):
    aid, ts, ip, sc, cc, ev, dcnt, asn = row
    asn_clean = str(asn).replace("\t", " ").replace("\n", " ")
    print(f"{aid}\t{ts}\t{ip}\t{sc}\t{cc}\t{ev}\t{dcnt}\t{asn_clean}")
con.close()
PY
fi

echo '@@END'
