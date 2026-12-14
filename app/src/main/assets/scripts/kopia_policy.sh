# Управление политиками Kopia: list, set, remove.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v kopia >/dev/null 2>&1 || die "Kopia не установлен"

case "$ACTION" in
  list)
    kopia policy list --json
    ;;
  remove)
    [ -n "$TARGET" ] || die "Укажите цель политики"
    if [ "$TARGET" = "(global)" ] || [ "$TARGET" = "--global" ]; then
      die "Глобальную политику нельзя удалить"
    fi
    kopia policy remove "$TARGET"
    ;;
  set)
    [ -n "$TARGET" ] || die "Укажите цель политики"
    if [ "$TARGET" = "(global)" ] || [ "$TARGET" = "--global" ]; then
      set -- policy set --global
    else
      set -- policy set "$TARGET"
    fi
    [ -n "$KEEP_LATEST" ] && set -- "$@" "--keep-latest=$KEEP_LATEST"
    [ -n "$KEEP_HOURLY" ] && set -- "$@" "--keep-hourly=$KEEP_HOURLY"
    [ -n "$KEEP_DAILY" ] && set -- "$@" "--keep-daily=$KEEP_DAILY"
    [ -n "$KEEP_WEEKLY" ] && set -- "$@" "--keep-weekly=$KEEP_WEEKLY"
    [ -n "$KEEP_MONTHLY" ] && set -- "$@" "--keep-monthly=$KEEP_MONTHLY"
    [ -n "$KEEP_ANNUAL" ] && set -- "$@" "--keep-annual=$KEEP_ANNUAL"
    [ -n "$COMPRESSION" ] && set -- "$@" "--compression=$COMPRESSION"
    [ "$CLEAR_IGNORE" = "1" ] && set -- "$@" --clear-ignore
    if [ -n "$IGNORE_RULES" ]; then
      while IFS= read -r rule; do
        [ -n "$rule" ] && set -- "$@" "--add-ignore=$rule"
      done <<EOF
$IGNORE_RULES
EOF
    fi
    [ -n "$SNAP_INTERVAL" ] && set -- "$@" "--snapshot-interval=$SNAP_INTERVAL"
    [ -n "$SNAP_TIME" ] && set -- "$@" "--snapshot-time=$SNAP_TIME"
    kopia "$@"
    ;;
  *)
    die "Неизвестное действие: $ACTION"
    ;;
esac
