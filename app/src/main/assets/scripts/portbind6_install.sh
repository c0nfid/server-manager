# Установка portbind6, однопроцессного прокси realm (с проверкой SHA-256) и UDP-тюнинга. Root. Ожидает PB6_B64.
set -e
umask 022
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C
export DEBIAN_FRONTEND=noninteractive

die() { echo "$*" >&2; exit 1; }

REALM_VER="2.9.6"
case "$(uname -s)" in
  Linux) ;;
  *) die "Поддерживается только Linux" ;;
esac

case "$(uname -m)" in
  x86_64|amd64)
    REALM_ARCH="x86_64-unknown-linux-musl"
    REALM_SHA256="b1cc335547bea8bb2a88178bef12ec7f2363e36200e7ea1d4e1e67627929bf65"
    ;;
  aarch64|arm64)
    REALM_ARCH="aarch64-unknown-linux-musl"
    REALM_SHA256="f4c0318dd86854da483dcb7645b4f39cae2cc3f91c688fef969d53220b949488"
    ;;
  armv7l)
    REALM_ARCH="armv7-unknown-linux-musleabihf"
    REALM_SHA256="ceedaf367c78f911eac227b2b88b3132f964d05a8b71f7a6a7e429dc78ec1862"
    ;;
  armv6l|armhf)
    REALM_ARCH="arm-unknown-linux-musleabihf"
    REALM_SHA256="2e83ca031a96aa171df45f9d929807cd8d2671384698ae2ab54a62d6c347c48c"
    ;;
  *)
    die "Неподдерживаемая архитектура для realm: $(uname -m)"
    ;;
esac

# Устанавливаем базовые зависимости (iproute2, tar, curl/wget).
NEED_PKG=""
command -v ss >/dev/null 2>&1 || NEED_PKG="$NEED_PKG iproute2"
command -v tar >/dev/null 2>&1 || NEED_PKG="$NEED_PKG tar"
if ! command -v curl >/dev/null 2>&1 && ! command -v wget >/dev/null 2>&1; then
  NEED_PKG="$NEED_PKG curl"
fi
if [ -n "$NEED_PKG" ]; then
  if command -v apt-get >/dev/null 2>&1; then
    apt-get update -q && apt-get install -y -q $NEED_PKG ca-certificates
  elif command -v dnf >/dev/null 2>&1; then
    dnf install -y $(printf '%s' "$NEED_PKG" | sed 's/iproute2/iproute/g') ca-certificates
  elif command -v yum >/dev/null 2>&1; then
    yum install -y $(printf '%s' "$NEED_PKG" | sed 's/iproute2/iproute/g') ca-certificates
  elif command -v pacman >/dev/null 2>&1; then
    pacman -Sy --noconfirm --needed $NEED_PKG ca-certificates
  elif command -v zypper >/dev/null 2>&1; then
    zypper --non-interactive install $NEED_PKG ca-certificates
  elif command -v apk >/dev/null 2>&1; then
    apk add --no-cache $NEED_PKG ca-certificates
  else
    die "Установите вручную:$NEED_PKG"
  fi
fi

# Установка статического бинарника realm с проверкой SHA-256 (пропускаем, если эта версия уже стоит).
CUR_REALM=""
if [ -x /usr/local/bin/realm ]; then
  CUR_REALM=$(/usr/local/bin/realm -v 2>/dev/null | head -n 1 || true)
fi
case "$CUR_REALM" in
  "Realm ${REALM_VER}"*)
    echo "realm уже актуален: $CUR_REALM"
    ;;
  *)
    PKG="realm-${REALM_ARCH}.tar.gz"
    URL="https://github.com/zhboner/realm/releases/download/v${REALM_VER}/${PKG}"
    WORK=$(mktemp -d)
    trap 'rm -rf "$WORK"' EXIT
    echo "Загрузка ${PKG} (v${REALM_VER})..."
    if command -v curl >/dev/null 2>&1; then
      curl -fsSL -o "${WORK}/${PKG}" "$URL"
    else
      wget -qO "${WORK}/${PKG}" "$URL"
    fi
    if command -v sha256sum >/dev/null 2>&1; then
      ACTUAL=$(sha256sum "${WORK}/${PKG}" | awk '{print $1}')
      [ "$ACTUAL" = "$REALM_SHA256" ] || die "Несовпадение SHA-256 realm: ожидалось ${REALM_SHA256}, получено ${ACTUAL}"
      echo "SHA-256 проверен: ${ACTUAL}"
    fi
    tar -xzf "${WORK}/${PKG}" -C "$WORK"
    BIN=$(find "$WORK" -type f -name realm | head -n 1)
    [ -n "$BIN" ] || die "Бинарный файл realm не найден в архиве"
    mkdir -p /usr/local/bin
    TMP_R=$(mktemp /usr/local/bin/.realm.XXXXXX)
    cp "$BIN" "$TMP_R"
    chmod 0755 "$TMP_R"
    mv -f "$TMP_R" /usr/local/bin/realm
    rm -rf "$WORK"
    trap - EXIT
    echo "Установлен: $(/usr/local/bin/realm -v 2>/dev/null | head -n 1)"
    ;;
esac

# Атомарная установка /usr/local/sbin/portbind6.
mkdir -p /usr/local/sbin
TMP=$(mktemp /usr/local/sbin/.portbind6.XXXXXX)
trap 'rm -f "$TMP"' EXIT
printf '%s' "$PB6_B64" | base64 -d > "$TMP"
chmod 0755 "$TMP"
mv -f "$TMP" /usr/local/sbin/portbind6
trap - EXIT

# Безопасный тюнинг UDP-буферов и fq_codel (если не настроен вручную).
if [ -d /etc/sysctl.d ] && [ ! -f /etc/sysctl.d/99-udp-tuning.conf ]; then
  cat > /etc/sysctl.d/99-portbind6-udp.conf <<'SYSCTL'
# Буферы UDP и очередь fq_codel для portbind6 / VPN
net.core.rmem_max = 16777216
net.core.wmem_max = 16777216
net.core.rmem_default = 1048576
net.core.wmem_default = 1048576
net.ipv4.udp_rmem_min = 16384
net.ipv4.udp_wmem_min = 16384
net.core.netdev_max_backlog = 16384
net.core.default_qdisc = fq_codel
SYSCTL
  sysctl -p /etc/sysctl.d/99-portbind6-udp.conf >/dev/null 2>&1 || true
fi

# Автоматическая миграция старых юнитов socat на однопроцессный realm.
if [ -d /run/systemd/system ]; then
  /usr/local/sbin/portbind6 migrate || true
fi

echo "Установлено: /usr/local/sbin/portbind6 $(/usr/local/sbin/portbind6 version)"
