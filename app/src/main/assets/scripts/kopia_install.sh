# Установка официального бинарного релиза Kopia с GitHub с проверкой SHA-256. Root.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }

case "$(uname -s)" in
  Linux) ;;
  *) die "Поддерживается только Linux" ;;
esac

case "$(uname -m)" in
  x86_64|amd64) ARCH=x64 ;;
  aarch64|arm64) ARCH=arm64 ;;
  armv7l|armv6l|armhf) ARCH=arm ;;
  *) die "Неподдерживаемая архитектура: $(uname -m)" ;;
esac

command -v tar >/dev/null 2>&1 || die "Требуется tar"

fetch() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL "$1"
  elif command -v wget >/dev/null 2>&1; then
    wget -qO- "$1"
  else
    die "Требуется curl или wget"
  fi
}

download() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL -o "$2" "$1"
  else
    wget -qO "$2" "$1"
  fi
}

VER=$(fetch "https://api.github.com/repos/kopia/kopia/releases/latest" | sed -n 's/.*"tag_name"[[:space:]]*:[[:space:]]*"v\([^"]*\)".*/\1/p' | head -n 1)
if [ -z "$VER" ] && command -v curl >/dev/null 2>&1; then
  FINAL_URL=$(curl -fsSLI -o /dev/null -w '%{url_effective}' "https://github.com/kopia/kopia/releases/latest" || true)
  VER=$(printf '%s' "$FINAL_URL" | sed -n 's|.*/tag/v\([^/]*\)$|\1|p')
fi
[ -n "$VER" ] || die "Не удалось определить последнюю версию Kopia"

PKG="kopia-${VER}-linux-${ARCH}.tar.gz"
BASE="https://github.com/kopia/kopia/releases/download/v${VER}"

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

echo "Загрузка ${PKG}..."
download "${BASE}/${PKG}" "${TMP}/${PKG}"
download "${BASE}/checksums.txt" "${TMP}/checksums.txt"

if command -v sha256sum >/dev/null 2>&1; then
  EXPECTED=$(awk -v f="$PKG" '$2 == f {print $1}' "${TMP}/checksums.txt" | head -n 1)
  [ -n "$EXPECTED" ] || die "Контрольная сумма для ${PKG} не найдена в checksums.txt"
  ACTUAL=$(sha256sum "${TMP}/${PKG}" | awk '{print $1}')
  [ "$EXPECTED" = "$ACTUAL" ] || die "Несовпадение SHA-256: ожидалось ${EXPECTED}, получено ${ACTUAL}"
  echo "SHA-256 проверен: ${ACTUAL}"
fi

tar -xzf "${TMP}/${PKG}" -C "$TMP"
BIN=$(find "$TMP" -type f -name kopia | head -n 1)
[ -n "$BIN" ] || die "Бинарный файл kopia не найден в архиве"

mkdir -p /usr/local/bin
install -m 0755 "$BIN" /usr/local/bin/kopia 2>/dev/null || {
  cp "$BIN" /usr/local/bin/kopia
  chmod 0755 /usr/local/bin/kopia
}

echo "Установлено: $(/usr/local/bin/kopia --version)"
