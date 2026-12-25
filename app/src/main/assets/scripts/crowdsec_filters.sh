# Управление фильтрами CrowdSec для Nginx Docker, баунсером Docker и самописными YAML-фильтрами. Root.
# ACTION=docker_bouncer_fix|nginx_docker_setup|nginx_docker_remove|nginx_preset|read|save|delete
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v cscli >/dev/null 2>&1 || die "CrowdSec не установлен"

resolve_filter_path() {
  kind=$1
  name=$2
  case "$name" in
    ''|*/*|*..*|*[' ''	']*) die "Некорректное имя файла: $name" ;;
    *.yaml) ;;
    *) die "Имя фильтра должно оканчиваться на .yaml" ;;
  esac
  case "$kind" in
    scenario)
      case "$name" in local-*.yaml) ;; *) die "Самописный сценарий должен начинаться с local-" ;; esac
      echo "/etc/crowdsec/scenarios/$name"
      ;;
    parser_parse)
      case "$name" in local-*.yaml) ;; *) die "Самописный парсер должен начинаться с local-" ;; esac
      echo "/etc/crowdsec/parsers/s01-parse/$name"
      ;;
    parser_enrich)
      case "$name" in local-*.yaml) ;; *) die "Самописный enrich-парсер должен начинаться с local-" ;; esac
      echo "/etc/crowdsec/parsers/s02-enrich/$name"
      ;;
    postoverflow)
      case "$name" in local-*.yaml) ;; *) die "Самописный postoverflow должен начинаться с local-" ;; esac
      echo "/etc/crowdsec/postoverflows/s01-whitelist/$name"
      ;;
    acquis)
      [ "$name" = "20-nginx-docker.yaml" ] || die "Для acquis разрешён только 20-nginx-docker.yaml"
      echo "/etc/crowdsec/acquis.d/20-nginx-docker.yaml"
      ;;
    bouncer)
      [ "$name" = "crowdsec-firewall-bouncer.yaml" ] || die "Для bouncer разрешён только crowdsec-firewall-bouncer.yaml"
      echo "/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml"
      ;;
    *)
      die "Неизвестный тип фильтра: $kind"
      ;;
  esac
}

validate_and_reload_cs() {
  target_file=$1
  backup_file=$2
  had_prev=$3
  if ! crowdsec -t 2>&1; then
    if [ "$had_prev" = "1" ]; then
      cp -a "$backup_file" "$target_file"
    else
      rm -f "$target_file"
    fi
    die "Ошибка проверки crowdsec -t — изменения отменены"
  fi
  systemctl reload crowdsec
}

case "$ACTION" in
  docker_bouncer_fix)
    echo "[1/3] Настройка crowdsec-firewall-bouncer для перехвата трафика Docker..."
    CFG=/etc/crowdsec/bouncers/crowdsec-firewall-bouncer.yaml
    [ -f "$CFG" ] || die "Файл конфига баунсера не найден: $CFG"
    BAK=$(mktemp)
    trap 'rm -f "$BAK"' EXIT
    cp -a "$CFG" "$BAK"

    MODE=$(awk -F: '/^[[:space:]]*mode:/ {gsub(/[[:space:]"\x27]/,"",$2); print $2; exit}' "$CFG")
    if [ "$MODE" = "nftables" ]; then
      HOOKS_BLK=$(awk '/^nftables_hooks:/{f=1; next} f && /^[^[:space:]#-]/ {f=0} f {print}' "$CFG")
      if ! printf '%s\n' "$HOOKS_BLK" | grep -qE '^[[:space:]]*-[[:space:]]*forward([[:space:]]|$)'; then
        if grep -qE '^[[:space:]]*#[[:space:]]*-[[:space:]]*forward' "$CFG"; then
          sed -i 's/^[[:space:]]*#[[:space:]]*-[[:space:]]*forward/  - forward/' "$CFG"
        elif grep -q '^nftables_hooks:' "$CFG"; then
          sed -i '/^nftables_hooks:/a\  - forward' "$CFG"
        else
          printf '\nnftables_hooks:\n  - input\n  - forward\n' >> "$CFG"
        fi
        echo "Включён хук forward в nftables_hooks (дропает трафик к Docker Nginx и Minecraft)."
      else
        echo "Хук forward в nftables_hooks уже включён."
      fi
    elif [ "$MODE" = "iptables" ]; then
      IPT_BLK=$(awk '/^iptables_chains:/{f=1; next} f && /^[^[:space:]#-]/ {f=0} f {print}' "$CFG")
      if ! printf '%s\n' "$IPT_BLK" | grep -qE '^[[:space:]]*-[[:space:]]*DOCKER-USER([[:space:]]|$)'; then
        if grep -qE '^[[:space:]]*#[[:space:]]*-[[:space:]]*DOCKER-USER' "$CFG"; then
          sed -i 's/^[[:space:]]*#[[:space:]]*-[[:space:]]*DOCKER-USER/  - DOCKER-USER/' "$CFG"
        elif grep -q '^iptables_chains:' "$CFG"; then
          sed -i '/^iptables_chains:/a\  - DOCKER-USER' "$CFG"
        else
          printf '\niptables_chains:\n  - INPUT\n  - DOCKER-USER\n' >> "$CFG"
        fi
        echo "Добавлена цепочка DOCKER-USER в iptables_chains."
      else
        echo "Цепочка DOCKER-USER в iptables_chains уже включена."
      fi
    else
      echo "Внимание: неизвестный режим баунсера (${MODE:-empty}), проверьте $CFG вручную."
    fi

    if command -v crowdsec-firewall-bouncer >/dev/null 2>&1; then
      if ! crowdsec-firewall-bouncer -t -c "$CFG" 2>&1; then
        cp -a "$BAK" "$CFG"
        die "Ошибка проверки конфига баунсера — выполнен откат"
      fi
    fi

    echo "[2/3] Создание whitelist внутренних подсетей Docker (03-docker-whitelist.yaml)..."
    mkdir -p /etc/crowdsec/parsers/s02-enrich
    WL=/etc/crowdsec/parsers/s02-enrich/03-docker-whitelist.yaml
    WL_BAK=$(mktemp)
    HAD_WL=0
    if [ -f "$WL" ]; then cp -a "$WL" "$WL_BAK"; HAD_WL=1; fi
    trap 'rm -f "$BAK" "$WL_BAK"' EXIT
    cat > "$WL" <<'DWL'
name: local/docker-subnets-whitelist
description: "Whitelist Docker bridge and RFC1918 private subnets to prevent self-ban of reverse proxy/backends"
whitelist:
  reason: "Docker / internal network"
  cidr:
    - "127.0.0.0/8"
    - "10.0.0.0/8"
    - "172.16.0.0/12"
    - "192.168.0.0/16"
    - "::1/128"
    - "fc00::/7"
DWL
    chmod 0644 "$WL"
    validate_and_reload_cs "$WL" "$WL_BAK" "$HAD_WL"

    echo "[3/3] Перезапуск crowdsec-firewall-bouncer..."
    systemctl restart crowdsec-firewall-bouncer
    if [ "$MODE" = "nftables" ] && command -v nft >/dev/null 2>&1; then
      echo "Цепочки nftables crowdsec:"
      nft -t list table ip crowdsec 2>/dev/null | grep -E 'chain |hook ' || true
    elif [ "$MODE" = "iptables" ] && command -v iptables >/dev/null 2>&1; then
      echo "Правила DOCKER-USER:"
      iptables -S DOCKER-USER 2>/dev/null || true
    fi
    echo "Баунсер для Docker настроен и активен."
    ;;

  nginx_docker_setup)
    MODE="${MODE:-docker}"
    [ -n "$TARGET" ] || die "Укажите имя контейнера / regex или путь к логам Nginx"
    echo "[1/3] Установка парсеров и коллекций Hub для Nginx Docker..."
    if [ "$MODE" = "docker" ]; then
      cscli parsers install crowdsecurity/docker-logs 2>&1 || true
    fi
    cscli collections install crowdsecurity/nginx 2>&1 || true
    cscli collections install crowdsecurity/http-cve 2>&1 || true
    cscli collections install crowdsecurity/http-dos 2>&1 || true
    cscli scenarios install crowdsecurity/http-generic-bf 2>&1 || true

    echo "[2/3] Запись /etc/crowdsec/acquis.d/20-nginx-docker.yaml ($MODE: $TARGET)..."
    mkdir -p /etc/crowdsec/acquis.d
    ACQ=/etc/crowdsec/acquis.d/20-nginx-docker.yaml
    BAK=$(mktemp)
    HAD=0
    if [ -f "$ACQ" ]; then cp -a "$ACQ" "$BAK"; HAD=1; fi
    trap 'rm -f "$BAK"' EXIT

    if [ "$MODE" = "docker" ]; then
      if printf '%s' "$TARGET" | grep -qE '^[A-Za-z0-9][A-Za-z0-9._-]*$'; then
        cat > "$ACQ" <<EOF
source: docker
container_name:
  - "$TARGET"
labels:
  type: nginx
EOF
      else
        cat > "$ACQ" <<EOF
source: docker
container_name_regexp:
  - "$TARGET"
labels:
  type: nginx
EOF
      fi
    elif [ "$MODE" = "file" ]; then
      cat > "$ACQ" <<EOF
filenames:
  - $TARGET
labels:
  type: nginx
EOF
    else
      die "Неверный режим MODE: $MODE (ожидается docker или file)"
    fi
    chmod 0644 "$ACQ"

    echo "[3/3] Проверка crowdsec -t и перезагрузка..."
    validate_and_reload_cs "$ACQ" "$BAK" "$HAD"
    echo "Сбор логов Nginx Docker настроен ($MODE: $TARGET)."
    cscli metrics show acquisition 2>/dev/null | head -n 30 || true
    ;;

  nginx_docker_remove)
    ACQ=/etc/crowdsec/acquis.d/20-nginx-docker.yaml
    if [ -f "$ACQ" ]; then
      BAK=$(mktemp)
      cp -a "$ACQ" "$BAK"
      trap 'rm -f "$BAK"' EXIT
      rm -f "$ACQ"
      validate_and_reload_cs "$ACQ" "$BAK" "1"
      echo "Сбор логов Nginx Docker (20-nginx-docker.yaml) отключён."
    else
      echo "Файл 20-nginx-docker.yaml уже отсутствует."
    fi
    ;;

  nginx_preset)
    ENABLE="${ENABLE:-1}"
    mkdir -p /etc/crowdsec/scenarios
    case "$PRESET" in
      sensitive)   FILE=/etc/crowdsec/scenarios/local-nginx-sensitive-paths.yaml ;;
      scanner)     FILE=/etc/crowdsec/scenarios/local-nginx-404-403-scanner.yaml ;;
      flood)       FILE=/etc/crowdsec/scenarios/local-nginx-http-flood.yaml ;;
      auth_bf)     FILE=/etc/crowdsec/scenarios/local-nginx-auth-bf.yaml ;;
      bad_methods) FILE=/etc/crowdsec/scenarios/local-nginx-bad-methods.yaml ;;
      *) die "Неизвестный пресет: $PRESET" ;;
    esac

    BAK=$(mktemp)
    HAD=0
    if [ -f "$FILE" ]; then cp -a "$FILE" "$BAK"; HAD=1; fi
    trap 'rm -f "$BAK"' EXIT

    if [ "$ENABLE" = "0" ]; then
      rm -f "$FILE"
      validate_and_reload_cs "$FILE" "$BAK" "$HAD"
      echo "Фильтр отключён: $(basename "$FILE")"
      exit 0
    fi

    case "$PRESET" in
      sensitive)
        cat > "$FILE" <<'YAML'
type: leaky
name: local/nginx-sensitive-paths
description: "Ban scanners probing sensitive paths (.env, .git, wp-login, phpmyadmin, actuator, etc.)"
filter: "evt.Meta.service == 'http' && evt.Meta.log_type in ['http_access-log', 'http_error-log'] && Lower(evt.Meta.http_path) matches '(/[.]env|/[.]git|/[.]aws|/[.]htaccess|wp-login[.]php|wp-admin|xmlrpc[.]php|phpmyadmin|adminer|/actuator|/cgi-bin/|vendor/phpunit|boaform|/config[.]php)'"
groupby: evt.Meta.source_ip
capacity: 1
leakspeed: "2m"
blackhole: 5m
reprocess: true
labels:
  service: http
  confidence: 3
  spoofable: 0
  classification:
    - attack.T1595.002
  label: "Nginx Sensitive Path Probe"
  behavior: "http:scan"
  remediation: true
YAML
        ;;
      scanner)
        cat > "$FILE" <<'YAML'
type: leaky
name: local/nginx-404-403-scanner
description: "Detect aggressive 400/403/404/444 scanning across distinct paths in Nginx Docker"
filter: "evt.Meta.service == 'http' && evt.Meta.log_type == 'http_access-log' && evt.Meta.http_status in ['400', '403', '404', '444'] && evt.Parsed.static_ressource != 'true'"
groupby: evt.Meta.source_ip
distinct: evt.Meta.http_path
capacity: 14
leakspeed: "4s"
blackhole: 5m
reprocess: true
labels:
  service: http
  confidence: 2
  spoofable: 0
  classification:
    - attack.T1595
  label: "Nginx 404/403 Scanner"
  behavior: "http:scan"
  remediation: true
YAML
        ;;
      flood)
        cat > "$FILE" <<'YAML'
type: leaky
name: local/nginx-http-flood
description: "Detect L7 HTTP request flood on dynamic Nginx routes (ignores static assets)"
filter: "evt.Meta.service == 'http' && evt.Meta.log_type == 'http_access-log' && evt.Parsed.static_ressource != 'true'"
groupby: evt.Meta.source_ip
capacity: 80
leakspeed: "120ms"
blackhole: 5m
reprocess: true
labels:
  service: http
  confidence: 2
  spoofable: 0
  classification:
    - attack.T1498
  label: "Nginx Dynamic HTTP Flood"
  behavior: "http:dos"
  remediation: true
YAML
        ;;
      auth_bf)
        cat > "$FILE" <<'YAML'
type: leaky
name: local/nginx-auth-bf
description: "Detect auth/API bruteforce (401/403/429 on login, auth, token, oauth, api endpoints)"
filter: "evt.Meta.service == 'http' && evt.Meta.log_type == 'http_access-log' && evt.Meta.http_status in ['401', '403', '429'] && Lower(evt.Meta.http_path) matches '(login|signin|auth|oauth|token|session|register|password|admin|api)'"
groupby: evt.Meta.source_ip
capacity: 7
leakspeed: "25s"
blackhole: 5m
reprocess: true
labels:
  service: http
  confidence: 3
  spoofable: 0
  classification:
    - attack.T1110
  label: "Nginx Auth/API Bruteforce"
  behavior: "http:bruteforce"
  remediation: true
YAML
        ;;
      bad_methods)
        cat > "$FILE" <<'YAML'
type: leaky
name: local/nginx-bad-methods
description: "Ban clients sending abusive/invalid HTTP methods (CONNECT, TRACE, PROPFIND, 405)"
filter: "evt.Meta.service == 'http' && evt.Meta.log_type == 'http_access-log' && (Upper(evt.Parsed.verb) in ['CONNECT', 'TRACE', 'TRACK', 'PROPFIND', 'MKCOL', 'COPY', 'MOVE', 'SEARCH', 'DEBUG'] || evt.Meta.http_status == '405')"
groupby: evt.Meta.source_ip
capacity: 2
leakspeed: "2m"
blackhole: 5m
reprocess: true
labels:
  service: http
  confidence: 2
  spoofable: 0
  classification:
    - attack.T1595
  label: "Nginx Bad HTTP Methods"
  behavior: "http:scan"
  remediation: true
YAML
        ;;
    esac

    chmod 0644 "$FILE"
    validate_and_reload_cs "$FILE" "$BAK" "$HAD"
    echo "Фильтр включён и проверен: $(basename "$FILE")"
    ;;

  read)
    FILE=$(resolve_filter_path "$KIND" "$NAME")
    [ -f "$FILE" ] || die "Файл не найден: $FILE"
    echo "@@CONTENT"
    cat "$FILE"
    echo ""
    echo "@@END"
    ;;

  save)
    [ -n "$CONTENT_B64" ] || die "Пустое содержимое фильтра"
    FILE=$(resolve_filter_path "$KIND" "$NAME")
    mkdir -p "$(dirname "$FILE")"
    BAK=$(mktemp)
    TMP=$(mktemp)
    HAD=0
    if [ -f "$FILE" ]; then cp -a "$FILE" "$BAK"; HAD=1; fi
    trap 'rm -f "$BAK" "$TMP"' EXIT

    printf '%s' "$CONTENT_B64" | base64 -d > "$TMP"
    [ -s "$TMP" ] || die "Пустой YAML после декодирования"
    cp "$TMP" "$FILE"
    if [ "$KIND" = "bouncer" ]; then
      chmod 0600 "$FILE"
      if command -v crowdsec-firewall-bouncer >/dev/null 2>&1; then
        if ! crowdsec-firewall-bouncer -t -c "$FILE" 2>&1; then
          [ "$HAD" = "1" ] && cp -a "$BAK" "$FILE"
          die "Ошибка проверки конфига баунсера — выполнен откат"
        fi
      fi
      systemctl restart crowdsec-firewall-bouncer
      echo "Конфиг баунсера сохранён, проверен и перезапущен."
    else
      chmod 0644 "$FILE"
      validate_and_reload_cs "$FILE" "$BAK" "$HAD"
      echo "Фильтр сохранён, проверен (crowdsec -t) и применён: $NAME"
    fi
    ;;

  delete)
    [ "$KIND" != "bouncer" ] || die "Удалять основной конфиг баунсера запрещено"
    FILE=$(resolve_filter_path "$KIND" "$NAME")
    [ -f "$FILE" ] || die "Файл не найден: $FILE"
    BAK=$(mktemp)
    cp -a "$FILE" "$BAK"
    trap 'rm -f "$BAK"' EXIT
    rm -f "$FILE"
    validate_and_reload_cs "$FILE" "$BAK" "1"
    echo "Фильтр удалён: $NAME"
    ;;

  *)
    die "Неизвестное действие crowdsec_filters: $ACTION"
    ;;
esac
