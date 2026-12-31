# Robot de asignaciones

Revisa lo que reparte 21Online y, el día que esté autorizado, corrige lo que se repartió mal. **Hasta que se inicie su sesión y se elija un modo que corrija no cambia nada en 21Online.**

## Cómo trabaja

```mermaid
flowchart LR
  A[21Online reparte] --> B[Espejo21 lee por la API oficial] --> C[Decisor: reglas fijas, sin IA]
  C -->|bien| D[No hace nada]
  C -->|dudoso| E[Revisión de una persona]
  C -->|mal y comprobado| F[Robot: ¿se puede actuar?]
  F -->|modo que corrige| G[Ejecutor: revisa, ordena una vez, comprueba] --> H[asignacion_evento]
  F -->|otro modo| E
```

- `Decisor` decide a quién le toca: su asesora, la captadora, la guardia. Sin guardia pasa a quien tenga menos clientes de quienes estén marcados en «Equipo»; si no hay nadie marcado, a revisión.
- `Robot` dice cuándo y sobre cuáles se puede actuar. `Ejecutor` guarda la cola en `asignacion`, aparta cada caso (`for update skip locked`), ordena una sola vez y comprueba. Si no sabe qué pasó, vuelve a mirar; nunca repite.
- `Destino21` es la única puerta a 21Online. La ocupa `Robot21`: lee por la API oficial lo que esta da y pide lo demás al robot (`robot/`), un navegador normal que no oculta que es automático.
- El robot no recibe conexiones: `robot/enlace.js` pregunta a Salvia si hay trabajo (`Enlace21`, `/api/webhooks/robot`, con `ROBOT_SECRETO`) y devuelve la respuesta. Una orden jamás se repite por el camino: si no se sabe qué pasó, se vuelve a mirar en 21Online.
- A quien no contesta a tiempo lo releva la operación REASIGNAR, para WhatsApp, Instagram y Messenger. Mientras el robot no pueda, el aviso le llega a Dirección como siempre.

## Otras operaciones

`Operaciones` hace lo mismo para cargar guardias, transferir la conversación de Omnicanal, cambiar de etapa y crear, mover o cancelar citas: una orden por cosa, revisa antes, ordena una vez, comprueba. Cada una necesita estar en la lista de permitidas («Cambiar lo permitido»). Sin permiso, conexión o modo que escriba, queda como SIMULADA. Reasignar solo cuenta como hecho cuando 21Online lo confirma; después se pide la transferencia y se comprueba aparte.

## Modos

| Modo | Compara | Anota lo que haría | Corrige |
|---|---|---|---|
| DESACTIVADO | no | no | no |
| SUPERVISION | sí | no | no |
| SIMULACION | sí | sí | no |
| APROBACION | sí | no | lo que ordene una persona |
| AUTOMATICO | sí | no | solo lo inequívoco |

Los dos últimos exigen, todos a la vez: autorización escrita registrada, una conexión en `Destino21`, `ASIGNACION_EJECUCION_ENABLED=true` y que no haya paro. Durante los 14 días además hay que confirmarlo; la campaña no se corta y el panel separa los periodos.

**Inequívoco** es: comprobado con certeza alta, le tocaba a su asesora o a la captadora (nunca por guardia: el calendario de 21Online no se ve), llegó después de encender el modo y hace menos de 24 horas, sigue en «Nuevo», nadie lo ha movido ni revisado, sin posible duplicado y con una lectura de 21Online de menos de 45 minutos.

## Detenerlo

1. **Control de asignaciones › Robot › Pausar**: deja de corregir; la comparación sigue.
2. **Paro de emergencia**: detiene todo. Al quitarlo queda en «Solo supervisión».
3. En el servidor: `ASIGNACION_EMERGENCY_STOP=true`.

Con tres cambios sin confirmar se pausa solo y avisa. Si la conexión se cae o pide entrar otra vez, no corrige y avisa una vez al día.

## Quién puede

Ver: Dirección, Administrador y Gerencia. Cambiar el modo, pausar, detener y registrar la autorización: Dirección y Administrador. Todo queda en `asignacion_cambio` y `auditoria`.

## Su servidor

VPS de Contabo «salvia-robot-prod» (Ubuntu 24.04, 4 vCPU, 8 GB, 100 GB, EE. UU. Central), solo para el robot. Costo: 9.00 USD al mes; el primer pago fue de 11.40 por el cargo inicial. La dirección y la llave SSH las tiene Dirección; no van aquí.

- Entra solo el usuario `salvia` con llave. Root y contraseñas están cerrados. El único puerto abierto es SSH.
- `robot/vps.sh` prepara un servidor nuevo (`preparar`, comprobar la entrada, `cerrar`). `robot/compose.yml` lo corre: se reinicia solo, sin privilegios y con tope de memoria.
- Parches de seguridad automáticos; si piden reiniciar, a las 4:30.
- En `/etc/salvia-robot.env` (solo root): `SALVIA_URL`, `ROBOT_SECRETO` (el mismo que en Render) y, opcionales, `ROBOT_PARO=si`, `ROBOT_CITAS=si` y `ROBOT_POR_HORA`.

| Qué | Cómo |
|---|---|
| Actualizar | `cd ~/prime-back && git pull && cd robot && sudo docker compose up -d --build` |
| Ver qué hizo | `sudo docker compose logs --since 1h` (sin nombres ni teléfonos) |
| Detenerlo del todo | `sudo docker compose stop` |
| Sesión vencida | En una computadora con el proyecto: `cd robot && npm ci && npm run entrar`; entrar a 21Online en la ventana. Con acceso SSH, `npm run entrar -- salvia-robot` la manda directo; sin él, subir el archivo en Control de asignaciones › Robot › «Renovar la sesión». Después borrarlo |
| Se perdió el servidor | Contratar otro, `vps.sh preparar` y `cerrar`, clonar, `docker compose up -d --build`, cambiar `ROBOT_SECRETO` en Render e iniciar sesión. No hay nada más que respaldar: los datos viven en la base de Salvia |

## Salida fija en México

21Online solo se abre desde una IP mexicana fija que Dirección confirma con el proveedor. El robot se queda **detenido** hasta que la cuenta esté desbloqueada por la vía autorizada y esa IP esté confirmada.

- Una «puerta» propia en México y un túnel WireGuard desde el servidor del robot (`robot/tunel.sh`). Una sola IP, siempre la misma. Nada de proxies rotativos ni de ocultar que es un robot.
- La red del robot sale por el túnel o no sale: el bloqueo es del sistema y arranca antes que Docker. SSH y las actualizaciones siguen por la red normal.
- Antes de cada operación se compara la IP de salida con `IP_AUTORIZADA`. Si falta, no coincide o no se puede comprobar, no se abre 21Online y se ve en Control de asignaciones › Robot. La conexión con Salvia va por el mismo túnel: si se cae, el robot aparece sin conexión y lo pendiente se conserva.
- El túnel se reconecta solo. Probado el 31-dic-2026 en el servidor con una puerta simulada, no todavía con una en México.

Encenderla: 1) contratar la puerta (Ubuntu 24.04 en México, IP reservada, puerto UDP 51820 abierto); 2) `tunel.sh robot` en el servidor del robot, da su llave pública; 3) `tunel.sh puerta "<esa llave>"` en la puerta, da la suya; 4) `tunel.sh robot "<llave de la puerta>" <IP>`; 5) `IP_AUTORIZADA=<IP>` en `/etc/salvia-robot.env`; 6) con la IP confirmada y la cuenta desbloqueada, `docker compose up -d --build` e iniciar sesión. Las llaves privadas no salen de cada servidor.

## Lo que falta para corregir de verdad

1. La sesión de 21Online, con la cuenta que designe Dirección.
2. Terminar los 14 días de supervisión (13-ene-2027) y probar casos reales controlados en APROBACION antes de AUTOMATICO.
3. Citas: crear una se comprobó a mano; mover y cancelar no. Siguen cerradas en el servidor (`ROBOT_CITAS`).
4. Etapas y configuración: el permiso escrito no las nombra.

## Variables

| Variable | Para qué | De fábrica |
|---|---|---|
| `ASIGNACION_EJECUCION_ENABLED` | Permite escribir en 21Online | false |
| `ROBOT_SECRETO` | Con lo que el robot se identifica; 32 caracteres o más. Vacío: no hay robot | vacío |
| `ASIGNACION_EMERGENCY_STOP` | Paro fijo desde el servidor | false |
| `C21_LEGACY_ENABLED` | Enciende la API anterior; deja constancia | false |

## Volver atrás

Publicar el commit anterior. V35 y V36 solo agregan; las reglas de la base aceptan también los estados viejos.
