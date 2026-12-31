#!/bin/bash
# La salida fija a México. El robot sale por ahí o no sale; el servidor, SSH y las actualizaciones siguen por su red normal.
# En la puerta (servidor en México):  tunel.sh puerta "<llave pública del robot>"
# En el servidor del robot:           tunel.sh robot                                 → pone el bloqueo y muestra su llave pública
#                                     tunel.sh robot "<llave pública de la puerta>" <IP de la puerta>
set -euo pipefail
RED=172.30.21.0/24; TABLA=2121; W=/etc/wireguard; export DEBIAN_FRONTEND=noninteractive
[[ $EUID == 0 ]] || { echo "Se corre como root"; exit 1; }
es_llave() { [[ "${1:-}" =~ ^[A-Za-z0-9+/]{43}=$ ]] || { echo "Falta la llave pública"; exit 1; }; }
command -v wg >/dev/null || { apt-get update -q; apt-get -y -q install wireguard-tools iptables; }
umask 077; mkdir -p $W; [ -s $W/llave ] || wg genkey > $W/llave
case "${1:-}" in
puerta)
  es_llave "${2:-}"; S=$(ip route show default | awk '{print $5; exit}')
  echo net.ipv4.ip_forward=1 > /etc/sysctl.d/60-puerta.conf; sysctl -q -p /etc/sysctl.d/60-puerta.conf
  cat > $W/wg0.conf <<C
[Interface]
Address = 10.21.0.1/24
ListenPort = 51820
PrivateKey = $(cat $W/llave)
PostUp = iptables -I FORWARD -i wg0 -o $S -j ACCEPT; iptables -I FORWARD -i $S -o wg0 -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT; iptables -t nat -A POSTROUTING -s 10.21.0.0/24 -o $S -j MASQUERADE
PostDown = iptables -D FORWARD -i wg0 -o $S -j ACCEPT; iptables -D FORWARD -i $S -o wg0 -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT; iptables -t nat -D POSTROUTING -s 10.21.0.0/24 -o $S -j MASQUERADE
[Peer]
PublicKey = $2
AllowedIPs = 10.21.0.2/32
C
  if command -v ufw >/dev/null; then ufw allow 51820/udp; fi;;
robot)
  # El bloqueo va aparte y antes que Docker: si el túnel falta o se cae, esa red no tiene por dónde salir.
  cat > /etc/systemd/system/salida-robot.service <<C
[Unit]
Description=El robot sale por el tunel o no sale
Before=docker.service wg-quick@wg0.service
After=network-pre.target
[Service]
Type=oneshot
RemainAfterExit=yes
ExecStart=/bin/sh -c 'ip rule del from $RED lookup $TABLA 2>/dev/null; ip rule add from $RED lookup $TABLA priority 100; ip rule del to $RED lookup main 2>/dev/null; ip rule add to $RED lookup main priority 90; ip route replace unreachable default table $TABLA metric 4000'
[Install]
WantedBy=multi-user.target
C
  systemctl daemon-reload; systemctl enable --now salida-robot
  if [ -n "${2:-}" ]; then
    es_llave "$2"; [[ "${3:-}" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Falta la IP de la puerta"; exit 1; }
    cat > $W/wg0.conf <<C
[Interface]
Address = 10.21.0.2/24
PrivateKey = $(cat $W/llave)
Table = off
PostUp = ip route replace default dev wg0 table $TABLA metric 10; iptables -t mangle -A FORWARD -o wg0 -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
PostDown = iptables -t mangle -D FORWARD -o wg0 -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
[Peer]
PublicKey = $2
Endpoint = $3:51820
AllowedIPs = 0.0.0.0/0
PersistentKeepalive = 25
C
  fi;;
*) sed -n 2,6p "$0"; exit 1;;
esac
if [ -f $W/wg0.conf ]; then systemctl enable wg-quick@wg0; systemctl restart wg-quick@wg0; fi
echo "Llave pública de este lado: $(wg pubkey < $W/llave)"
