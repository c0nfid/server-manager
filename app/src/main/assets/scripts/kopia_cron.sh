# Расписание автобэкапов Kopia через /etc/cron.d и просмотр лога. Root.
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

die() { echo "$*" >&2; exit 1; }

F=/etc/cron.d/srvmgr-kopia-backup
L=/etc/logrotate.d/srvmgr-kopia-backup
LOG=/var/log/srvmgr-kopia-backup.log

case "$ACTION" in
  log)
    if [ -f "$LOG" ]; then
      tail -n 200 "$LOG"
    else
      echo "Журнал ещё пуст ($LOG не создан)"
    fi
    exit 0
    ;;
  set) ;;
  *) die "Неизвестное действие: $ACTION" ;;
esac

if [ "$SCHEDULE" = "off" ]; then
  rm -f "$F" "$L"
  echo "Расписание автобэкапов Kopia удалено"
  exit 0
fi

[ -d /etc/cron.d ] || die "Каталог /etc/cron.d отсутствует: установите cron (cron/cronie)"
case "$RUN_USER" in ''|*[!A-Za-z0-9._-]*) die "Недопустимое имя пользователя: $RUN_USER" ;; esac

case "$HOUR" in ''|*[!0-9]*) HOUR=3 ;; esac
if [ "$HOUR" -lt 0 ] || [ "$HOUR" -gt 23 ]; then HOUR=3; fi

case "$SCHEDULE" in
  hourly) SPEC="0 * * * *" ;;
  6h) SPEC="0 */6 * * *" ;;
  daily) SPEC="0 $HOUR * * *" ;;
  weekly) SPEC="0 $HOUR * * 0" ;;
  *) die "Неизвестное расписание: $SCHEDULE" ;;
esac

KOPIA_BIN=$(command -v kopia 2>/dev/null || echo /usr/local/bin/kopia)
if [ -n "$TARGET" ]; then
  ESCAPED_TARGET=$(printf "'%s'" "$(printf '%s' "$TARGET" | sed "s/'/'\\\\''/g")")
  CMD="$KOPIA_BIN snapshot create $ESCAPED_TARGET"
else
  CMD="$KOPIA_BIN snapshot create --all"
fi

umask 022
touch "$LOG"
chown "$RUN_USER" "$LOG" 2>/dev/null || true
chmod 0644 "$LOG"

cat > "$F" <<CRON
# Managed by Server Manager (Android): kopia backup
# meta: schedule=$SCHEDULE hour=$HOUR user=$RUN_USER target=$TARGET
SHELL=/bin/sh
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
$SPEC $RUN_USER $CMD >> $LOG 2>&1
CRON
chmod 0644 "$F"

if [ -d /etc/logrotate.d ]; then
  cat > "$L" <<'ROTATE'
/var/log/srvmgr-kopia-backup.log {
    weekly
    rotate 4
    compress
    missingok
    notifempty
    copytruncate
}
ROTATE
  chmod 0644 "$L"
fi

echo "Расписание установлено: $SPEC (пользователь: $RUN_USER)"
