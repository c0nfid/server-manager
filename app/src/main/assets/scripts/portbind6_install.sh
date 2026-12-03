# Установка portbind6 и зависимостей (socat, iproute2). Root. Ожидает PB6_B64.
set -e
umask 022
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export DEBIAN_FRONTEND=noninteractive
if ! command -v socat >/dev/null 2>&1 || ! command -v ss >/dev/null 2>&1; then
  if command -v apt-get >/dev/null 2>&1; then
    apt-get update -q && apt-get install -y -q socat iproute2
  elif command -v dnf >/dev/null 2>&1; then
    dnf install -y socat iproute
  elif command -v yum >/dev/null 2>&1; then
    yum install -y socat iproute
  elif command -v pacman >/dev/null 2>&1; then
    pacman -Sy --noconfirm --needed socat iproute2
  elif command -v zypper >/dev/null 2>&1; then
    zypper --non-interactive install socat iproute2
  else
    echo "Установите socat и iproute2 вручную" >&2
    exit 1
  fi
fi
mkdir -p /usr/local/sbin
TMP=$(mktemp /usr/local/sbin/.portbind6.XXXXXX)
trap 'rm -f "$TMP"' EXIT
printf '%s' "$PB6_B64" | base64 -d > "$TMP"
chmod 0755 "$TMP"
mv -f "$TMP" /usr/local/sbin/portbind6
trap - EXIT
echo "Установлено: /usr/local/sbin/portbind6 $(/usr/local/sbin/portbind6 version)"
