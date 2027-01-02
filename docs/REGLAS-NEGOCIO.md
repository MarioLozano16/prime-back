# Reglas de negocio: del sistema original al nuevo

**Probada** = tiene prueba automática en local. **Implementada** = está en el código, sin prueba propia. Nada aquí afirma prueba real con clientes.

## Reparto

| Función original | Estado | Dónde |
|---|---|---|
| Su asesor primero; hasta 12 meses (ajuste `cartera_meses`; cumplidos exactos todavía cuentan); nunca se lo quitan y se avisa a dirección. Los 12 meses vienen del primer código de Salvia: no consta que Dirección los haya aprobado ni que 21Online use el mismo plazo | Probada | `Datos.diasDeCartera`, `Motor.suAsesor`, `volvio` |
| Captador: 25 min, avisos a los 10 y 18, máximo 10 al día **sumando todos los canales**: personas distintas que sí le llegaron; ni propuestas, ni fallas, ni pruebas, ni la misma persona dos veces. Del 11 en adelante va la guardia. Avisarle al captador está listo y apagado (`aviso_tope_captador`) | Probada | `Recibidos`, `Decisor` |
| Guardia 9:00–17:45 (los domingos, hasta las 20:00) por quien recibió menos hoy; aviso a los 5; pasa a los 10 | Probada | `Motor.asignar` |
| Entre las 17:45 y las 20:00 (lun–sáb) lo nuevo espera a la guardia siguiente. Con el ajuste `oficina_tarde` en sí, además se avisa a la oficina por si quiere asignarlo; no cambia a quién le toca. De fábrica está en no | Probada | `Decisor`, `Motor.asignar` |
| En el número institucional, Instagram y Messenger, un plazo que vence después de la guardia se avisa a Dirección y el relevo pasa a la guardia siguiente. Lo que alguien recibe cuando la guardia ya terminó no le cuenta como falta | Probada con 21Online simulado | `Canalizador.plazo`, `Canales.vence` |
| A quien se relevó también se le cuenta ese cliente en su tope y en la rotación del día | Probada | `piloto_relevo`, `Simulador.hoy` |
| Asesor con menos clientes abiertos | Probada | `Motor.asignar` |
| Descansos, comidas y ausencias por horas: mientras duran no recibe nuevos por ningún camino; conserva su guardia y sus clientes, y regresa solo a la hora marcada o cuando lo avisan. Quien lo sustituye se agrega como turno de ese día | Probada | `Datos.descansa`, `AsignacionesApi` |
| Las guardias mandan desde 21Online; lo capturado en Salvia queda como excepción. Una lectura fallida o un mes vacío no borra nada | Probada con conexión simulada; la real falta | `Guardias21` |
| Oficina asigna a mano (lun–sáb); avisos a los 15 y 30 | Probada | `Motor.manual` |
| Acepto / No disponible; el botón viejo no sirve | Probada | `Motor.aceptar`, `noDisponible` |
| 10 minutos para escribir después de aceptar | Probada | `Motor.revisar` |
| Faltas: 2.ª advierte, 3.ª pausa el día; varias en 10 min cuentan una; se pueden quitar | Probada | `Motor.falta` |
| Sin falta si el aviso no salió | Probada | `Motor.avisoSalio` |
| Noche: reparto parejo a las 9:00, un aviso, relojes desde 9:10 | Probada | `Motor.lista` |
| 25 dic y 1 ene no se reparte; 24 y 31 dic hasta 15:00. El bot sí atiende, los 365 días a toda hora | Probada | `Horario`, `Coordinador.permitido` |
| Si vuelve a escribir con la oficina cerrada, su mismo asesor recibe el aviso al abrir | Probada | `Motor.volvio` |
| Si en 21Online ya lo atiende alguien (lista teléfono y asesor), va con esa persona; si no recibe aquí, decide la oficina | Probada; la lista sale del «Exportar CSV» del Pipeline | `Datos.cartera`, `Prospectos21` |
| Nadie sin respuesta: la IA retoma si puede; si le toca a una persona, a los 10 min se avisa a su asesor y a los 30 a dirección | Probada | `Agente.vigilar` |
| Alertas urgentes a dirección por WhatsApp, juntas, máximo una cada 5 min y con la oficina abierta: las de la noche salen a las 9:00 si siguen abiertas. Las fallas graves del servicio (Centurionsito detenido, WhatsApp sin llave, robot detenido, gasto de IA) salen de inmediato si `alertas_tecnicas` está en sí | Probada con envíos simulados | `Reportes.alertas` |
| Los avisos a todos los asesores llegan al dispositivo de guardia (ajuste `guardia_telefono`), con el nombre de cada quien; nunca a su teléfono personal. Lo que se responde ahí cuenta para el asesor del mensaje citado. Sin ese número no se avisa a nadie y dirección se entera | Probada con envíos simulados | `Datos.telefono`, `Recepcion.mensaje` |
| El asesor atiende desde su WhatsApp: al aceptar, responde al bot y su texto llega al cliente con su nombre; lo que diga el cliente le regresa. Aceptar no cuenta como atender. Con varios clientes debe citar el mensaje | Probada con envíos simulados | `Recepcion.delAsesor`, `Datos.reenviar` |
| Mismo cliente por teléfono o correo, nunca por nombre | Probada | `Coordinador.llega` |
| Cliente nuevo que confirma interés en **dos o más propiedades**: guardia, aunque las haya captado la misma persona (Dirección, 2-ene-2027; antes se quedaba el primer captador). Con una sola, su captador. Las que solo se le mostraron no cuentan. Todas quedan en la ficha | Probada | `Decisor` (`VARIAS`), `Simulador`, `Supervision.varias` |
| Ya atendido por un asesor, si pide otra propiedad no cambia de responsable; al captador de la otra solo se le avisa | Probada | `Coordinador.ligar`, `Avisos.coordina` |
| **Corte del histórico**: lo que entró antes del 2-ene-2027 05:32:08 UTC (versión `3d0b4aa`) no se reasigna, no cambia de etapa y no se vuelve a decidir con reglas nuevas. Si ese cliente vuelve a escribir, se atiende la actividad nueva | Probada | `jlprime.corte-historico`, `Datos.historico` |
| Quejas, gerencia e inversionistas: a dirección, sin reloj | Probada | `Motor.direccion` |
| Dirección escribe y no detiene el reloj | Probada | `Api.escribir` |
| Dos revisiones a la vez no asignan doble | Probada | `Datos.cerrojo` |
| Comentarios de Facebook e Instagram solo avisan a Marketing | Pendiente | requiere conectar esos canales |
| Reportes a dirección 9:00 (la noche) y 20:30 (24 horas), con el texto original | Probada; el envío real depende del token y de plantillas aprobadas | `Reportes`, `Plantilla` |
| De qué anuncio o portal llegó el cliente: solo lo que consta en el mensaje | Probada | `Recepcion`, `Lectura.portal` |
| Al aceptar, el asesor recibe quién es, qué casa, qué escribió y dónde contestar | Probada | `Motor.datosAlAsesor` |
| Más de 25 clientes en 15 minutos, o un mensaje sin procesar: alerta a dirección | Probada la primera | `Datos.alertaDelDia` |
| Sin calendario de guardias cargado, el cliente espera y se avisa a la oficina | Probada | `Motor.asignar` |
| «No disponible» no quita un cliente que ya era de ese asesor | Probada | `Motor.noDisponible` |
| Directorio y guardias desde un archivo (Excel o CSV) con vista previa; nadie nuevo queda recibiendo clientes; un nombre que no coincide con una sola persona se rechaza | Probada | `Directorio` |
| Cobertura de guardias por día, a 7, 15 y 30 días: huecos, turnos fuera de horario o en día cerrado, y personas que no pueden cubrir | Probada | `Calendario` |

## Bot

| Función original | Estado |
|---|---|
| Se llama Centurionsito y se presenta en el primer mensaje | Probada |
| Contesta y pide un solo dato a la vez; no repite preguntas | Probada |
| Trato de usted; el bot manda solo su respuesta, sin aviso de privacidad ni firma (Dirección, 23 dic 2026) | Probada |
| Propiedad por clave o enlace; solo inventario cargado | Probada |
| Hasta 3 opciones, misma zona, ±10 % | Probada |
| Pide asesor o visita: se avisa a una persona, no se confirma nada | Probada |
| BAJA y queja lo callan; se pausa por conversación o en general; calla 24 horas si escribe una persona, o una hora con la oficina cerrada | Probada |
| Colega: comisión 50 % | Implementada |
| Notas de voz: se transcriben | Implementada, sin probar con audio real |
| Piloto institucional: 3 propiedades exactas por ronda, hasta 3 rondas, y página para marcar favoritas | Probada con IA simulada |
| Número institucional: captador 10/18/25, los demás 5/10, relevo a la guardia y luego a quien tenga menos clientes; oficina 15/30; aceptar da 10 minutos; faltas en observación | Probada; el cambio en 21Online lo hace el robot cuando está encendido; si no, a mano |
| Todos los canales con el mismo reparto: su asesor, el captador, la guardia, quien tenga menos clientes. Sin propiedad conocida no se inventa captador | Probada con eventos ficticios | `Supervision`, `Canales` |
| Se reconoce por teléfono, correo o identificador de Instagram o Messenger; nunca por nombre | Probada | `Relaciones`, `identidades21` |
| Instagram y Messenger: mismos plazos, hasta el primer mensaje de una persona. No son faltas; a quien ya era su cliente no se le quita | Probada con eventos ficticios | `Canales.vence` |
| Si nadie está marcado en «Equipo», entran quienes el directorio dice que reciben y tienen WhatsApp validado | Probada | `Supervision.equipo` |
| Red Century 21 y EasyBroker en las opciones | Pendiente |
| Agente de IA que conversa y usa herramientas; las reglas fijas son respaldo | Probada con IA simulada; falta OpenAI real |
| Límite de gasto de OpenAI | Probada |

## Visitas y seguimiento

| Función original | Estado |
|---|---|
| 9:00–17:00, 4 h de anticipación, 45 + 30 min, feriados | Probada en parte (feriados y horas sin prueba propia). También respeta descansos y el calendario de 21Online del asesor que compartió su enlace |
| Se confirma con cliente, asesor y acceso | Probada |
| Recordatorios 24 h y 1 h | Implementada |
| Etapa Visita solo con reporte; mensaje 2 h después con botones | Probada |
| Visita sin confirmar a menos de 24 h, y visita sin reporte 2 h después: alerta | Probada |
| 3 días de silencio en negociación: alerta; escribirle al cliente está apagado (`seguimiento_negociacion`) hasta que Dirección lo autorice | Probada |
| Propietarios: al asesor se le recuerda el estudio de mercado y el análisis de factibilidad | Probada |
| Reportes: casos que pasaron el tiempo de su etapa, cerrados y captaciones firmadas | Probada |
| Consultar, crear, mover y cancelar citas en 21Online | Orden simulada y probada; falta la conexión real |
| Google Calendar en espejo: lo anotado ahí con el nombre de un asesor le ocupa la hora, y cada visita confirmada se copia una sola vez | Probada con un Google simulado; apagada hasta tener credencial | `GoogleAgenda` |
| Dos turnos del mismo asesor el mismo día, sin encimarse | Probada | `Guardias21`, `Directorio`, `Api.guardia` |
| Un cliente que ya atiende una persona y lleva 30 minutos de oficina sin respuesta sale en Alertas | Probada | `Piloto.olvidos` |

## Decisiones mías, por confirmar

- El manual no dice cuándo «vuelve» un cliente ya atendido: se usó 24 horas sin mensaje de una persona.
- El último horario del 24 y 31 de diciembre es 14:15, para terminar a las 15:00.
- El PDF de reparto y el bot en Python difieren (25 contra 10 min del captador; a quién se avisa). Se siguió el PDF, y los tiempos se cambian en Ajustes.
