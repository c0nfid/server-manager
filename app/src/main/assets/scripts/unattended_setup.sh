# Настройка автоматических обновлений безопасности (unattended-upgrades на Debian/Ubuntu или dnf-automatic на RHEL/Fedora). Root.
# ACTION=configure|disable|dry_run|run_now
# Параметры для configure:
#   INCLUDE_UPDATES (1|0)  — включать -updates помимо -security
#   INCLUDE_CROWDSEC (1|0) — автообновление репозитория CrowdSec (если подключён)
#   CLEAN_UNUSED (1|0)     — удалять старые ядра и неиспользуемые зависимости
#   AUTO_REBOOT (0|1)      — автоматическая перезагрузка при /var/run/reboot-required
#   REBOOT_TIME (HH:MM)    — время перезагрузки (по умолчанию 04:00)
set -e
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C
export DEBIAN_FRONTEND=noninteractive
export APT_LISTCHANGES_FRONTEND=none

die() { echo "$*" >&2; exit 1; }

ACTION="${ACTION:-configure}"
INCLUDE_UPDATES="${INCLUDE_UPDATES:-1}"
INCLUDE_CROWDSEC="${INCLUDE_CROWDSEC:-1}"
CLEAN_UNUSED="${CLEAN_UNUSED:-1}"
AUTO_REBOOT="${AUTO_REBOOT:-0}"
REBOOT_TIME="${REBOOT_TIME:-04:00}"

case "$REBOOT_TIME" in
  [0-2][0-9]:[0-5][0-9]) ;;
  *) die "Неверный формат времени перезагрузки (ожидается ЧЧ:ММ): $REBOOT_TIME" ;;
esac

ID=""
if [ -r /etc/os-release ]; then
  . /etc/os-release
fi

if command -v apt-get >/dev/null 2>&1; then
  case "$ACTION" in
    configure)
      apt-get update -q
      apt-get install -y -q unattended-upgrades

      cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Download-Upgradeable-Packages "1";
APT::Periodic::Unattended-Upgrade "1";
APT::Periodic::AutocleanInterval "7";
EOF

      CLEAN_BOOL=$([ "$CLEAN_UNUSED" = "1" ] && echo true || echo false)
      REBOOT_BOOL=$([ "$AUTO_REBOOT" = "1" ] && echo true || echo false)

      {
        echo '// Управляется Server Manager (переопределяет 50unattended-upgrades без конфликтов dpkg)'
        if [ "$ID" = "ubuntu" ]; then
          echo 'Unattended-Upgrade::Allowed-Origins {'
          echo '        "${distro_id}:${distro_codename}-security";'
          [ "$INCLUDE_UPDATES" = "1" ] && echo '        "${distro_id}:${distro_codename}-updates";'
          if [ "$INCLUDE_CROWDSEC" = "1" ] && [ -f /etc/apt/sources.list.d/crowdsec_crowdsec.list ]; then
            echo '        "packagecloud.io/crowdsec/crowdsec:any";'
          fi
          echo '};'
        else
          echo 'Unattended-Upgrade::Origins-Pattern {'
          echo '        "origin=Debian,codename=${distro_codename},label=Debian-Security";'
          echo '        "origin=Debian,codename=${distro_codename}-security,label=Debian-Security";'
          [ "$INCLUDE_UPDATES" = "1" ] && echo '        "origin=Debian,codename=${distro_codename}-updates,label=Debian";'
          if [ "$INCLUDE_CROWDSEC" = "1" ] && [ -f /etc/apt/sources.list.d/crowdsec_crowdsec.list ]; then
            echo '        "origin=packagecloud.io/crowdsec/crowdsec,label=crowdsec";'
          fi
          echo '};'
        fi
        echo 'Unattended-Upgrade::AutoFixInterruptedDpkg "true";'
        echo 'Unattended-Upgrade::MinimalSteps "true";'
        echo "Unattended-Upgrade::Remove-Unused-Kernel-Packages \"$CLEAN_BOOL\";"
        echo "Unattended-Upgrade::Remove-New-Unused-Dependencies \"$CLEAN_BOOL\";"
        echo "Unattended-Upgrade::Remove-Unused-Dependencies \"$CLEAN_BOOL\";"
        echo 'Unattended-Upgrade::SyslogEnable "true";'
        echo 'Unattended-Upgrade::SyslogFacility "daemon";'
        echo "Unattended-Upgrade::Automatic-Reboot \"$REBOOT_BOOL\";"
        if [ "$AUTO_REBOOT" = "1" ]; then
          echo 'Unattended-Upgrade::Automatic-Reboot-WithUsers "false";'
          echo "Unattended-Upgrade::Automatic-Reboot-Time \"$REBOOT_TIME\";"
        fi
      } > /etc/apt/apt.conf.d/52unattended-upgrades-local

      if command -v systemctl >/dev/null 2>&1; then
        systemctl enable --now apt-daily.timer apt-daily-upgrade.timer 2>/dev/null || true
        systemctl enable --now unattended-upgrades.service 2>/dev/null || true
      fi
      echo "Unattended Upgrades настроен и включён:"
      apt-config dump | grep -E '^(APT::Periodic|Unattended-Upgrade)::' || true
      ;;
    disable)
      cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "0";
APT::Periodic::Download-Upgradeable-Packages "0";
APT::Periodic::Unattended-Upgrade "0";
APT::Periodic::AutocleanInterval "0";
EOF
      if command -v systemctl >/dev/null 2>&1; then
        systemctl disable --now apt-daily-upgrade.timer 2>/dev/null || true
      fi
      echo "Автоустановка обновлений отключена."
      ;;
    dry_run)
      command -v unattended-upgrade >/dev/null 2>&1 || die "unattended-upgrades не установлен"
      echo "=== Конфигурация APT ==="
      apt-config dump | grep -E '^(APT::Periodic|Unattended-Upgrade)::' || true
      echo "=== Тестовый запуск (unattended-upgrade --dry-run) ==="
      unattended-upgrade --dry-run -v 2>&1 | tail -n 40
      ;;
    run_now)
      command -v unattended-upgrade >/dev/null 2>&1 || die "unattended-upgrades не установлен"
      apt-get update -q
      unattended-upgrade -v 2>&1 | tail -n 50
      if [ -f /var/run/reboot-required ]; then
        echo "Внимание: требуется перезагрузка сервера (/var/run/reboot-required)."
      fi
      ;;
    *)
      die "Неизвестное действие: $ACTION"
      ;;
  esac
elif command -v dnf >/dev/null 2>&1; then
  case "$ACTION" in
    configure)
      dnf install -y dnf-automatic
      CONF=/etc/dnf/automatic.conf
      [ -f "$CONF" ] || die "Не найден $CONF"
      sed -i 's/^[[:space:]]*upgrade_type[[:space:]]*=.*/upgrade_type = security/' "$CONF"
      sed -i 's/^[[:space:]]*download_updates[[:space:]]*=.*/download_updates = yes/' "$CONF"
      sed -i 's/^[[:space:]]*apply_updates[[:space:]]*=.*/apply_updates = yes/' "$CONF"
      if [ "$AUTO_REBOOT" = "1" ]; then
        if grep -q '^[[:space:]]*reboot[[:space:]]*=' "$CONF"; then
          sed -i 's/^[[:space:]]*reboot[[:space:]]*=.*/reboot = when-needed/' "$CONF"
        else
          echo 'reboot = when-needed' >> "$CONF"
        fi
      fi
      if systemctl list-unit-files 2>/dev/null | grep -q '^dnf-automatic-install\.timer'; then
        systemctl enable --now dnf-automatic-install.timer
      else
        systemctl enable --now dnf-automatic.timer
      fi
      echo "dnf-automatic (security) настроен и включён."
      ;;
    disable)
      systemctl disable --now dnf-automatic-install.timer dnf-automatic.timer 2>/dev/null || true
      echo "dnf-automatic отключён."
      ;;
    dry_run)
      dnf check-update --security || true
      ;;
    run_now)
      dnf upgrade --security -y
      ;;
    *)
      die "Неизвестное действие: $ACTION"
      ;;
  esac
else
  die "Поддерживаются Debian/Ubuntu (apt) и RHEL/Alma/Rocky/Fedora (dnf)."
fi
