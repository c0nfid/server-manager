# Операции со снапшотами Kopia: list, create, delete, restore, verify, show.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }
command -v kopia >/dev/null 2>&1 || die "Kopia не установлен"

case "$ACTION" in
  list)
    kopia snapshot list --all --json
    ;;
  create)
    if [ "$ALL_SOURCES" = "1" ]; then
      set -- snapshot create --all
    else
      [ -n "$TARGET" ] || die "Укажите путь для снапшота"
      set -- snapshot create "$TARGET"
    fi
    [ -n "$DESCRIPTION" ] && set -- "$@" --description "$DESCRIPTION"
    kopia "$@"
    ;;
  delete)
    [ -n "$SNAP_ID" ] || die "Укажите ID снапшота"
    kopia snapshot delete "$SNAP_ID" --delete
    ;;
  restore)
    [ -n "$OBJ_ID" ] || die "Укажите ID объекта"
    [ -n "$DEST" ] || die "Укажите путь восстановления"
    set -- restore "$OBJ_ID" "$DEST"
    if [ "$OVERWRITE" = "1" ]; then
      set -- "$@" --overwrite-files --overwrite-directories
    else
      set -- "$@" --skip-existing
    fi
    kopia "$@"
    ;;
  verify)
    set -- snapshot verify
    if [ -n "$VERIFY_PERCENT" ]; then
      case "$VERIFY_PERCENT" in ''|*[!0-9]*) die "Неверный процент проверки" ;; esac
      set -- "$@" "--verify-files-percent=$VERIFY_PERCENT"
    fi
    if [ -n "$TARGET" ]; then
      set -- "$@" "$TARGET"
    else
      set -- "$@" --all-sources
    fi
    kopia "$@"
    ;;
  show)
    [ -n "$OBJ_ID" ] || die "Укажите ID объекта"
    kopia show "$OBJ_ID"
    ;;
  *)
    die "Неизвестное действие: $ACTION"
    ;;
esac
