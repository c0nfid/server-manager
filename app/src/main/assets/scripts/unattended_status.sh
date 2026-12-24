# Состояние автоматических обновлений безопасности (unattended-upgrades / dnf-automatic). Root.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

echo '@@DISTRO'
if [ -r /etc/os-release ]; then
  . /etc/os-release
  echo "id=${ID:-unknown}"
  echo "codename=${VERSION_CODENAME:-}"
  echo "pretty=${PRETTY_NAME:-Linux}"
fi

BACKEND="unsupported"
if command -v apt-get >/dev/null 2>&1; then
  BACKEND="apt"
elif command -v dnf >/dev/null 2>&1; then
  BACKEND="dnf"
fi
echo '@@BACKEND'
echo "$BACKEND"

echo '@@STATUS'
if [ "$BACKEND" = "apt" ]; then
  INST=$(dpkg-query -W -f='${Status}' unattended-upgrades 2>/dev/null | grep -q 'install ok installed' && echo yes || echo no)
  echo "installed=$INST"
  EN="no"
  if [ "$INST" = "yes" ] && apt-config dump 2>/dev/null | grep -q 'APT::Periodic::Unattended-Upgrade "1"'; then
    if ! command -v systemctl >/dev/null 2>&1 || systemctl is-enabled --quiet apt-daily-upgrade.timer 2>/dev/null; then
      EN="yes"
    fi
  fi
  echo "enabled=$EN"
  REBOOT=$(apt-config dump 2>/dev/null | grep -q 'Unattended-Upgrade::Automatic-Reboot "true"' && echo yes || echo no)
  RTIME=$(apt-config dump 2>/dev/null | awk -F'"' '/Unattended-Upgrade::Automatic-Reboot-Time/{print $2; exit}')
  CS_ORIG=$(apt-config dump 2>/dev/null | grep -qi 'crowdsec' && echo yes || echo no)
  CLEAN=$(apt-config dump 2>/dev/null | grep -q 'Unattended-Upgrade::Remove-Unused-Kernel-Packages "true"' && echo yes || echo no)
  echo "auto_reboot=$REBOOT"
  echo "reboot_time=${RTIME:-04:00}"
  echo "crowdsec_origin=$CS_ORIG"
  echo "clean_unused=$CLEAN"
  if [ -f /var/run/reboot-required ]; then echo "reboot_required=yes"; else echo "reboot_required=no"; fi
  NEXT=""
  if command -v systemctl >/dev/null 2>&1; then
    NEXT=$(systemctl list-timers --all apt-daily-upgrade.timer --no-pager --no-legend 2>/dev/null | awk '{print $1, $2, $3}' | head -n 1 || true)
  fi
  echo "next_run=$NEXT"
elif [ "$BACKEND" = "dnf" ]; then
  INST=$(rpm -q dnf-automatic >/dev/null 2>&1 && echo yes || echo no)
  echo "installed=$INST"
  EN=$(systemctl is-enabled --quiet dnf-automatic-install.timer 2>/dev/null || systemctl is-enabled --quiet dnf-automatic.timer 2>/dev/null && echo yes || echo no)
  echo "enabled=$EN"
  REBOOT=$(grep -qiE '^[[:space:]]*reboot[[:space:]]*=[[:space:]]*when-' /etc/dnf/automatic.conf 2>/dev/null && echo yes || echo no)
  echo "auto_reboot=$REBOOT"
  echo "reboot_time=04:00"
  echo "crowdsec_origin=no"
  echo "clean_unused=no"
  echo "reboot_required=no"
  NEXT=$(systemctl list-timers --all 'dnf-automatic*.timer' --no-pager --no-legend 2>/dev/null | awk '{print $1, $2, $3}' | head -n 1 || true)
  echo "next_run=$NEXT"
else
  echo "installed=no"
  echo "enabled=no"
fi

echo '@@LASTLOG'
if [ "$BACKEND" = "apt" ] && [ -f /var/log/unattended-upgrades/unattended-upgrades.log ]; then
  tail -n 12 /var/log/unattended-upgrades/unattended-upgrades.log 2>/dev/null || true
elif [ "$BACKEND" = "dnf" ] && command -v journalctl >/dev/null 2>&1; then
  journalctl -u dnf-automatic-install.service -u dnf-automatic.service -n 12 --no-pager 2>/dev/null || true
fi

echo '@@END'
