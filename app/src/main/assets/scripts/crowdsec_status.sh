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

echo '@@INSTALLING'
if ps -eo args 2>/dev/null | grep -E 'install\.crowdsec\.net|(apt-get|dpkg|dnf|yum)[[:space:]].*crowdsec' | grep -qv grep; then
  echo yes
else
  echo no
fi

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

  echo '@@DOCKER_NGINX'
  HAS_DOCKER=$(command -v docker >/dev/null 2>&1 && echo yes || echo no)
  echo "docker=$HAS_DOCKER"
  BNC_DOCKER_OK=no
  if [ -f "$CFG" ]; then
    if [ "${MODE:-}" = "nftables" ] && [ "${HAS_FWD:-no}" = "yes" ]; then
      BNC_DOCKER_OK=yes
    elif [ "${MODE:-}" = "iptables" ]; then
      IPT_BLK=$(awk '/^iptables_chains:/{f=1; next} f && /^[^[:space:]#-]/ {f=0} f {print}' "$CFG")
      printf '%s\n' "$IPT_BLK" | grep -qE '^[[:space:]]*-[[:space:]]*DOCKER-USER([[:space:]]|$)' && BNC_DOCKER_OK=yes
    fi
  fi
  echo "bouncer_docker_ok=$BNC_DOCKER_OK"
  echo "docker_whitelist=$([ -f /etc/crowdsec/parsers/s02-enrich/03-docker-whitelist.yaml ] && echo yes || echo no)"
  echo "nginx_collection=$(cscli collections list -o raw 2>/dev/null | grep -q '^crowdsecurity/nginx,enabled' && echo yes || echo no)"
  ACQ=/etc/crowdsec/acquis.d/20-nginx-docker.yaml
  ACQ_MODE=none
  ACQ_TARGET=""
  if [ -f "$ACQ" ]; then
    if grep -qE '^[[:space:]]*source:[[:space:]]*docker' "$ACQ"; then
      ACQ_MODE=docker
      ACQ_TARGET=$(awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") {print; exit}}' "$ACQ")
    else
      ACQ_MODE=file
      ACQ_TARGET=$(awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") {print; exit}}' "$ACQ")
    fi
  fi
  echo "acquis_mode=$ACQ_MODE"
  echo "acquis_target=$ACQ_TARGET"
  echo "preset_sensitive=$([ -f /etc/crowdsec/scenarios/local-nginx-sensitive-paths.yaml ] && echo yes || echo no)"
  echo "preset_scanner=$([ -f /etc/crowdsec/scenarios/local-nginx-404-403-scanner.yaml ] && echo yes || echo no)"
  echo "preset_flood=$([ -f /etc/crowdsec/scenarios/local-nginx-http-flood.yaml ] && echo yes || echo no)"
  echo "preset_auth_bf=$([ -f /etc/crowdsec/scenarios/local-nginx-auth-bf.yaml ] && echo yes || echo no)"
  echo "preset_bad_methods=$([ -f /etc/crowdsec/scenarios/local-nginx-bad-methods.yaml ] && echo yes || echo no)"

  echo '@@DOCKER_CONTAINERS'
  if [ "$HAS_DOCKER" = "yes" ]; then
    docker ps --format '{{.Names}}	{{.Image}}	{{.Ports}}' 2>/dev/null | head -n 40 || true
  fi

  echo '@@CUSTOM_FILTERS'
  list_yaml() {
    kind=$1; dir=$2; pat=$3
    for f in "$dir"/$pat; do
      [ -f "$f" ] || continue
      bn=$(basename "$f")
      sz=$(wc -c < "$f" 2>/dev/null | tr -d ' ')
      printf '%s\t%s\t%s\t%s\n' "$kind" "$bn" "$f" "${sz:-0}"
    done
  }
  list_yaml scenario /etc/crowdsec/scenarios 'local-*.yaml'
  list_yaml parser_parse /etc/crowdsec/parsers/s01-parse 'local-*.yaml'
  list_yaml parser_enrich /etc/crowdsec/parsers/s02-enrich 'local-*.yaml'
  list_yaml postoverflow /etc/crowdsec/postoverflows/s01-whitelist 'local-*.yaml'
  [ -f /etc/crowdsec/acquis.d/20-nginx-docker.yaml ] && printf 'acquis\t20-nginx-docker.yaml\t/etc/crowdsec/acquis.d/20-nginx-docker.yaml\t%s\n' "$(wc -c < /etc/crowdsec/acquis.d/20-nginx-docker.yaml 2>/dev/null | tr -d ' ')"
  [ -f /etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml ] && printf 'bouncer\tcrowdsec-firewall-bouncer.yaml\t/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml\t%s\n' "$(wc -c < /etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml 2>/dev/null | tr -d ' ')"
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
