# Обслуживание репозитория Kopia: info, run.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v kopia >/dev/null 2>&1 || die "Kopia не установлен"

case "$ACTION" in
  info)
    echo '@@JSON'
    kopia maintenance info --json 2>/dev/null || true
    echo ''
    echo '@@TEXT'
    kopia maintenance info 2>&1 || true
    echo '@@END'
    ;;
  run)
    if [ "$FULL" = "1" ]; then
      kopia maintenance run --full
    else
      kopia maintenance run
    fi
    ;;
  *)
    die "Неизвестное действие: $ACTION"
    ;;
esac
