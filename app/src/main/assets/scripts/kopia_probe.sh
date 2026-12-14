# Проверка Kopia: версия, статус репозитория, systemd-службы и cron-расписание.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

echo '@@USER'
id -un

echo '@@INSTALLED'
if command -v kopia >/dev/null 2>&1; then
  echo yes
  echo '@@VERSION'
  kopia --version 2>&1 | head -n 1
  echo '@@REPO_STATUS'
  if out=$(kopia repository status --json 2>&1); then
    echo 'OK'
    printf '%s\n' "$out"
  else
    echo 'NONE'
    printf '%s\n' "$out"
  fi
else
  echo no
fi

echo '@@SERVICES'
if command -v systemctl >/dev/null 2>&1; then
  {
    systemctl list-unit-files 'kopia*.service' --no-legend --no-pager 2>/dev/null | awk '{print $1}'
    systemctl list-units --all 'kopia*.service' --no-legend --no-pager 2>/dev/null | awk '{print $1}'
  } | grep '\.service$' | sort -u | while IFS= read -r u; do
    act=$(systemctl is-active "$u" 2>/dev/null || true)
    ena=$(systemctl is-enabled "$u" 2>/dev/null || true)
    printf '%s\t%s\t%s\n' "$u" "$act" "$ena"
  done
fi

echo '@@CRON'
if [ -f /etc/cron.d/srvmgr-kopia-backup ]; then
  cat /etc/cron.d/srvmgr-kopia-backup
fi

echo '@@END'
