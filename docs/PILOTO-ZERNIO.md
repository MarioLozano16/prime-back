# Asistente comercial en el número institucional (Zernio)

Centurionsito atiende en el WhatsApp institucional a **un solo teléfono de prueba** o, si Dirección lo abre, a **todos los clientes**. Las asesoras siguen en la Bandeja Omnicanal de 21Online. Nace apagado.

## Cómo funciona

1. Salvia consulta por la API oficial de Zernio (v2) **solo la conversación autorizada**, cada 4 a 12 segundos. En modo prueba no lista la bandeja. No la marca como leída y no crea ni cambia webhooks: el de 21Online queda igual.
2. La IA conversa y pide; el servidor decide. Propiedades, precios y ligas salen del inventario.
3. Antes de cada mensaje, foto o ficha vuelve a leer la conversación. Si contestó una persona, cancela lo pendiente y se calla.
   Si no se sabe si un mensaje salió (corte o error de Zernio), no lo repite: espera 90 segundos a verlo en la conversación y, si no aparece, se detiene y avisa en pantalla.
4. Un mensaje saliente que no esté en nuestros registros se toma como de una persona, aunque Zernio diga «api». La única excepción es el saludo automático de la oficina, por su texto exacto.
5. Solo Dirección devuelve la conversación a Centurionsito, desde Inteligencia › Piloto institucional.

Usa tablas propias (`piloto_*`): no crea prospectos, así que no toca reparto, avisos, faltas, relevos ni reportes. El número propio del bot no cambia.

## Alcance: prueba o todos

Se elige en Inteligencia › Asistente comercial y se guarda en la base (`piloto_control.alcance`). Va aparte del modo: «Todos» con «Solo redacta» muestra qué contestaría a cada cliente sin enviar nada.

Con **todos los clientes**:

- Cada seis segundos pregunta a Zernio qué conversaciones cambiaron (`updatedSince`) y lee solo esas. Atiende hasta tres a la vez (`ZERNIO_A_LA_VEZ`), primero la que más espera, y nunca la misma en dos hilos. Hace como máximo 50 llamadas por minuto (`ZERNIO_POR_MINUTO`); las demás esperan turno. Si una falla, se pausa sola y las demás siguen.
- No entra donde ya escribió una persona, hasta que Dirección le devuelva la conversación. Qué cuenta como automático:
  - lo que Zernio marca como `broadcast`, `sequence`, `workflow`, `comment_automation` o `bulk-api`, o como agente de Meta;
  - el saludo de la oficina y los textos que Dirección marcó con «Fue automático» (`piloto_automatico`), sin contar el nombre del cliente.
  - 21Online manda todo como `api`, lo escriba alguien o no. Por eso, si el texto no es conocido, cuenta como de una persona.
- No contesta lo que llegó antes de abrirlo o de encenderlo.
- No atiende grupos, teléfonos del equipo ni conversaciones sin teléfono comprobable.
- A un cliente nunca le llegan comandos ni diagnósticos: son solo del teléfono de prueba. La última puerta (`Piloto.impedimento`) cancela por tipo de envío y por frases internas, lo escriba quien lo escriba. Abrirlo a todos cancela los diagnósticos que quedaban en cola.
- 21Online asigna desde el primer mensaje y eso no cambia. «Entregado» significa que el perfil quedó listo para la asesora; la pantalla muestra quién la tiene en 21Online.
- Volver a «solo la prueba» o el paro de emergencia cancelan lo que estaba por salir.

## La entrega al asesor

Los asesores trabajan solo en Omnicanal de 21Online: **no usan Salvia ni necesitan cuenta**. Dirección lleva las entregas en Inteligencia › Asistente comercial.

- **Quién.** Su asesor, el captador de la propiedad que confirmó, la guardia y las reglas de respaldo (`Simulador.decidir`).
- **Plazo.** Corre desde que 21Online muestra al prospecto con quien toca, no desde que Salvia lo eligió (`turno_en`, V40). El captador tiene `captador_minutos` (25); los demás, `guardia_minutos` (10). Al vencer le toca a la guardia, que rota, y si nadie de guardia puede, a quien tenga menos clientes abiertos. Lo que llegó con la oficina cerrada corre desde las 9:10 del siguiente día hábil, con sus minutos por cada cliente y en orden. A la oficina se le recuerda a los 15 y a los 30 minutos. No hay relevo si ya lo movió de etapa, si alguien lo cambió en 21Online, si contestó una persona o si 21Online no responde. El cambio de turno no se lo quita a quien ya lo tiene. A quien ya era cliente de alguien tampoco se le quita: decide Dirección (`Canalizador.plazo`).
- **Quién vale si le tocaba a la guardia.** Quien 21Online ya eligió con su propia regla (`Guardia: se lo dio 21Online`), aunque Salvia no tenga calendario. A su asesor anterior, al captador y a Dirección sí se les respeta el turno.
- **Botones.** «Acepto el lead» da `atender_minutos` (10) para escribirle en Omnicanal, aunque al captador le quedaran más. «No disponible» registra que no puede y propone a otra persona, sin falta; quien lo tiene en 21Online no cambia hasta que alguien lo mueva ahí, y así se le dice. Valen solo para ese prospecto y mientras siga con esa persona. Aceptar no cuenta como atender: eso solo consta cuando contesta una persona.
- **Faltas** (`Canalizador.falta`). Solo si venció el plazo, consta que la ficha llegó con su tiempo completo (o la aceptó) y no era su propio cliente. Nacen en observación (`faltas_institucionales`=no): se anotan y no cuentan. Con «sí»: varias en 10 minutos cuentan una, la 2.ª advierte y la 3.ª deja de proponerle clientes ese día, sin quitarle los suyos ni apagarlo.
- **Pasos** (`Canalizador.fase`): perfilado, asesor determinado, asignación pendiente, esperando respuesta (asignación confirmada, plazo corriendo), reasignación pendiente, atención humana y excepción de Dirección. En los movimientos quedan además asignación confirmada, plazo vencido, reasignación confirmada y resumen guardado. Todo vive en la base: un reinicio sigue donde iba.
- **Mientras nadie contesta**, Centurionsito sigue: resuelve dudas, registra cambios y muestra otras propiedades si se las piden. En cuanto contesta una persona, se calla.
- **Paso a mano.** 21Online no reasigna por su API ni releva solo a quien no contesta. Mientras 21Online no muestre al asesor que toca, la entrega sale en «Falta un paso a mano»: se cambia en el Pipeline de 21Online, y con el prospecto se mueve la conversación.
- **Resumen.** `Notas21` lo guarda en el historial del prospecto con `POST /Lead/{leadKey}/notes` (permiso `leads:notes`, documentado en https://api.21online.lat/api/v1/external/docs). Va en partes de 500 letras con folio, como «API externa», y el cliente no lo ve. Nace apagado; Dirección lo manda por caso o lo deja automático. Cada parte consta en `piloto_nota21` antes de salir y no se repite, porque la API no deja leerlas ni borrarlas. La API no escribe notas en la conversación de Omnicanal.
- **Ficha al asesor.** `Avisos` manda el prospecto al WhatsApp del asesor cuando 21Online ya lo muestra con él, nunca antes. Sale por el número propio de Meta (`WHATSAPP_PHONE_NUMBER_ID`), jamás por el institucional: si fueran el mismo, no enciende. Por eso no crea prospectos ni conversaciones en 21Online.
  - Fuera de las 24 horas va una plantilla (`ficha_prospecto_asignado`, `ficha_prospecto_guardia`, `ficha_prospecto_cambio`) con lo esencial. Al tocar «Ver ficha completa» llegan todos los datos y hasta tres PDF de lo que eligió. Si el asesor escribió hace menos de 24 horas, llega completa de una vez.
  - Solo sale con la oficina abierta. Lo de la noche llega a las 9:00; si son dos o más, en una lista (`lista_leads_asesor`).
  - Las plantillas `_v2` llevan los botones. Mientras Meta no las apruebe salen las anteriores y los botones llegan al tocar «Ver ficha completa».
  - Recordatorios (`recordatorio_lead`) a los 10 y 18 minutos al captador y a los 5 a los demás, solo si ya recibió la ficha.
  - Si una persona contesta antes de terminar el perfil, recibe lo que se sabe (`PARCIAL`). Si el cliente confirmó otra propiedad, su captador se entera sin datos del cliente (`COORDINAR`).
  - Un desconocido que escribe al número interno recibe una sola respuesta al día con el número de la oficina; no se crea cliente ni contesta la IA.
  - Una por prospecto, asesor, tipo y versión (`aviso_asesor`): un reinicio no la repite. Un cambio importante (propiedad, presupuesto, operación, tipo o visita) manda otra, máximo tres.
  - Solo recibe quien está activo, con las fichas encendidas y el WhatsApp validado por Dirección en Equipo. Se revisa otra vez justo antes de enviar. `asesor.whatsapp` lo cambia Dirección; `telefono` lo actualiza 21Online.
  - «Entregada» y «Leída» solo cuando Meta lo confirma. Lo que falla deja una alerta (`ASISTENTE_FICHA`) y se reenvía desde Asistente comercial.
  - Lo que un asesor conteste a una ficha no llega al cliente, no crea nada y recibe un solo recordatorio de usar Omnicanal.
  - La prueba de Dirección le llega a su teléfono, con la marca «PRUEBA INTERNA», y nunca al asesor.
- **Avisos a Dirección** en Inicio: cada entrega (`ASISTENTE_ENTREGA`), cada prospecto que 21Online tiene con otra persona o cuyo plazo venció (`ASISTENTE_PLAZO`, urgente; se quita sola al corregirse) y el asistente detenido más de cinco minutos (`ASISTENTE_DETENIDO`). Ninguno manda mensajes.
- `/centurionsito` existe por si algún día un asesor tiene cuenta: solo lee lo suyo. Hoy nadie la usa.

## Candados

Todos deben cumplirse; si falta un dato, no actúa.

- Render: `ZERNIO_ENABLED`, `ZERNIO_PILOT_ENABLED`, `ZERNIO_API_KEY`, `ZERNIO_ACCOUNT_ID`, `ZERNIO_PROFILE_ID`, `ZERNIO_NUMERO` (institucional) y `ZERNIO_TEST_PHONE`, los dos con lada de país.
- `ZERNIO_SEND_ENABLED`: sin él solo redacta borradores.
- `ZERNIO_CONVERSATION_ID`: opcional, si Zernio no encuentra la conversación por el teléfono.
- Salvia: modo Apagado, Solo redacta o Contesta. Se guarda en la base; un reinicio o despliegue no lo cambia.
- La cuenta es de WhatsApp, del perfil configurado y del número institucional; la conversación y cada mensaje son del teléfono completo.
- Paro de emergencia: en Salvia, o `ZERNIO_EMERGENCY_STOP=true` en Render. Al quitarlo sigue apagado.

La llave de Zernio: limitada al perfil JL Prime, con lectura y escritura solo de mensajes y lectura de cuentas.

## Reglas de atención

- De 1 a 3 propiedades por ronda y máximo 3 rondas (9 en total); no repite ni rellena. Si solo una o dos cumplen, las manda de una vez. Ofrece ampliar zona, presupuesto (hasta 10 %) o tipo solo si ninguna cumple o ninguna le convence.
- La ronda sale en un solo mensaje: saludo, lista numerada con zona y precio, y el enlace a la página de selección. Lo arma el servidor, así que la cantidad y los precios coinciden con la página. Si una se cancela o cambia de precio antes de salir, se vuelve a elegir la ronda completa.
- La propiedad que pide por chat va en su propio mensaje con foto, precio, dos cualidades y liga. La ficha en PDF sale por chat una vez, cuando dice ahí que le interesa; en la página está desde el principio.
- Aviso de privacidad en el primer mensaje, una sola vez.
- Tipo de inmueble: se busca la palabra entera («hospital» no es «hospitalidad») y se distingue lo que es, lo que su anuncio dice que podría adaptarse y lo que solo tiene cerca. Lo adaptable se ofrece si no queda nada que lo sea o si el cliente lo acepta, y se aclara.
- El nombre de WhatsApp se usa como referencia, no como dato confirmado.
- Entregar solo registra la solicitud: el servidor detiene frases como «le comunico con un asesor» o «ya le avisé», porque Salvia no ve si 21Online avisó.
- Citas: solo se registran como solicitud. Si no dijo día y horario, se los pregunta una vez; la entrega a la asesora no espera su respuesta y el resumen se actualiza cuando contesta.
- Los diagnósticos internos (🧪) solo salen al teléfono de prueba. Se comprueba al crearlos y otra vez al enviarlos.
- Al entregar, el cliente recibe un resumen natural en el chat. El resumen interno se queda en Salvia. La Bandeja Omnicanal muestra lo que escribe el cliente, pero no lo que contesta Centurionsito (comprobado el 30-dic-2026).
- Todo mensaje de la IA pasa por un filtro que detiene código, claves, instrucciones y datos no verificados. Si falla dos veces, va un mensaje seguro.

## Página de selección

`/seleccion/<llave>` en el sitio; API en `/api/v1/seleccion/<llave>` (`Seleccion.java`). Sin cuenta: la llave es de 24 bytes al azar, dura `seleccion_dias` (7) y solo abre esa ronda. Muestra fotos, medidas, hasta dos cualidades tomadas de la ficha (si no dice nada, no se inventan), lo que hay que considerar y el PDF. No lleva teléfono, nombre ni datos del asesor.

- El cliente marca favoritas y descartadas, o «Ninguna me convenció», con comentario opcional. Puede corregirlo hasta 10 veces.
- La página solo guarda. Lo aplica el piloto en su vuelta, con los mismos candados: si hay paro no hace nada, y si ya atiende una persona se registra pero el bot no contesta.
- Una favorita ahí cuenta como interés confirmado. Marcar en la página no abre la ventana de 24 horas de WhatsApp.
- Una prueba nueva cierra las páginas de la anterior. La IA nunca ve la llave.

## Activar

1. Poner las variables en Render. 2. Modo «Solo redactar» e «Iniciar prueba limpia». 3. Escribir desde el teléfono autorizado y revisar el borrador. 4. `ZERNIO_SEND_ENABLED=true` y «Encender respuestas».

## Regresar

- Al momento: Paro de emergencia. Definitivo: `ZERNIO_ENABLED=false` o borrar la llave en Zernio. 21Online no depende de nada de esto.
- Código: `git revert` del cambio. La migración V17 solo agrega tablas y una guía: la versión anterior funciona con ellas puestas.
- Respaldo: Render recupera la base a cualquier momento de los últimos 3 días (jlprime-db › Recovery). Antes de V17 se creó además una exportación completa ahí mismo.

## Límites conocidos

- Entre la última lectura y el envío queda menos de un segundo en que una asesora podría escribir a la vez.
- Falta comprobar en real que Zernio muestre lo que una persona conteste desde el teléfono de WhatsApp Business.
- Las notas internas de 21Online no tienen API conocida; por eso se usa el resumen en el chat.
- Pruebas: `PilotoZernioTest` cubre los escenarios que se pueden simular y `ZernioTest` lo que viaja a Zernio.

## Reparto simulado y comandos

- `Simulador` calcula a quién le tocaría el cliente con las reglas de `Motor.asignar`: su asesor, captador si confirmó **una sola propiedad**, guardia (también si confirmó dos o más), menos clientes abiertos y oficina. Solo lee. Lo que la IA sugirió no cuenta como interés.
- Al entregar, manda un mensaje de diagnóstico (🧪) solo al teléfono autorizado o al ensayo. La IA no ve ni los comandos ni el diagnóstico.
- Escribir solo «cliente nuevo» o «empezar de cero» equivale a `/cliente_nuevo`.
- Comandos: `/reiniciar`, `/cliente_nuevo`, `/cliente_existente [nombre]`, `/identidad_real`, `/perfil`, `/asignacion`, `/resumen`, `/estado`, `/detener`. Se atienden después de comprobar el teléfono completo. Si una persona tomó la conversación o está en pausa, ninguno la devuelve: eso se hace en Salvia.

## Por qué el número institucional no se puede aislar (23 dic 2026)

21Online asigna y avisa por su cuenta con cada contacto nuevo, sin pasar por Salvia, y quien ve el canal puede contestar. La cuenta de Dirección no puede consultar quién recibe esos mensajes (403). La prueba completa se hace en «Prueba aislada», en Inteligencia: mismo motor, inventario y reglas, sin Zernio.

## Canalizar sin una persona ni una computadora encendida

Revisado el 24 de diciembre de 2026.

- **Zernio** no documenta cómo asignar una conversación a alguien del equipo, dejar una nota interna en ella ni avisar a un usuario. Solo permite etiquetas y notas del contacto.
- **21Online**: la «API Externa» se contrata desde Configuración (vista el 24-dic-2026: $200 MXN al mes por credencial, 100,000 solicitudes). Tiene permisos de Lectura, Escritura y Clientes (este último, solo lectura). No hay documentación pública y no está confirmado que «Escritura» permita cambiar al asesor o dejar notas. No está contratada. «Fuentes de leads» sirve para mandar prospectos nuevos; no se ha probado y podría duplicar al cliente.
- **Salvia** ya sabe a quién le toca y corre sola en Render. Puede avisar por WhatsApp desde el número propio del bot, pero eso no reasigna en 21Online.
- No se usa la sesión de una persona ni un navegador automático en el servidor.
- **Plataforma anterior** (plus.21onlinemx.com): su API documenta escritura, pero al crear un prospecto no deja elegir al asesor. No se ha comprobado que comparta prospectos con la nueva.

### Cola de entregas

`piloto_canalizacion` guarda una entrega por prueba, con su estado, intentos y nota comercial; tras un reinicio sigue donde iba. `Canalizador` busca el expediente por teléfono completo, deja la nota una sola vez (lleva folio), asigna y relee el expediente antes de decir que quedó. Si ya lo atiende otra persona no se lo quita. Tras cinco fallas queda en `ERROR_ASIGNACION` y avisa al teléfono autorizado.

**Recordatorios y relevo** (V21). El captador recibe al cliente aunque no esté de guardia. Mientras nadie atienda: recordatorio a los 10 y 18 minutos; a los 25, último aviso y pasa a la guardia; de ahí rota entre quienes están de guardia. Los tiempos son los de Ajustes (`captador_*`, `guardia_*`). El de la guardia es de 10 minutos **provisional**: Dirección no lo ha confirmado. El reloj corre solo en horario de oficina. Se cancela si el asesor atiende, si una persona contesta en el chat o si alguien cambia al asesor en 21Online. A un cliente que ya era de su asesor no se le cambia: se avisa a Dirección. Si nadie de guardia puede, decide la oficina. Todo pasa dentro de 21Online, nunca por el teléfono personal del asesor. Probado con una conexión simulada: **en real no corre** hasta tener la credencial.

La conexión es `Destino21`. La ocupa el robot (`ROBOT.md`). Mientras no esté conectado la entrega queda en `PENDIENTE_ASIGNACION` y no se asigna ni se avisa a nadie. Agregar la conexión no la enciende: además hace falta `C21_ASSIGN_ENABLED=true`. Lo que esperó más de dos horas no se manda solo, porque pudo asignarse a mano. Las notas de 21Online admiten 500 letras (visto el 24-dic-2026); la nuestra va en partes con folio. Mientras tanto Dirección asigna en 21Online y lo marca en la pantalla del piloto. Al recibir la credencial se escribe la conexión real y se reemplaza esa clase. La solicitud está en `TICKET-21ONLINE.md`.
