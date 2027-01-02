# Auditoría de la operación, 2 de enero de 2027

Leída en producción de madrugada, sin escribir nada. Versiones: servidor `134b496`, CRM `c24fcfc`.

## Estado real de cada función

| Función | Estado |
|---|---|
| Centurionsito en el número institucional | 1. Activa y comprobada |
| Copia de 21Online (propiedades, prospectos, clientes, equipo) | 1. Activa y comprobada |
| Comparar asignaciones, sin corregir | 1. Activa y comprobada |
| Nota con el resumen del cliente en 21Online | 1. Activa: 14 partes en 6 clientes, todas aceptadas. Es la única escritura automática a 21Online |
| Reportes de 9:00 y 20:30, y alertas urgentes por WhatsApp | 1. Activa y comprobada |
| Ficha al WhatsApp del asesor | 2. Activa, con una sola entrega real |
| Recordatorios, relevo propuesto y plazos | 2. Activos; en real no ha vencido ninguno |
| Lectura de Instagram, Messenger y formularios | 2. Activa; la mayoría llega sin teléfono ni correo |
| Faltas | 3. Apagadas: solo se observan |
| Aviso al captador en su tope, aviso de la tarde, seguimiento en negociación | 3. Apagados |
| Acciones de la IA para Dirección, asistente interno, Google Calendar | 3. Apagados |
| Cambiar asesor, transferir, guardias y citas con el robot | 4. Solo en simulación |
| Robot dentro de 21Online | 5. Falta la cuenta y la IP autorizada |
| Contestar por Meta en redes | 5. Falta conectar la página |
| EasyBroker y Mercado Libre | 6. Por desarrollar |

## Rutas que escriben en 21Online

| Ruta | ¿Puede escribir hoy? |
|---|---|
| `Lat21.nota` (automática o a mano) | Sí, solo notas |
| `Robot21`: asignar, transferir, turnos, citas | No: `falta()` responde que falta la IP |
| `Ejecutor` y `Operaciones` | No: modo de supervisión, y además dependen del robot |
| `FuenteLeads21` (crear prospectos) | No: no tiene conexión |
| `Canalizador` con `C21_ASSIGN_ENABLED` | No: apagada |
| API anterior y `Calendario21` | Nunca: solo leen |

Una orden que vence no se ejecuta después: la de cambiar asesor caduca a los 30 minutos y las demás a las 24 horas.

## La apertura

`PilotoZernioTest.z01` corre minuto a minuto de 8:30 a 10:30 el sábado 2 (después de un día cerrado) y el domingo 3 (una sola guardia), con personas ficticias y los ajustes de producción. Comprueba que el captador recibe lo de su propiedad aunque no esté de guardia, que a nadie más le llega, que al cliente no le sale nada solo, que no hay faltas y que no se escribe en 21Online.

## Los 14 captadores recuperados

Una de las 14 propiedades es de alguien marcado para recibir. Las otras 13 son de Dirección y administración, que no están en la lista de quienes reciben (`recibe`): por eso van a la guardia. No es baja, descanso ni horario. Que reciban o no lo decide Dirección.

## Las 65 asignaciones, vistas después

Estimación en memoria: no se volvió a procesar a nadie ni cambia lo registrado.

| | |
|---|---|
| Correctas | 19 |
| Distintas a la regla | 17: en 16 se pidió una propiedad que 21Online no ligó; en 1 no había guardia |
| Sin evidencia | 29: 12 de redes sin teléfono ni correo, 6 sin mensaje visible, 6 sin captador visible entonces, 5 con una clave GI que 21Online no pudo ligar |
| Con una clave GI legible podrían haber salido bien | 14 de las 16 (13 propiedades vigentes en la API y 1 que solo se ve en 21Online); las otras 2 ya no están activas |
| Cambiaron de asesor después | 0 |

## Consumo de la API

763 consultas en las primeras 27 horas de enero: cerca de 21,000 al mes, una quinta parte del límite de 100,000. Lectura incremental cada 5 a 15 minutos y completa cada 12 horas.

## Lo que se corrigió

- «No disponible» ya no dice que el cliente pasó a otra persona: dice que la reasignación está pendiente de confirmación.
- El aviso de relevo dice «sin confirmar en 21Online» mientras el robot no lo compruebe.
- Al cliente ya no se le dice que se avisó a su asesor: se le dice que se registró su solicitud.
- El reporte de la noche ya no da a entender que Salvia repartió lo que dio 21Online.

## Límites conocidos

- «Contestó una persona» quiere decir que el mensaje no lo mandó Salvia ni es un automático conocido. Zernio marca igual (`api`) lo que escribe una persona en la Bandeja y lo que redacta su IA, así que no prueba quién lo escribió. Por eso ninguna falta debe contarse solo con ese dato.
- El texto fijo de `reporte_noche_v3` dice «A las 9:00 se repartieron entre las guardias»: cambiarlo pide otra plantilla de Meta.
- `aviso_tope_captador` dice «pasa a la guardia»: antes de encenderlo hay que corregirlo, porque 21Online puede dárselo al captador.
- Los avisos `ASISTENTE_ENTREGA` no se cierran solos cuando ya contestó alguien.
