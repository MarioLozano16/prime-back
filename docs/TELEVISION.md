# Televisión de la oficina

`/tv`, con permiso propio por pantalla (Gestión de televisiones). Lee cada 15 segundos. No muestra teléfonos, mensajes, presupuestos ni por qué algo llegó a Dirección.

## Estados en tiempo real (`tv/Piso.java`)

Prospectos de las últimas 24 horas, y los entregados sin atender hasta 7 días. Cada estado sale de un hecho registrado; se enseña el primero que se cumple.

| Estado | Cuándo |
|---|---|
| En atención humana | Una persona ya le escribió, el caso está en manos de alguien o su etapa avanzó en 21Online |
| Requiere Dirección | Nadie lo atendió a tiempo, falló la asignación o se entregó a Dirección |
| Por vencer | Lleva 70 % o más del plazo que corre de verdad |
| En perfilamiento / Con Centurionsito | Lo atiende el asistente: ya dijo qué busca / todavía no |
| Aceptado | El asesor pulsó el botón |
| Recién llegado | Menos de 5 minutos |
| Falta asignar | Sin responsable, o con la asignación en proceso |
| Reasignado / Asignado | Tiene asesor: con cambio registrado / sin él |

## Temas (`tv/Ambiente.java`)

Solo decoración: no cambian guardias, horarios ni días cerrados. Automático, tema fijo (con último día) o sin festividades. Si coinciden varios gana la prioridad más alta; en empate, un evento de la oficina, luego el más corto, el que empezó después y el orden alfabético. Semana Santa y Día del Padre se calculan cada año. Halloween nace apagado. Aniversarios, cumpleaños y metas no vienen capturados: los agrega Dirección. Sin conexión, el tema también termina en su día.

La vista previa (`/tv#previa=…`) usa datos de ejemplo, lo dice en pantalla y no pide nada al servidor.

Después de publicar un cambio de la pantalla hay que pedir «Recargar pantalla» en cada televisión; luego, presionar OK en el control para volver a activar sonido y pantalla completa.
