# Robot de asignaciones

Revisa lo que reparte 21Online y, el día que esté autorizado, corrige lo que se repartió mal. **Hoy no puede cambiar nada en 21Online.**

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
- `Destino21` es la única puerta a 21Online. Hoy la ocupa `SinAcceso21`, que siempre contesta que no se puede.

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

## Lo que falta para corregir de verdad

1. Permiso escrito: Dirección lo entregó el 31-dic-2026. No nombra cambios de etapa ni de configuración: siguen sin permitirse.
2. La forma autorizada de hacerlo. Si es por API: una clase que implemente `Destino21`. Si es por navegador: un servicio aparte (Chromium no cabe en los 512 MB de la API) con una cuenta de servicio.
3. Probarlo con prospectos de prueba autorizados antes de encender APROBACION, y después AUTOMATICO.

## Variables

| Variable | Para qué | De fábrica |
|---|---|---|
| `ASIGNACION_EJECUCION_ENABLED` | Permite escribir en 21Online | false |
| `ASIGNACION_EMERGENCY_STOP` | Paro fijo desde el servidor | false |
| `C21_LEGACY_ENABLED` | Enciende la API anterior; deja constancia | false |

## Volver atrás

Publicar el commit anterior. V35 y V36 solo agregan; las reglas de la base aceptan también los estados viejos.
