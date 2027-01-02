#!/bin/bash
# Pasa el robot de un servidor a otro sin que trabajen los dos. Si algo falla, el anterior vuelve a quedar encendido.
# Uso: mudar.sh <ssh anterior> <ssh nuevo>     (el nuevo ya pasó por «vps.sh preparar» y «vps.sh cerrar»)
# No copia la sesión de 21Online ni IP_AUTORIZADA: el robot nuevo se conecta a Salvia, pero no abre 21Online hasta que Dirección confirme la IP.
set -euo pipefail
[ $# = 2 ] && [ "$1" != "$2" ] || { sed -n 3,4p "$0"; exit 1; }
antes=$1 nuevo=$2 dir=prime-back/robot env=/etc/salvia-robot.env
viejo() { ssh "$antes" "cd $dir && sudo docker compose $*"; }
otro() { ssh "$nuevo" "cd $dir && sudo docker compose $*"; }

echo "1. El servidor nuevo sale a internet desde México"
donde=$(ssh "$nuevo" "sudo sed -n 's/^SALVIA_URL=//p' $env | xargs -I{} curl -fsS -m 15 {}/cdn-cgi/trace"); ip=$(sed -n 's/^ip=//p' <<<"$donde"); pais=$(sed -n 's/^loc=//p' <<<"$donde")
[ "$pais" = MX ] || { echo "Sale desde «$pais», no desde México: no se muda nada"; exit 1; }
[ "$(ssh "$nuevo" "curl -fsS4 -m 15 https://ipinfo.io/country")" = MX ] || { echo "Otra fuente no la ubica en México: no se muda nada"; exit 1; }

echo "2. Programa y ajustes en el nuevo, sin arrancarlo"
ssh "$nuevo" "[ -d prime-back ] && git -C prime-back pull -q --ff-only || git clone -q https://github.com/MarioLozano16/prime-back"
ssh "$antes" "sudo grep -v '^IP_AUTORIZADA=' $env" | ssh "$nuevo" "sudo sh -c 'umask 077; cat > $env.tmp; grep -q ^ROBOT_SECRETO=. $env.tmp && mv $env.tmp $env'"
otro build -q

echo "3. Registros del anterior y relevo"
viejo logs --no-color --timestamps robot | ssh "$nuevo" "umask 077; cat > registros-anteriores.log"
regresa() { echo "Falló: vuelve a trabajar el anterior"; otro stop || true; viejo start; }
trap regresa ERR
trap 'trap - ERR; regresa; exit 1' INT TERM HUP
viejo stop                       # con «unless-stopped» sigue detenido aunque ese servidor reinicie
[ -z "$(viejo ps -q --status running)" ]
sleep "${ESPERA:-75}"            # Salvia no le da trabajo a otro hasta 70 segundos después
otro up -d
for i in $(seq 1 12); do estado=$(otro ps --format '{{.Health}}'); [ "$estado" = healthy ] && break; sleep "${PAUSA:-10}"; done
[ "$estado" = healthy ]
trap - ERR INT TERM HUP
echo "Listo. IP fija que hay que autorizar en 21Online: $ip"
echo "Falta: IP_AUTORIZADA=$ip en $env cuando Dirección la confirme, «docker compose up -d» y entrar con entrar.js (docs/ROBOT.md)."
echo "El anterior quedó detenido, no borrado. Para volver: detener el nuevo y «docker compose start» en el anterior."
