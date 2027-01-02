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

`Operaciones` hace lo mismo para cargar guardias, transferir la conversación de Omnicanal, cambiar de etapa y crear, mover o cancelar citas: una orden por cosa, revisa antes, ordena una vez, comprueba. Cada una necesita estar en la lista de permitidas («Cambiar lo permitido»). Sin permiso o modo que escriba, queda como SIMULADA. Si solo falta la conexión, queda PENDIENTE y se hace al volver: una reasignación espera 30 minutos, un turno o una cita hasta su fecha y lo demás 24 horas. Reasignar solo cuenta como hecho cuando 21Online lo confirma; después se pide la transferencia y se comprueba aparte.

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
2. **Paro de emergencia**: detiene todo, también lo que el robot hace solo para conservar su sesión; le llega en menos de medio minuto. Al quitarlo queda en «Solo supervisión».
3. En el servidor: `ASIGNACION_EMERGENCY_STOP=true`.

Con tres cambios sin confirmar se pausa solo y avisa. En cualquier modo, si su servidor lleva cinco minutos sin responder o 21Online cierra su sesión, sale una alerta técnica a Dirección, una al día.

## Quién puede

Ver: Dirección, Administrador y Gerencia. Cambiar el modo, pausar, detener y registrar la autorización: Dirección y Administrador. Todo queda en `asignacion_cambio` y `auditoria`.

## Su servidor

**Cambio en curso (31-dic-2026): Dirección decidió pasarlo a Vultr, Ciudad de México** (2 vCPU, 4 GB, Ubuntu 24.04, respaldos, 24 USD al mes), porque 21Online no acepta la IP de Estados Unidos. Lo de Contabo sigue aquí hasta que la mudanza esté comprobada y Dirección autorice cancelarlo.

Nunca dos robots a la vez: Salvia solo le da trabajo a uno (cabecera `X-Robot`) y a otro servidor le contesta 409 hasta que pasen 70 segundos sin saber del primero. Para mudarlo: `robot/mudar.sh <ssh anterior> <ssh nuevo>`. Comprueba que el nuevo salga desde México, copia los ajustes sin `IP_AUTORIZADA`, detiene el anterior antes de arrancar el nuevo y, si algo falla, vuelve a encender el anterior. Ensayado con servidores simulados.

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
| Sesión vencida | En una computadora con acceso SSH: `cd robot && npm ci && npm run entrar`. Ver «Salida fija» |
| Se perdió el servidor | Contratar otro, `vps.sh preparar` y `cerrar`, clonar, `docker compose up -d --build`, cambiar `ROBOT_SECRETO` en Render e iniciar sesión. No hay nada más que respaldar: los datos viven en la base de Salvia |

## Salida fija

El robot sale por la IP fija del propio servidor de Contabo. No hay túnel, VPN ni proxy. Al pasar a Vultr saldrá por la IP fija de ese servidor.

- `IP_AUTORIZADA` en `/etc/salvia-robot.env` es el permiso. Mientras falte, el robot corre y está conectado a Salvia, pero no abre 21Online; lo pendiente se conserva.
- Antes de cada operación se compara la IP de salida con ella. Si no coincide o no se puede comprobar, tampoco abre.
- Si 21Online cierra la sesión o muestra la cuenta bloqueada, el robot se detiene y aparta esa sesión: ni reiniciando la vuelve a usar.
- **La cuenta del robot es solo del robot.** Entrar con ella desde un teléfono o una computadora de la oficina, mientras el robot la usa, puede parecerle un viaje imposible a 21Online, que la bloquea.

Encenderla, en este orden: 1) Dirección recupera la cuenta y confirma por escrito la IP; 2) agregar `IP_AUTORIZADA=<IP>` en `/etc/salvia-robot.env`; 3) `cd ~/prime-back/robot && sudo docker compose up -d`; 4) en una computadora con acceso SSH: `cd robot && npm ci && npm run entrar`. La ventana sale por el servidor, así que 21Online ve siempre la misma ubicación. La contraseña la escribe una persona y no se guarda.

## Lo que falta para corregir de verdad

1. La sesión de 21Online, con la cuenta que designe Dirección.
2. Terminar los 14 días de supervisión (13-ene-2027) y probar casos reales controlados en APROBACION antes de AUTOMATICO.
3. Citas: crear una se comprobó a mano; mover y cancelar no. Siguen cerradas en el servidor (`ROBOT_CITAS`).
4. Etapas y configuración: el permiso escrito no las nombra.

## Activarlo, paso a paso

Nada de esto está hecho. Cada paso espera al anterior y a Dirección.

1. Dirección contrata el servidor de Vultr México y recupera la cuenta de 21Online, solo para el robot.
2. `robot/vps.sh preparar`, comprobar la entrada con llave, `robot/vps.sh cerrar`. Revisar que la hora esté sincronizada (`timedatectl`).
3. En Salvia, modo «Solo supervisión». Mudar con `robot/mudar.sh`. Si dice que volvió a encender el anterior, comprobarlo ahí con `docker compose ps`.
4. Dirección confirma por escrito la IP; agregar `IP_AUTORIZADA`, arrancar y `npm run entrar`. La contraseña la escribe una persona.
5. Observar 48 horas: sesión estable, sin alertas. Solo entonces decidir si se cancela Contabo.
6. Permitir `LEER_GUARDIAS` y comparar con el calendario.
7. SIMULACION: revisar lo que habría hecho.
8. Después del 13 de enero y con autorización de Dirección: `ASIGNACION_EJECUCION_ENABLED=true`, modo APROBACION y **un** caso real, mirado en 21Online. Después, al menos diez.
9. AUTOMATICO, primero en horario de oficina y con alguien mirando.

Si algo sale mal: Paro de emergencia, `ASIGNACION_EMERGENCY_STOP=true`, `ASIGNACION_EJECUCION_ENABLED=false`, y revisar uno por uno lo que dice `asignacion_evento`. Lo que el robot cambió no se deshace solo.

`C21_ASSIGN_ENABLED` se queda apagada y `ROBOT_CITAS` sin poner. Lo ordenado antes de encenderlo no se ejecuta: lo simulado queda simulado. No abre páginas de tickets ni de soporte, aunque se lo pidan.

## Variables

| Variable | Para qué | De fábrica |
|---|---|---|
| `ASIGNACION_EJECUCION_ENABLED` | Permite escribir en 21Online | false |
| `ROBOT_SECRETO` | Con lo que el robot se identifica; 32 caracteres o más. Vacío: no hay robot | vacío |
| `ASIGNACION_EMERGENCY_STOP` | Paro fijo desde el servidor | false |
| `C21_LEGACY_ENABLED` | Enciende la API anterior; deja constancia | false |

## Volver atrás

Publicar el commit anterior. V35 y V36 solo agregan; las reglas de la base aceptan también los estados viejos.
