# Полное состояние CrowdSec, bouncer и согласования с PortBind/PortBind6. Root.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

echo '@@PKG'
for p in apt-get dnf yum; do
  if command -v "$p" >/dev/null 2>&1; then echo "$p"; break; fi
done

echo '@@NFT'
if command -v nft >/dev/null 2>&1; then echo yes; else echo no; fi

echo '@@INSTALLED'
if command -v cscli >/dev/null 2>&1; then echo yes; else echo no; fi

if command -v cscli >/dev/null 2>&1; then
  echo '@@VERSION'
  cscli version 2>/dev/null | sed -n 's/^version:[[:space:]]*//p' | head -n 1

  echo '@@ENGINE'
  systemctl is-active crowdsec 2>/dev/null || echo inactive

  echo '@@BOUNCER_SVC'
  if systemctl list-unit-files 2>/dev/null | grep -q '^crowdsec-firewall-bouncer\.service'; then
    systemctl is-active crowdsec-firewall-bouncer 2>/dev/null || echo inactive
  else
    echo none
  fi

  echo '@@BOUNCER_CFG'
  CFG=/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml
  if [ -f "$CFG" ]; then
    MODE=$(awk -F: '/^[[:space:]]*mode:/ {gsub(/[[:space:]"\x27]/,"",$2); print $2; exit}' "$CFG")
    SETONLY=$(awk -F: '/^[[:space:]]*set-only:/ {gsub(/[[:space:]"\x27]/,"",$2); print $2; exit}' "$CFG")
    HOOKS_BLK=$(awk '/^nftables_hooks:/{f=1; next} f && /^[^[:space:]#-]/ {f=0} f {print}' "$CFG")
    HAS_IN=$(printf '%s\n' "$HOOKS_BLK" | grep -E '^[[:space:]]*-[[:space:]]*input([[:space:]]|$)' >/dev/null 2>&1 && echo yes || echo no)
    HAS_FWD=$(printf '%s\n' "$HOOKS_BLK" | grep -E '^[[:space:]]*-[[:space:]]*forward([[:space:]]|$)' >/dev/null 2>&1 && echo yes || echo no)
    echo "mode=${MODE:-unknown}"
    echo "set_only=${SETONLY:-false}"
    echo "hook_input=$HAS_IN"
    echo "hook_forward=$HAS_FWD"
  fi

  echo '@@BOUNCERS'
  cscli bouncers list -o raw 2>/dev/null || true

  echo '@@CAPI'
  if cscli capi status 2>&1 | grep -qi 'successfully interact'; then
    echo "status=ok"
  else
    echo "status=error"
  fi
  CAPI_N=$(cscli decisions list -a -o raw 2>/dev/null | awk 'NR>1{c++} END{print c+0}')
  echo "decisions=$CAPI_N"

  echo '@@PROFILE'
  PROF=/etc/crowdsec/profiles.yaml
  if [ -f "$PROF" ]; then
    DUR=$(awk '/^[[:space:]]*duration:/ {gsub(/[[:space:]"\x27]/,"",$2); print $2; exit}' "$PROF")
    ESC=$(grep -q 'ssh_bruteforce_escalating' "$PROF" 2>/dev/null && echo yes || echo no)
    echo "duration=${DUR:-4h}"
    echo "escalate=$ESC"
  fi

  echo '@@COLLECTIONS'
  cscli collections list -o raw 2>/dev/null || true

  echo '@@DECISIONS'
  cscli decisions list -o raw 2>/dev/null || true

  echo '@@ALERTS'
  cscli alerts list -l 15 -o raw 2>/dev/null || true

  echo '@@WHITELIST_LOCAL'
  WL=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
  if [ -f "$WL" ]; then
    awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") print}' "$WL"
  fi

  echo '@@WHITELIST_PB'
  WLP=/etc/crowdsec/parsers/s02-enrich/02-portbind-whitelist.yaml
  if [ -f "$WLP" ]; then
    awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") print}' "$WLP"
  fi

  echo '@@METRICS'
  cscli metrics show acquisition 2>/dev/null || true

  echo '@@MODULES'
  echo "long_bf=$([ -f /etc/crowdsec/scenarios/local-ssh-long-bf.yaml ] && echo yes || echo no)"
  echo "ipv6_to_range=$(cscli postoverflows list -o raw 2>/dev/null | grep -q '^crowdsecurity/ipv6_to_range,enabled' && echo yes || echo no)"
  echo "docker_logs=$(cscli parsers list -o raw 2>/dev/null | grep -q '^crowdsecurity/docker-logs,enabled' && echo yes || echo no)"
fi

echo '@@PORTBIND'
PB4_VER=""
if [ -x /usr/local/sbin/portbind ]; then
  PB4_VER=$(/usr/local/sbin/portbind --version 2>/dev/null | awk '{print $2}')
fi
PB4_RULES=0
if [ -f /var/lib/portbind/rules.tsv ]; then
  PB4_RULES=$(awk 'NF>=7{c++} END{print c+0}' /var/lib/portbind/rules.tsv)
fi
PB6_VER=""
if [ -x /usr/local/sbin/portbind6 ]; then
  PB6_VER=$(/usr/local/sbin/portbind6 version 2>/dev/null)
fi
PB6_RULES=0
for f in /etc/systemd/system/portbind6-*.service; do
  [ -f "$f" ] && PB6_RULES=$((PB6_RULES + 1))
done
NFT_TABLES=""
if command -v nft >/dev/null 2>&1; then
  NFT_TABLES=$(nft list tables 2>/dev/null || true)
fi
NFT_PB=$(printf '%s\n' "$NFT_TABLES" | grep -qx 'table ip portbind' && echo yes || echo no)
NFT_CS=$(printf '%s\n' "$NFT_TABLES" | grep -qx 'table ip crowdsec' && echo yes || echo no)
NFT_CS6=$(printf '%s\n' "$NFT_TABLES" | grep -qx 'table ip6 crowdsec6' && echo yes || echo no)
SYNC_HOOK=$([ -x /usr/local/sbin/srvmgr-crowdsec-portbind-sync ] && echo yes || echo no)
SVC_AFTER="na"
if [ -f /etc/systemd/system/portbind.service ]; then
  if grep -q 'crowdsec-firewall-bouncer\.service' /etc/systemd/system/portbind.service 2>/dev/null; then
    SVC_AFTER="yes"
  else
    SVC_AFTER="no"
  fi
fi
echo "pb4_version=$PB4_VER"
echo "pb4_rules=$PB4_RULES"
echo "pb6_version=$PB6_VER"
echo "pb6_rules=$PB6_RULES"
echo "nft_portbind=$NFT_PB"
echo "nft_crowdsec=$NFT_CS"
echo "nft_crowdsec6=$NFT_CS6"
echo "sync_hook=$SYNC_HOOK"
echo "service_after_ok=$SVC_AFTER"

echo '@@END'
