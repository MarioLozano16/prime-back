# Escenarios revisados antes del robot, 2 de enero de 2027

Simulado = prueba automática con PostgreSQL real, reloj propio, personas ficticias y 21Online, WhatsApp e IA de mentira. **Simulado no es comprobado en producción.** Las decisiones posteriores de Dirección mandan sobre los documentos del principio; las reglas están en `REGLAS-NEGOCIO.md`.

## Matriz de reglas

| Escenario | Qué pasa | Prueba |
|---|---|---|
| Cliente con prospecto abierto, asesor vigente | Lo conserva; no se lo quitan aunque descanse o pida la propiedad de otro | `s02`, `t04`, `DecisorTest.suAsesorVaAntesQueElCaptador…`, `enPausaConservaASuCliente` |
| Prospecto cerrado; regresa después de meses | Cuenta hasta 12 meses desde su último movimiento | `ControlAsignacionesTest.masDeDoceMeses…`, `onceDoceYTreceMeses…` |
| Varias conversaciones o registros | Manda el abierto más reciente; si dos asesores lo tienen, lo revisa una persona | `elProspectoAbiertoMasReciente…`, `unTelefonoEnDosClientes…` |
| Escribe por Instagram y luego por WhatsApp | Se une por teléfono, correo o identificador; nunca por nombre | `CanalesTest` |
| Cambia de teléfono | Si no hay correo ni identificador en común, entra como nuevo. **Límite conocido** | sin prueba propia |
| Su asesor se dio de baja | Decide una persona | `siQuienLoAtendiaSeFue…` |
| Su asesor no responde | Recordatorios, aviso a Dirección, relevo solo si no era ya su cliente | `t01`, `o01`, `o11` |
| Alguien lo cambió a mano | Se respeta | `t07`, `siAlguienLoPasaAOtraPersona…` |
| Pide una propiedad: GI, seis dígitos, enlace o QR | Va a su captador. El QR es un enlace con la clave GI | `s01`, `IdentificadorTest`, `BotTest.reconoceClavesYEnlaces` |
| Por anuncio de Meta | Solo si el anuncio está ligado a una propiedad | `unAnuncio…` |
| Dos o más propiedades, del mismo captador o de varios | Guardia, salvo que ya tenga asesor | `variasPropiedadesVanALaGuardia…`, `s05` |
| Vendida, retirada, de otra oficina o desconocida | La vendida va con su captador y se avisa; lo que no se reconoce se revisa | `vendidaRetiradaOCancelada…`, `propiedadAmbiguaDesconocidaOExterna` |
| Sin teléfono, datos incompletos, mensaje ilegible | No se afirma nada | `sinTelefonoNoSeAfirmaNada`, `sinVerElMensajeNoAcusaANadie` |
| El cliente y el registro dicen propiedades distintas | Se revisa | `siElClienteYElRegistroDicen…` |
| Captador fuera de guardia | Recibe lo de sus propiedades | `fueraDeGuardiaEsperaPeroElCaptadorNo`, `z01` |
| Captador en descanso, ausente, de baja, sin teléfono o sin identificador | Va la guardia; lo que no se puede entregar se avisa a Dirección una vez | `captadorNoDisponible…`, `ausenteODadoDeBaja…`, `p03` |
| Décimo cliente y siguientes | El 11.º va a la guardia; la misma persona cuenta una vez en todos los canales | `b06`, `elTopeEsUno…` |
| Una, varias o ninguna guardia; carga distinta; cambio de turno | Quien recibió menos hoy; sin guardia, quien tenga menos clientes; si no hay nadie, la oficina | `DecisorTest`, `RepartoTest` |
| Domingo, festivo, horario especial, medianoche, cambio de mes y de año | Reloj de la oficina, no el del servidor | `cambioDeAnio`, `el24YEl31…`, `navidadCierra…`, `deNocheMira…`, `z01` |
| Vendedor o propietario que renta | Guardia, no el captador | `quienOfreceSuCasa…`, `s06` |
| Inversionista, queja o gerente | Dirección, sin reloj | `a15`, `a16`, `a17` |
| Colega | Se le dice 50 %; no es un cliente más | `alColegaSeLeDice…` |
| BAJA | Se calla y se avisa. «Planta baja» no es una baja | `e30`, `a18`, `plantaBaja…` |
| Spam o proveedor | No llega a un asesor | `alColegaSeLeDiceElCincuentaPorCientoYElSpam…` |
| Solo pide información, o ya encontró | Lo interpreta la IA: se probó el manejo, no la calidad de cada conversación | límite conocido |

## La apertura y los reinicios

`z01` recorre de 8:30 a 10:30 minuto a minuto; `z02` apaga el servidor a las 8:59, 9:00, 9:01 y 9:09 y al volver da una vuelta doble. En los cuatro sale lo mismo: una ficha, un reporte a Dirección, dos recordatorios y una alerta. Nada a clientes y ninguna falta.

| Hora | Qué corre |
|---|---|
| 8:00–8:59 | Lecturas y atención de Centurionsito. Nada a asesores |
| 9:00 | Fichas de la noche todavía vigentes, reporte de la noche a Dirección, alertas abiertas |
| 9:10 | Empieza el plazo de lo repartido al abrir. Captador: avisos a los 10 y 18, relevo a los 25. Guardia: a los 5 y 10 |
| 17:45 (domingo 20:00) | Lo nuevo espera a la guardia siguiente |
| 20:00 | Última hora para alertas comerciales |
| 20:30 | Reporte del día |
| 23:59–0:00 | Cambian solos el día de faltas, el tope y el gasto de IA: se calculan por fecha, no hay tarea que los borre |

Todo lo programado está en `reparto/Tareas.java`. Mandan WhatsApp solo `fichas`, `reparto`, `citas`, `salida`, `agente`, `seguimientos`, `piloto`, `alertas`, `reportes` y la cola del asistente interno. Lo demás lee o calcula. Si una tarea tarda, la siguiente vuelta de esa misma tarea espera. Dos servidores a la vez no repiten: cada trabajo se aparta en la base.

## Telcel compartido: fichas y asistente interno

| # | Escenario | Comprobado en |
|---|---|---|
| 1, 5 | Pregunta después de recibir una ficha, o mientras llega otra | `AsistenteApagadoTest.comparteElNumero…` |
| 2 | Tres fichas juntas | `p10`, `b04` |
| 3, 9 | Botón o evento repetido | `limiteDePersonaYDuplicados`, `e26`, `b01` |
| 4, 10, 11 | Ficha vieja, fuera de orden, o de alguien sin acceso al asistente | `b01`, `noDisponible…`; los botones nunca pasan por el asistente |
| 6 | Dirección pregunta mientras se reparte | colas separadas; `conEnviosApagados…`, `p10` |
| 7 | Asistente apagado o en pausa | `comparteElNumero…` |
| 8 | OpenAI no responde | `siLaIaFalla…`, `e28` |
| 12 | Audio con un aviso pendiente | `comparteElNumero…`, `notaDeVoz…` |
| 13 | Desconocido | `p13`, `desconocidoNiRespuesta…` |
| 14 | Cambio de rol | `cambiarPermisosBorraElContexto…` |
| 15 | Alguien del equipo escribe también como cliente | `unMensajeAlNumeroDeClientes…`, `enElNumeroCompartido…` |

`ConsultasTest` recorre 112 preguntas distintas y comprueba a qué consulta llega cada una. No mide la redacción de la IA real.

## Volumen

Con la memoria de producción (`-Xmx190m`), en una computadora local. Producción tiene menos procesador: sirve para ver el límite de memoria y el crecimiento, no para prometer tiempos.

| Milisegundos | 1,000 | 5,000 | 10,000 prospectos |
|---|---|---|---|
| Primera carga completa | 2,961 | 11,407 | 18,638 |
| Repetir sin cambios | 405 | 955 | 1,803 |
| Comparar el reparto | – | 3,691 | 5,490 |
| Prioridades | 111 | 72 | 71 |
| Calidad de datos | 333 | 628 | 1,066 |
| Coincidencias | 376 | 1,056 | 1,376 |
| Directorio | – | 82 | 86 |

Con 10,000 se quedaba sin memoria; se corrigió leyendo de cada prospecto solo lo que se usa. Las cifras de 1,000 se midieron con 320 MB. Repetir: `VOLUMEN=5000 ./mvnw test -Dtest=VolumenTest`.

## Los 487 prospectos del 15 de diciembre al 2 de enero

Solo análisis: no se recalculó ni se cambió a nadie. Todos tienen asesor; eso no prueba que sea el correcto.

| Clasificación | Casos |
|---|---|
| Correcta | 17 |
| Correcta por excepción (conservó a su asesor) | 2 |
| Incorrecta | 16 |
| Corregida manualmente | 0 vistas |
| Pendiente de revisión | 7 |
| Información insuficiente | 445 |

La supervisión empezó el 30 de diciembre: de los 422 anteriores no hay foto de la guardia ni de la disponibilidad de ese día. 408 no tienen propiedad ligada. Otros 11 coinciden con el captador de hoy, pero no consta cómo estaba entonces, y por eso no se cuentan como correctos.
