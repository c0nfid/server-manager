# Подключение, создание или отключение репозитория Kopia.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v kopia >/dev/null 2>&1 || die "Kopia не установлен"

case "$ACTION" in
  disconnect)
    kopia repository disconnect
    exit 0
    ;;
  connect|create) ;;
  *) die "Неизвестное действие: $ACTION" ;;
esac

[ -n "$REPO_PASSWORD" ] || die "Укажите пароль репозитория"
export KOPIA_PASSWORD="$REPO_PASSWORD"

case "$STORAGE" in
  filesystem|s3|sftp|b2|webdav) ;;
  server)
    [ "$ACTION" = "connect" ] || die "Для Kopia Server доступно только подключение"
    ;;
  *) die "Неизвестный тип хранилища: $STORAGE" ;;
esac

set -- repository "$ACTION" "$STORAGE"

case "$STORAGE" in
  filesystem)
    [ -n "$PATH_ARG" ] || die "Укажите путь к каталогу"
    if [ "$ACTION" = "create" ]; then
      mkdir -p "$PATH_ARG"
    fi
    set -- "$@" --path "$PATH_ARG"
    ;;
  s3)
    [ -n "$BUCKET" ] || die "Укажите bucket"
    [ -n "$ACCESS_KEY" ] || die "Укажите access key"
    [ -n "$SECRET_KEY" ] || die "Укажите secret key"
    set -- "$@" --bucket "$BUCKET" --access-key "$ACCESS_KEY" --secret-access-key "$SECRET_KEY"
    [ -n "$ENDPOINT" ] && set -- "$@" --endpoint "$ENDPOINT"
    [ -n "$REGION" ] && set -- "$@" --region "$REGION"
    [ -n "$PREFIX" ] && set -- "$@" --prefix "$PREFIX"
    [ "$DISABLE_TLS" = "1" ] && set -- "$@" --disable-tls
    ;;
  sftp)
    [ -n "$HOST" ] || die "Укажите хост SFTP"
    [ -n "$PATH_ARG" ] || die "Укажите путь на SFTP"
    set -- "$@" --host "$HOST" --path "$PATH_ARG"
    [ -n "$PORT" ] && set -- "$@" --port "$PORT"
    [ -n "$USERNAME" ] && set -- "$@" --username "$USERNAME"
    [ -n "$PASSWORD" ] && set -- "$@" --password "$PASSWORD"
    [ -n "$KEYFILE" ] && set -- "$@" --keyfile "$KEYFILE"
    ;;
  b2)
    [ -n "$BUCKET" ] || die "Укажите bucket"
    [ -n "$ACCESS_KEY" ] || die "Укажите key ID"
    [ -n "$SECRET_KEY" ] || die "Укажите application key"
    set -- "$@" --bucket "$BUCKET" --key-id "$ACCESS_KEY" --key "$SECRET_KEY"
    [ -n "$PREFIX" ] && set -- "$@" --prefix "$PREFIX"
    ;;
  webdav)
    [ -n "$URL" ] || die "Укажите URL WebDAV"
    set -- "$@" --url "$URL"
    [ -n "$USERNAME" ] && set -- "$@" --username "$USERNAME"
    [ -n "$PASSWORD" ] && set -- "$@" --password "$PASSWORD"
    ;;
  server)
    [ -n "$URL" ] || die "Укажите URL Kopia Server"
    set -- "$@" --url "$URL"
    [ -n "$CERT_FP" ] && set -- "$@" --server-cert-fingerprint "$CERT_FP"
    ;;
esac

[ -n "$DESCRIPTION" ] && set -- "$@" --description "$DESCRIPTION"
[ -n "$OVERRIDE_USER" ] && set -- "$@" --override-username "$OVERRIDE_USER"
[ -n "$OVERRIDE_HOST" ] && set -- "$@" --override-hostname "$OVERRIDE_HOST"

kopia "$@"
