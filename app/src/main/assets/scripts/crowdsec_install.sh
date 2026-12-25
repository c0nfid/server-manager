# Установка CrowdSec + firewall bouncer (nftables/iptables), настройка профилей и согласование с PortBind. Root.
# Параметры: BAN_HOURS (по умолчанию 24), ESCALATE (1|0), SYNC_PORTBIND (1|0), LONG_BF (1|0), IPV6_RANGE (1|0).
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C
export DEBIAN_FRONTEND=noninteractive
export APT_LISTCHANGES_FRONTEND=none

die() { echo "$*" >&2; exit 1; }

BAN_HOURS="${BAN_HOURS:-24}"
ESCALATE="${ESCALATE:-1}"
SYNC_PORTBIND="${SYNC_PORTBIND:-1}"
LONG_BF="${LONG_BF:-1}"
IPV6_RANGE="${IPV6_RANGE:-1}"
case "$BAN_HOURS" in ''|*[!0-9]*) die "Неверная длительность бана: $BAN_HOURS" ;; esac
[ "$BAN_HOURS" -ge 1 ] && [ "$BAN_HOURS" -le 8760 ] || die "Длительность бана: 1–8760 ч"

# 1. Установка базовых утилит и официального репозитория CrowdSec.
echo "[1/6] Подготовка репозитория и установка CrowdSec + Firewall Bouncer..."
if command -v apt-get >/dev/null 2>&1; then
  echo "[1/6] apt-get update..."
  apt-get update -q
  echo "[1/6] Установка базовых пакетов (curl, gnupg, ca-certificates)..."
  apt-get install -y -q ca-certificates curl gnupg apt-transport-https
  echo "[2/6] Подключение официального репозитория CrowdSec..."
  curl -fsSL https://install.crowdsec.net | bash
  echo "[2/6] Установка пакета crowdsec..."
  apt-get install -y -q crowdsec
  if command -v nft >/dev/null 2>&1; then
    BOUNCER_PKG="crowdsec-firewall-bouncer-nftables"
  else
    BOUNCER_PKG="crowdsec-firewall-bouncer-iptables"
  fi
  echo "[3/6] Установка $BOUNCER_PKG..."
  apt-get install -y -q "$BOUNCER_PKG"
elif command -v dnf >/dev/null 2>&1 || command -v yum >/dev/null 2>&1; then
  PM=dnf; command -v dnf >/dev/null 2>&1 || PM=yum
  echo "[1/6] Установка базовых пакетов ($PM)..."
  "$PM" install -y ca-certificates curl
  echo "[2/6] Подключение официального репозитория CrowdSec..."
  curl -fsSL https://install.crowdsec.net | bash
  echo "[2/6] Установка пакета crowdsec..."
  "$PM" install -y crowdsec
  if command -v nft >/dev/null 2>&1; then
    echo "[3/6] Установка crowdsec-firewall-bouncer-nftables..."
    "$PM" install -y crowdsec-firewall-bouncer-nftables
  else
    echo "[3/6] Установка crowdsec-firewall-bouncer-iptables..."
    "$PM" install -y crowdsec-firewall-bouncer-iptables
  fi
else
  die "Поддерживаются Debian/Ubuntu (apt) и RHEL/Alma/Rocky/Fedora (dnf/yum)."
fi

# 2. Локальный whitelist собственных публичных IP сервера (защита от самоблокировки).
echo "[4/6] Настройка белого списка сервера и профилей бана (${BAN_HOURS}ч)..."
mkdir -p /etc/crowdsec/parsers/s02-enrich
WL=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
if [ ! -f "$WL" ]; then
  SELF_IPS=$(ip -4 -o addr show scope global 2>/dev/null | awk '{sub(/\/.*/,"",$4); print $4}' | sort -u || true)
  if [ -n "$SELF_IPS" ]; then
    {
      echo 'name: local/server-whitelist'
      echo 'description: "Whitelist server public IPs to prevent self-ban"'
      echo 'whitelist:'
      echo '  reason: "Server own public IP"'
      echo '  ip:'
      for ip in $SELF_IPS; do
        echo "    - \"$ip\""
      done
    } > "$WL"
  fi
fi

# 3. Настройка профилей бана (срок + опциональная эскалация SSH включая ssh-time-based-bf).
PROF=/etc/crowdsec/profiles.yaml
[ -f "${PROF}.orig" ] || cp -a "$PROF" "${PROF}.orig" 2>/dev/null || true
TMP_P=$(mktemp)
trap 'rm -f "$TMP_P"' EXIT
if [ "$ESCALATE" = "1" ]; then
  H1=$BAN_HOURS
  H2=$((BAN_HOURS * 3))
  H3=$((BAN_HOURS * 7))
  H4=$((BAN_HOURS * 30))
  [ "$H4" -gt 720 ] && H4=720
  cat > "$TMP_P" <<EOF
name: alert_only_impossible_travel
filters:
 - Alert.GetScenario() in [
     "crowdsecurity/impossible-travel",
     "crowdsecurity/impossible-travel-user"
   ]
on_success: break
---
name: ssh_bruteforce_escalating
filters:
 - Alert.GetScope() in ["Ip", "Range"] && Alert.GetScenario() in [
     "crowdsecurity/ssh-bf",
     "crowdsecurity/ssh-bf_user-enum",
     "crowdsecurity/ssh-slow-bf",
     "crowdsecurity/ssh-slow-bf_user-enum",
     "crowdsecurity/ssh-time-based-bf",
     "crowdsecurity/ssh-time-based-bf_user-enum",
     "crowdsecurity/ssh-cve-2024-6387",
     "local/ssh-long-bf"
   ]
decisions:
 - type: ban
   duration: ${H1}h
duration_expr: "GetDecisionsCount(Alert.GetValue()) == 0 ? '${H1}h' : (GetDecisionsCount(Alert.GetValue()) == 1 ? '${H2}h' : (GetDecisionsCount(Alert.GetValue()) == 2 ? '${H3}h' : '${H4}h'))"
on_success: break
---
name: default_ip_remediation
filters:
 - Alert.Remediation == true && Alert.GetScope() == "Ip"
decisions:
 - type: ban
   duration: ${BAN_HOURS}h
duration_expr: "Sprintf('%dh', (GetDecisionsCount(Alert.GetValue()) + 1) * ${BAN_HOURS})"
on_success: break
---
name: default_range_remediation
filters:
 - Alert.Remediation == true && Alert.GetScope() == "Range"
decisions:
 - type: ban
   duration: ${BAN_HOURS}h
duration_expr: "Sprintf('%dh', (GetDecisionsCount(Alert.GetValue()) + 1) * ${BAN_HOURS})"
on_success: break
EOF
else
  cat > "$TMP_P" <<EOF
name: alert_only_impossible_travel
filters:
 - Alert.GetScenario() in [
     "crowdsecurity/impossible-travel",
     "crowdsecurity/impossible-travel-user"
   ]
on_success: break
---
name: default_ip_remediation
filters:
 - Alert.Remediation == true && Alert.GetScope() == "Ip"
decisions:
 - type: ban
   duration: ${BAN_HOURS}h
on_success: break
---
name: default_range_remediation
filters:
 - Alert.Remediation == true && Alert.GetScope() == "Range"
decisions:
 - type: ban
   duration: ${BAN_HOURS}h
on_success: break
EOF
fi
mv -f "$TMP_P" "$PROF"
chmod 0644 "$PROF"
trap - EXIT

# 3b. Сверхдолгий SSH-брутфорс (24-30ч окно с автосбросом при успешном входе) и IPv6 /64 postoverflow.
if [ "$LONG_BF" = "1" ]; then
  mkdir -p /etc/crowdsec/scenarios
  cat > /etc/crowdsec/scenarios/local-ssh-long-bf.yaml <<'LONGBF'
type: leaky
name: local/ssh-long-bf
description: "Detect low-and-slow SSH bruteforce over 24-30h window (resets on successful login)"
filter: "evt.Meta.service == 'ssh' && evt.Meta.log_type in ['ssh_failed-auth', 'auth_success']"
leakspeed: "6h"
capacity: 5
groupby: evt.Meta.source_ip
cancel_on: "evt.Meta.log_type == 'auth_success'"
blackhole: 1h
reprocess: true
labels:
  service: ssh
  confidence: 3
  spoofable: 0
  classification:
    - attack.T1110
  label: "SSH Long-Window Bruteforce"
  behavior: "ssh:bruteforce"
  remediation: true
LONGBF
  chmod 0644 /etc/crowdsec/scenarios/local-ssh-long-bf.yaml
fi
if [ "$IPV6_RANGE" = "1" ]; then
  cscli postoverflows install crowdsecurity/ipv6_to_range || true
fi

# 4. Установка хелпера согласования PortBind (IPv4) и PortBind6 (IPv4->IPv6) с CrowdSec.
mkdir -p /usr/local/sbin
cat > /usr/local/sbin/srvmgr-crowdsec-portbind-sync <<'SYNC'
#!/usr/bin/env bash
# Автоматически синхронизирует целевые IP PortBind (IPv4) и PortBind6 (IPv4->IPv6)
# в белый список CrowdSec, чтобы ответы от выходных нод никогда не блокировались в forward/input.
set -euo pipefail
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
export LC_ALL=C
QUIET=0
[ "${1:-}" = "--quiet" ] && QUIET=1
log() { [ "$QUIET" = "1" ] || printf '%s\n' "$*"; }

command -v cscli >/dev/null 2>&1 || exit 0
WL_DIR="/etc/crowdsec/parsers/s02-enrich"
WL_FILE="$WL_DIR/02-portbind-whitelist.yaml"
mkdir -p "$WL_DIR"

declare -A SEEN=()
IPS=()
add_ip() {
    local ip=$1
    [[ -n $ip ]] || return 0
    [[ -z ${SEEN[$ip]+x} ]] || return 0
    SEEN[$ip]=1
    IPS+=("$ip")
}

# 1) Собственные публичные IP сервера
while read -r ip; do add_ip "$ip"; done < <(
    ip -4 -o addr show scope global 2>/dev/null | awk '{sub(/\/.*/,"",$4); print $4}'
    ip -6 -o addr show scope global 2>/dev/null | awk '!/tentative|dadfailed/{sub(/\/.*/,"",$4); print $4}'
)

# 2) Целевые IPv4 из portbind (все версии: /var/lib/portbind/rules.tsv)
if [[ -f /var/lib/portbind/rules.tsv ]]; then
    while IFS=$'\t' read -r _p _proto _bh _bi _dh di _dp; do
        [[ $di =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] && add_ip "$di"
    done < /var/lib/portbind/rules.tsv
fi

# 3) Целевые IPv6 из portbind6 (все версии: socat и realm юниты)
for f in /etc/systemd/system/portbind6-*.service; do
    [[ -f $f ]] || continue
    read -r _ _ _p _proto _bind name _out < "$f" || continue
    name=${name#[}; name=${name%]}
    if [[ $name == *:* ]]; then
        add_ip "$name"
    elif [[ -n $name ]]; then
        resolved=$(timeout 5 getent ahostsv6 "$name" 2>/dev/null | awk '$1 !~ /^(::ffff:|fe80)/ {print $1; exit}' || true)
        [[ -n $resolved ]] && add_ip "$resolved"
    fi
done

TMP=$(mktemp)
trap 'rm -f "$TMP"' EXIT
if ((${#IPS[@]} > 0)); then
    {
        echo 'name: local/portbind-whitelist'
        echo 'description: "Auto-synced PortBind/PortBind6 target IPs and server IPs (Server Manager)"'
        echo 'whitelist:'
        echo '  reason: "PortBind/PortBind6 managed endpoint"'
        echo '  ip:'
        printf '%s\n' "${IPS[@]}" | sort -u | while read -r ip; do
            echo "    - \"$ip\""
        done
    } > "$TMP"
fi

CHANGED=0
if ((${#IPS[@]} > 0)); then
    if [[ ! -f $WL_FILE ]] || ! cmp -s "$TMP" "$WL_FILE"; then
        BACKUP=""
        [[ -f $WL_FILE ]] && BACKUP=$(cat "$WL_FILE")
        cp "$TMP" "$WL_FILE"
        chmod 0644 "$WL_FILE"
        if ! crowdsec -t >/dev/null 2>&1; then
            if [[ -n $BACKUP ]]; then printf '%s\n' "$BACKUP" > "$WL_FILE"; else rm -f "$WL_FILE"; fi
            echo "Ошибка проверки crowdsec -t при обновлении 02-portbind-whitelist.yaml" >&2
            exit 1
        fi
        CHANGED=1
    fi
fi

# Снимаем возможные активные баны с целевых IP PortBind.
for ip in "${IPS[@]}"; do
    cscli decisions delete --ip "$ip" >/dev/null 2>&1 || true
done

if ((CHANGED)); then
    systemctl reload crowdsec >/dev/null 2>&1 || true
    log "Обновлён whitelist PortBind/CrowdSec (адресов: ${#IPS[@]}), CrowdSec перезагружен."
else
    log "Whitelist PortBind/CrowdSec уже актуален (адресов: ${#IPS[@]})."
fi
SYNC
chmod 0755 /usr/local/sbin/srvmgr-crowdsec-portbind-sync

# 5. Согласование с PortBind/PortBind6, Docker и проверка конфигурации.
echo "[5/6] Настройка хуков bouncer (PortBind / Docker) и проверка конфигурации..."
if [ "$SYNC_PORTBIND" = "1" ]; then
  # Убеждаемся, что nftables-баунсер включает input + forward и не ломает чужие таблицы.
  CFG=/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml
  if [ -f "$CFG" ] && command -v nft >/dev/null 2>&1; then
    sed -i 's/^[[:space:]]*#[[:space:]]*-[[:space:]]*forward/  - forward/' "$CFG" 2>/dev/null || true
  fi
  if [ -f /etc/systemd/system/portbind.service ] && ! grep -q 'crowdsec-firewall-bouncer\.service' /etc/systemd/system/portbind.service; then
    sed -i 's/^After=\(.*\)$/After=\1 crowdsec-firewall-bouncer.service/' /etc/systemd/system/portbind.service
    systemctl daemon-reload
  fi
  /usr/local/sbin/srvmgr-crowdsec-portbind-sync || true
fi

echo "[6/6] Проверка crowdsec -t и запуск служб..."
crowdsec -t
systemctl enable --now crowdsec
systemctl reload crowdsec 2>/dev/null || systemctl restart crowdsec
if systemctl list-unit-files 2>/dev/null | grep -q '^crowdsec-firewall-bouncer\.service'; then
  systemctl enable --now crowdsec-firewall-bouncer
  systemctl restart crowdsec-firewall-bouncer
fi

echo "CrowdSec установлен и запущен: $(cscli version 2>/dev/null | head -n 1)"
cscli bouncers list 2>/dev/null || true
