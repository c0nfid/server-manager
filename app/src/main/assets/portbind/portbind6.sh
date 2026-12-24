#!/usr/bin/env bash
# portbind6: перенаправление входящих IPv4-соединений на IPv6-адрес по порту.
# NAT в nftables не переводит IPv4 в IPv6, поэтому используется однопроцессный прокси realm:
# на каждую запись и протокол создаётся свой systemd-юнит. Юниты и есть хранилище записей.
set -Eeuo pipefail
export LC_ALL=C
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
umask 022
VERSION=2.0.0
UNITS=/etc/systemd/system
PB4_DB=/var/lib/portbind/rules.tsv
LOCK=/run/portbind6.lock
CREATED=()

die() { printf 'Ошибка: %s\n' "$*" >&2; exit 1; }
usage() {
    cat <<'EOF'
portbind6 — перенаправление входящих IPv4 TCP/UDP на IPv6 (realm).

  portbind6 add IN_PORT HOST OUT_PORT [tcp|udp|both] [BIND_IPv4]
  portbind6 list              TSV: порт, протокол, вход, цель, выходной порт, состояние
  portbind6 delete IN_PORT
  portbind6 migrate           перевести старые юниты socat на realm
  portbind6 version

HOST: IPv6-адрес или домен с AAAA-записью. BIND_IPv4: адрес сервера или '*'.
EOF
}
port() {
    [[ $1 =~ ^[0-9]{1,5}$ ]] || return 1
    local n=$((10#$1))
    ((n >= 1 && n <= 65535)) || return 1
    printf '%s\n' "$n"
}
ipv4() {
    local part
    local -a oct
    [[ $1 =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || return 1
    IFS=. read -r -a oct <<< "$1"
    for part in "${oct[@]}"; do ((10#$part <= 255)) || return 1; done
}
# Адрес, на который можно проксировать: не ::, не multicast, не link-local, не IPv4-mapped.
usable6() {
    [[ $1 == *:* && $1 != *[!0-9a-f:]* ]] || return 1
    [[ $1 != :: && $1 != ff* && $1 != fe[89ab]?:* && $1 != ::ffff:* ]]
}
# Проверка IPv6 перед добавлением: ядро, а затем маршрут до самой цели.
require_ipv6() {
    { grep -q . /proc/net/if_inet6 2>/dev/null && [[ $(cat /proc/sys/net/ipv6/conf/all/disable_ipv6) != 1 ]]; } ||
        die 'IPv6 на сервере отключён или не поддерживается ядром.'
    ip -6 route get "$1" >/dev/null 2>&1 || die "IPv6 недоступен: нет маршрута до $1"
}
sync_crowdsec() {
    if [[ -x /usr/local/sbin/srvmgr-crowdsec-portbind-sync ]]; then
        /usr/local/sbin/srvmgr-crowdsec-portbind-sync --quiet 2>/dev/null || true
    fi
}
units_of() { compgen -G "$UNITS/portbind6-$1-*.service" || true; }
write_unit() {
    local p=$1 proto=$2 bind=$3 name=$4 out=$5 target=$4 listen_ip exec_cmd tasks_max realm
    [[ $name != *:* ]] || target="[$name]"
    realm=$(command -v realm || true)
    listen_ip=0.0.0.0
    [[ $bind == '*' ]] || listen_ip=$bind
    if [[ $proto == udp ]]; then
        [[ -n $realm ]] || die 'Не установлен realm (требуется для однопроцессного UDP).'
        exec_cmd="$realm -u -t --udp-timeout 120 --dns-mode ipv6_only -l $listen_ip:$p -r $target:$out"
        tasks_max=64
    elif [[ -n $realm ]]; then
        exec_cmd="$realm --tcp-timeout 10 --dns-mode ipv6_only -l $listen_ip:$p -r $target:$out"
        tasks_max=64
    else
        local socat opts
        socat=$(command -v socat || true)
        [[ -n $socat ]] || die 'Не установлен realm (или socat для TCP).'
        opts="reuseaddr,fork,max-children=512"
        [[ $bind == '*' ]] || opts+=",bind=$bind"
        exec_cmd="$socat TCP4-LISTEN:$p,$opts TCP6:$target:$out,connect-timeout=10"
        tasks_max=1100
    fi
    CREATED+=("portbind6-$p-$proto.service")
    cat > "$UNITS/portbind6-$p-$proto.service" <<EOF
# portbind6 $p $proto $bind $name $out
[Unit]
Description=portbind6 $proto :$p -> $target:$out
Wants=network-online.target
After=network-online.target crowdsec-firewall-bouncer.service
StartLimitIntervalSec=0

[Service]
ExecStart=$exec_cmd
Restart=always
RestartSec=3
DynamicUser=yes
AmbientCapabilities=CAP_NET_BIND_SERVICE
CapabilityBoundingSet=CAP_NET_BIND_SERVICE
NoNewPrivileges=yes
LimitNOFILE=65536
TasksMax=$tasks_max

[Install]
WantedBy=multi-user.target
EOF
}
remove_units() {
    local unit
    for unit in "$@"; do
        systemctl disable --now "$unit" >/dev/null 2>&1 || true
        rm -f -- "$UNITS/$unit"
    done
    systemctl daemon-reload
}
# Незавершённый add не должен оставлять половину записи.
cleanup() {
    local rc=$?
    if ((rc != 0 && ${#CREATED[@]})); then remove_units "${CREATED[@]}"; fi
    exit "$rc"
}
add_rule() {
    (($# >= 3 && $# <= 5)) || die 'add: IN_PORT HOST OUT_PORT [tcp|udp|both] [BIND_IPv4]'
    local p out proto=${4:-both} bind=${5:-*} name=${2,,} ip pr flag unit
    p=$(port "$1") || die 'Входной порт: 1–65535.'
    out=$(port "$3") || die 'Выходной порт: 1–65535.'
    proto=${proto,,}
    [[ $proto == tcp || $proto == udp || $proto == both ]] || die 'Протокол: tcp, udp или both.'
    [[ $bind == '*' ]] || ipv4 "$bind" || die 'Входной адрес: * или IPv4 этого сервера.'
    command -v realm >/dev/null || die 'Не установлен realm. Переустановите модуль portbind6.'
    name=${name#[}; name=${name%]}
    if [[ $name == *:* ]]; then
        usable6 "$name" || die 'Недопустимый IPv6-адрес цели.'
        ip=$name
    else
        [[ ${#name} -le 253 && $name =~ ^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$ && $name =~ [a-z] ]] ||
            die 'Цель: IPv6-адрес или домен.'
        # ::ffff:x.x.x.x означает, что у домена только IPv4.
        ip=$(timeout 15 getent ahostsv6 "$name" | awk '$1 !~ /^(::ffff:|fe80)/ {print $1; exit}') || true
        [[ -n $ip ]] || die "У домена $name нет AAAA-записи."
    fi
    require_ipv6 "$ip"

    [[ -z $(units_of "$p") ]] || die "Порт $p уже занят записью portbind6."
    if [[ -f $PB4_DB ]] && awk -F '\t' -v p="$p" '$1 == p {f=1} END {exit !f}' "$PB4_DB"; then
        die "Порт $p уже перенаправляется в portbind (IPv4)."
    fi
    local -a kinds=("$proto")
    [[ $proto != both ]] || kinds=(tcp udp)
    for pr in "${kinds[@]}"; do
        flag=-t; [[ $pr == tcp ]] || flag=-u
        [[ -z $(ss -H -4 -l -n "$flag" "sport = :$p") ]] || die "Порт $p/$pr уже слушает другая программа."
    done

    trap cleanup EXIT
    for pr in "${kinds[@]}"; do write_unit "$p" "$pr" "$bind" "$name" "$out"; done
    systemctl daemon-reload
    for unit in "${CREATED[@]}"; do systemctl enable --now "$unit" >/dev/null 2>&1 || die "Не запустился $unit"; done
    sleep 1
    for unit in "${CREATED[@]}"; do
        systemctl is-active --quiet "$unit" || die "$unit завершился: journalctl -u $unit"
    done
    CREATED=()
    sync_crowdsec
    printf 'Добавлено: IPv4 :%s (%s) → [%s]:%s\n' "$p" "$proto" "$name" "$out"
    if [[ $proto != udp ]] && ! timeout 5 bash -c 'exec 3<>"/dev/tcp/$1/$2"' _ "$ip" "$out" 2>/dev/null; then
        printf 'Предупреждение: [%s]:%s сейчас не отвечает по TCP.\n' "$ip" "$out"
    fi
    if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q '^Status: active'; then
        for pr in "${kinds[@]}"; do printf 'UFW включён, разрешите вход: ufw allow %s/%s\n' "$p" "$pr"; done
    fi
}
list_rules() {
    local file p proto bind name out state key
    local -A protos=() rest=() states=()
    for file in "$UNITS"/portbind6-*.service; do
        [[ -f $file ]] || continue
        read -r _ _ p proto bind name out < "$file"
        state=$(systemctl is-active "${file##*/}" 2>/dev/null) || true
        key=$p
        [[ -z ${protos[$key]+x} ]] || proto=both
        protos[$key]=$proto
        rest[$key]="$bind"$'\t'"$name"$'\t'"$out"
        [[ ${states[$key]:-active} != active ]] || states[$key]=${state:-unknown}
    done
    for key in "${!protos[@]}"; do
        printf '%s\t%s\t%s\t%s\n' "$key" "${protos[$key]}" "${rest[$key]}" "${states[$key]}"
    done | sort -n
}
delete_rule() {
    (($# == 1)) || die 'delete: укажите входной порт.'
    local p file
    local -a found=()
    p=$(port "$1") || die 'Неверный входной порт.'
    while read -r file; do [[ -z $file ]] || found+=("${file##*/}"); done <<< "$(units_of "$p")"
    ((${#found[@]})) || die "Порт $p отсутствует."
    remove_units "${found[@]}"
    sync_crowdsec
    printf 'Удалено перенаправление порта %s.\n' "$p"
}
migrate_units() {
    command -v realm >/dev/null || die 'Не установлен realm.'
    local file unit p proto bind name out count=0
    local -a migrated=()
    for file in "$UNITS"/portbind6-*.service; do
        [[ -f $file ]] || continue
        grep -q '^ExecStart=.*socat' "$file" || continue
        read -r _ _ p proto bind name out < "$file"
        [[ -n $p && -n $proto && -n $bind && -n $name && -n $out ]] || continue
        unit=${file##*/}
        CREATED=()
        write_unit "$p" "$proto" "$bind" "$name" "$out"
        migrated+=("$unit")
        count=$((count + 1))
    done
    CREATED=()
    if ((count == 0)); then
        printf 'Все юниты portbind6 уже используют realm.\n'
        return 0
    fi
    systemctl daemon-reload
    for unit in "${migrated[@]}"; do
        systemctl restart "$unit"
        systemctl is-active --quiet "$unit" || die "$unit не запустился после миграции: journalctl -u $unit"
    done
    sync_crowdsec
    printf 'Переведено на realm юнитов: %d\n' "$count"
}
main() {
    local command=${1:-help}
    (($# == 0)) || shift
    case $command in
        help|-h|--help) usage; return 0 ;;
        version|--version) echo "$VERSION"; return 0 ;;
    esac
    ((EUID == 0)) || die 'Запустите через sudo.'
    [[ -d /run/systemd/system ]] || die 'Для portbind6 нужен systemd.'
    exec 9> "$LOCK"
    flock -w 30 9 || die 'Другой процесс занят; повторите позже.'
    case $command in
        add) add_rule "$@" ;;
        list) list_rules ;;
        delete) delete_rule "$@" ;;
        migrate) migrate_units ;;
        *) die "Неизвестная команда: $command (см. help)" ;;
    esac
}
main "$@"
