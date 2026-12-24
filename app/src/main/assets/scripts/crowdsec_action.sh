# Управление CrowdSec: баны, белый список, коллекции, профили, hub, console и согласование с PortBind. Root.
# ACTION=start|stop|restart|reload|ban|unban|whitelist_add|whitelist_del|collection_install|collection_remove|postoverflow_install|postoverflow_remove|parser_install|parser_remove|long_bf_enable|long_bf_disable|set_profile|hub_update|enroll|sync_portbind
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v cscli >/dev/null 2>&1 || die "CrowdSec не установлен"

write_local_whitelist() {
  WL=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
  mkdir -p /etc/crowdsec/parsers/s02-enrich
  TMP=$(mktemp)
  trap 'rm -f "$TMP"' EXIT
  if [ -s "$1" ]; then
    {
      echo 'name: local/server-whitelist'
      echo 'description: "Custom whitelist managed by Server Manager"'
      echo 'whitelist:'
      echo '  reason: "Managed by Server Manager"'
      echo '  ip:'
      grep -v '/' "$1" | sort -u | while read -r x; do [ -n "$x" ] && echo "    - \"$x\""; done || true
      if grep -q '/' "$1"; then
        echo '  cidr:'
        grep '/' "$1" | sort -u | while read -r x; do [ -n "$x" ] && echo "    - \"$x\""; done || true
      fi
    } > "$TMP"
    OLD=""
    [ -f "$WL" ] && OLD=$(cat "$WL")
    cp "$TMP" "$WL"
    chmod 0644 "$WL"
    if ! crowdsec -t >/dev/null 2>&1; then
      if [ -n "$OLD" ]; then printf '%s\n' "$OLD" > "$WL"; else rm -f "$WL"; fi
      die "Ошибка валидации crowdsec -t, изменения белого списка отменены"
    fi
  else
    rm -f "$WL"
  fi
  rm -f "$TMP"
  trap - EXIT
  systemctl reload crowdsec
}

case "$ACTION" in
  start)
    systemctl start crowdsec
    systemctl start crowdsec-firewall-bouncer 2>/dev/null || true
    echo "CrowdSec запущен"
    ;;
  stop)
    systemctl stop crowdsec-firewall-bouncer 2>/dev/null || true
    systemctl stop crowdsec
    echo "CrowdSec остановлен"
    ;;
  restart)
    crowdsec -t
    systemctl restart crowdsec
    systemctl restart crowdsec-firewall-bouncer 2>/dev/null || true
    echo "CrowdSec и bouncer перезапущены"
    ;;
  reload)
    crowdsec -t
    systemctl reload crowdsec
    echo "Конфигурация CrowdSec перезагружена"
    ;;
  ban)
    [ -n "$TARGET" ] || die "Укажите IP или подсеть"
    DUR="${DURATION:-24h}"
    RSN="${REASON:-Manual ban (Server Manager)}"
    case "$TARGET" in
      */*) cscli decisions add --range "$TARGET" --duration "$DUR" --reason "$RSN" ;;
      *)   cscli decisions add --ip "$TARGET" --duration "$DUR" --reason "$RSN" ;;
    esac
    ;;
  unban)
    [ -n "$TARGET" ] || die "Укажите IP или подсеть"
    case "$TARGET" in
      */*) cscli decisions delete --range "$TARGET" ;;
      *)   cscli decisions delete --ip "$TARGET" ;;
    esac
    ;;
  whitelist_add)
    [ -n "$TARGET" ] || die "Укажите IP или подсеть"
    LIST=$(mktemp)
    WL=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
    if [ -f "$WL" ]; then
      awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") print}' "$WL" > "$LIST"
    fi
    echo "$TARGET" >> "$LIST"
    write_local_whitelist "$LIST"
    rm -f "$LIST"
    case "$TARGET" in
      */*) cscli decisions delete --range "$TARGET" >/dev/null 2>&1 || true ;;
      *)   cscli decisions delete --ip "$TARGET" >/dev/null 2>&1 || true ;;
    esac
    echo "Добавлено в белый список: $TARGET"
    ;;
  whitelist_del)
    [ -n "$TARGET" ] || die "Укажите IP или подсеть"
    LIST=$(mktemp)
    WL=/etc/crowdsec/parsers/s02-enrich/01-local-whitelist.yaml
    if [ -f "$WL" ]; then
      awk '/^[[:space:]]*-[[:space:]]*/ {gsub(/^[[:space:]]*-[[:space:]]*|[[:space:]"\x27]/,""); if ($0 != "") print}' "$WL" | grep -vxF "$TARGET" > "$LIST" || true
    fi
    write_local_whitelist "$LIST"
    rm -f "$LIST"
    echo "Удалено из белого списка: $TARGET"
    ;;
  collection_install)
    [ -n "$NAME" ] || die "Укажите имя коллекции"
    cscli collections install "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Коллекция установлена: $NAME"
    ;;
  collection_remove)
    [ -n "$NAME" ] || die "Укажите имя коллекции"
    cscli collections remove "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Коллекция удалена: $NAME"
    ;;
  postoverflow_install)
    [ -n "$NAME" ] || die "Укажите имя postoverflow"
    cscli postoverflows install "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Postoverflow установлен: $NAME"
    ;;
  postoverflow_remove)
    [ -n "$NAME" ] || die "Укажите имя postoverflow"
    cscli postoverflows remove "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Postoverflow удалён: $NAME"
    ;;
  parser_install)
    [ -n "$NAME" ] || die "Укажите имя парсера"
    cscli parsers install "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Парсер установлен: $NAME"
    ;;
  parser_remove)
    [ -n "$NAME" ] || die "Укажите имя парсера"
    cscli parsers remove "$NAME"
    crowdsec -t
    systemctl reload crowdsec
    echo "Парсер удалён: $NAME"
    ;;
  long_bf_enable)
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
    if ! crowdsec -t; then
      rm -f /etc/crowdsec/scenarios/local-ssh-long-bf.yaml
      die "Ошибка проверки local-ssh-long-bf.yaml"
    fi
    systemctl reload crowdsec
    echo "Включён сценарий долгого SSH-брутфорса (local/ssh-long-bf: 6 ошибок / 24-30ч, сброс при успешном входе)."
    ;;
  long_bf_disable)
    rm -f /etc/crowdsec/scenarios/local-ssh-long-bf.yaml
    crowdsec -t
    systemctl reload crowdsec
    echo "Сценарий local/ssh-long-bf отключён."
    ;;
  set_profile)
    BAN_HOURS="${BAN_HOURS:-24}"
    ESCALATE="${ESCALATE:-1}"
    case "$BAN_HOURS" in ''|*[!0-9]*) die "Неверная длительность бана" ;; esac
    [ "$BAN_HOURS" -ge 1 ] && [ "$BAN_HOURS" -le 8760 ] || die "Длительность: 1–8760 ч"
    PROF=/etc/crowdsec/profiles.yaml
    BAK=$(mktemp)
    [ -f "$PROF" ] && cp -a "$PROF" "$BAK"
    TMP_P=$(mktemp)
    trap 'rm -f "$TMP_P" "$BAK"' EXIT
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
    cp "$TMP_P" "$PROF"
    chmod 0644 "$PROF"
    if ! crowdsec -t; then
      [ -s "$BAK" ] && cp "$BAK" "$PROF"
      die "Ошибка проверки profiles.yaml, выполнен откат"
    fi
    systemctl reload crowdsec
    echo "Профиль обновлён: бан ${BAN_HOURS}ч, эскалация=$( [ "$ESCALATE" = "1" ] && echo "вкл" || echo "выкл" )"
    ;;
  hub_update)
    cscli hub update
    cscli hub upgrade
    crowdsec -t
    systemctl reload crowdsec
    echo "Hub обновлён"
    ;;
  enroll)
    [ -n "$KEY" ] || die "Укажите ключ подключения из app.crowdsec.net"
    cscli console enroll "$KEY"
    systemctl reload crowdsec
    ;;
  sync_portbind)
    # 1. Обновляем/устанавливаем хелпер синхронизации (работает со всеми версиями portbind и portbind6).
    mkdir -p /usr/local/sbin
    cat > /usr/local/sbin/srvmgr-crowdsec-portbind-sync <<'SYNC'
#!/usr/bin/env bash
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

while read -r ip; do add_ip "$ip"; done < <(
    ip -4 -o addr show scope global 2>/dev/null | awk '{sub(/\/.*/,"",$4); print $4}'
    ip -6 -o addr show scope global 2>/dev/null | awk '!/tentative|dadfailed/{sub(/\/.*/,"",$4); print $4}'
)

if [[ -f /var/lib/portbind/rules.tsv ]]; then
    while IFS=$'\t' read -r _p _proto _bh _bi _dh di _dp; do
        [[ $di =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] && add_ip "$di"
    done < /var/lib/portbind/rules.tsv
fi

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

    # 2. Проверяем конфиг nftables-баунсера (включаем forward для защиты транзита portbind).
    CFG=/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml
    if [ -f "$CFG" ] && command -v nft >/dev/null 2>&1; then
      if grep -qE '^[[:space:]]*mode:[[:space:]]*nftables' "$CFG"; then
        HOOKS_BLK=$(awk '/^nftables_hooks:/{f=1; next} f && /^[^[:space:]#-]/ {f=0} f {print}' "$CFG")
        if ! printf '%s\n' "$HOOKS_BLK" | grep -qE '^[[:space:]]*-[[:space:]]*forward([[:space:]]|$)'; then
          if grep -qE '^[[:space:]]*#[[:space:]]*-[[:space:]]*forward' "$CFG"; then
            sed -i 's/^[[:space:]]*#[[:space:]]*-[[:space:]]*forward/  - forward/' "$CFG"
          elif grep -q '^nftables_hooks:' "$CFG"; then
            sed -i '/^nftables_hooks:/a\  - forward' "$CFG"
          fi
          systemctl restart crowdsec-firewall-bouncer 2>/dev/null || true
          echo "Включён хук forward в crowdsec-firewall-bouncer (защита транзита PortBind)."
        fi
      else
        echo "Внимание: bouncer работает не в режиме nftables. Для совместной работы с PortBind рекомендуется crowdsec-firewall-bouncer-nftables."
      fi
    fi

    # 3. Выравниваем порядок запуска systemd для portbind.service и portbind6-*.service.
    UNIT_CHANGED=0
    if [ -f /etc/systemd/system/portbind.service ] && ! grep -q 'crowdsec-firewall-bouncer\.service' /etc/systemd/system/portbind.service; then
      sed -i 's/^After=\(.*\)$/After=\1 crowdsec-firewall-bouncer.service/' /etc/systemd/system/portbind.service
      UNIT_CHANGED=1
      echo "Обновлён порядок запуска portbind.service (After=crowdsec-firewall-bouncer.service)."
    fi
    for u in /etc/systemd/system/portbind6-*.service; do
      [ -f "$u" ] || continue
      if ! grep -q 'crowdsec-firewall-bouncer\.service' "$u"; then
        sed -i 's/^After=\(.*\)$/After=\1 crowdsec-firewall-bouncer.service/' "$u"
        UNIT_CHANGED=1
      fi
    done
    [ "$UNIT_CHANGED" = "1" ] && systemctl daemon-reload

    # 4. Запускаем синхронизацию whitelist.
    /usr/local/sbin/srvmgr-crowdsec-portbind-sync

    # 5. Проверяем сосуществование таблиц nftables.
    if command -v nft >/dev/null 2>&1; then
      echo "Активные таблицы nftables:"
      nft list tables 2>/dev/null || true
    fi
    ;;
  *)
    die "Неизвестное действие CrowdSec: $ACTION"
    ;;
esac
