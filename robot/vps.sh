#!/bin/bash
# Prepara un Ubuntu 24.04 recién contratado para el robot. Se corre una vez, como root; repetirlo no daña nada.
# Uso: vps.sh preparar "<llave pública ssh>"  → usuario, cortafuegos, Docker y actualizaciones
#      vps.sh cerrar                          → quita la entrada de root y las contraseñas (después de comprobar que «salvia» entra con su llave)
set -euo pipefail
case "${1:-}" in
preparar)
  [[ "${2:-}" == ssh-ed25519\ * ]] || { echo "Falta la llave pública"; exit 1; }
  export DEBIAN_FRONTEND=noninteractive; hostnamectl set-hostname salvia-robot-prod; timedatectl set-timezone America/Mexico_City
  apt-get update; apt-get -y -o Dpkg::Options::=--force-confold full-upgrade; apt-get -y install ufw fail2ban unattended-upgrades docker.io docker-compose-v2 git
  id salvia >/dev/null 2>&1 || adduser --disabled-password --gecos "" salvia; echo "salvia ALL=(ALL) NOPASSWD:ALL" > /etc/sudoers.d/salvia; chmod 440 /etc/sudoers.d/salvia
  install -d -m 700 -o salvia -g salvia /home/salvia/.ssh; grep -qxF "$2" /home/salvia/.ssh/authorized_keys 2>/dev/null || echo "$2" >> /home/salvia/.ssh/authorized_keys; chown salvia:salvia /home/salvia/.ssh/authorized_keys; chmod 600 /home/salvia/.ssh/authorized_keys
  ufw default deny incoming; ufw default allow outgoing; ufw limit OpenSSH; ufw --force enable
  printf 'APT::Periodic::Update-Package-Lists "1";\nAPT::Periodic::Unattended-Upgrade "1";\n' > /etc/apt/apt.conf.d/20auto-upgrades
  printf 'Unattended-Upgrade::Automatic-Reboot "true";\nUnattended-Upgrade::Automatic-Reboot-Time "04:30";\n' > /etc/apt/apt.conf.d/52salvia
  # Docker reinicia lo que se cae, no lo que se traba.
  echo '*/5 * * * * root docker ps -q --filter name=robot --filter health=unhealthy | xargs -r docker restart >/dev/null' > /etc/cron.d/salvia-robot
  [ -f /etc/salvia-robot.env ] || { (umask 077; printf 'SALVIA_URL=https://jlprime-api.onrender.com\nROBOT_SECRETO=%s\n' "$(openssl rand -hex 32)" > /etc/salvia-robot.env); }
  systemctl enable --now docker fail2ban; ufw status; docker --version;;
cerrar)
  [ -s /home/salvia/.ssh/authorized_keys ] || { echo "salvia no tiene llave: no se cierra nada"; exit 1; }
  printf 'PermitRootLogin no\nPasswordAuthentication no\nKbdInteractiveAuthentication no\nAllowUsers salvia\n' > /etc/ssh/sshd_config.d/00-salvia.conf; sshd -t; systemctl reload ssh; sshd -T | grep -Ei '^(permitrootlogin|passwordauthentication|allowusers)';;
*) sed -n 2,5p "$0"; exit 1;;
esac
