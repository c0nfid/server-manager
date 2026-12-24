# Доступен ли IPv6 на сервере. Выполняется без root, ничего не изменяет.
# Вывод: KEY=VALUE. STATUS=ok (есть выход в интернет) | local (только локальная сеть/VPN) | none.
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
export LC_ALL=C

KERNEL=no
if grep -q . /proc/net/if_inet6 2>/dev/null &&
   [ "$(cat /proc/sys/net/ipv6/conf/all/disable_ipv6 2>/dev/null)" != 1 ]; then
  KERNEL=yes
fi

ADDR='' ROUTE=no INTERNET=no
if [ "$KERNEL" = yes ] && command -v ip >/dev/null 2>&1; then
  # scope global включает и ULA (fd00::/8); link-local (fe80::) сюда не попадает.
  ADDR=$(ip -6 -o addr show scope global 2>/dev/null |
    awk '!/tentative|dadfailed/ {sub(/\/.*/, "", $4); print $4; exit}')
  [ -z "$(ip -6 route show default 2>/dev/null)" ] || ROUTE=yes
fi
if [ -n "$ADDR" ] && [ "$ROUTE" = yes ]; then
  # TCP-подключение к публичным DNS (Cloudflare, Google): надёжнее ping, ICMP часто закрыт.
  for host in 2606:4700:4700::1111 2001:4860:4860::8888; do
    if timeout 4 bash -c 'exec 3<>"/dev/tcp/$1/443"' _ "$host" 2>/dev/null; then
      INTERNET=yes
      break
    fi
  done
fi

STATUS=none
if [ -n "$ADDR" ]; then STATUS=local; fi
if [ "$INTERNET" = yes ]; then STATUS=ok; fi

LEGACY=0
for f in /etc/systemd/system/portbind6-*.service; do
  [ -f "$f" ] || continue
  if grep -q '^ExecStart=.*socat' "$f" 2>/dev/null; then
    LEGACY=$((LEGACY + 1))
  fi
done

echo "KERNEL=$KERNEL"
echo "ADDR=$ADDR"
echo "ROUTE=$ROUTE"
echo "INTERNET=$INTERNET"
echo "STATUS=$STATUS"
if [ -x /usr/local/sbin/portbind6 ]; then echo "MODULE=$(/usr/local/sbin/portbind6 version 2>/dev/null)"; else echo 'MODULE='; fi
if command -v realm >/dev/null 2>&1; then echo 'REALM=yes'; else echo 'REALM=no'; fi
if command -v socat >/dev/null 2>&1; then echo 'SOCAT=yes'; else echo 'SOCAT=no'; fi
echo "LEGACY=$LEGACY"
