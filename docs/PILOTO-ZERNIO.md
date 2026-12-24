# Piloto en el número institucional (Zernio)

Centurionsito atiende **un solo teléfono autorizado** en el WhatsApp institucional. Las asesoras siguen en la Bandeja Omnicanal de 21Online. Nace apagado.

## Cómo funciona

1. Salvia consulta por la API oficial de Zernio (v2) **solo la conversación autorizada**, cada 4 a 12 segundos. No lista la bandeja, no la marca como leída y no crea ni cambia webhooks: el de 21Online queda igual.
2. La IA conversa y pide; el servidor decide. Propiedades, precios y ligas salen del inventario.
3. Antes de cada mensaje, foto o ficha vuelve a leer la conversación. Si contestó una persona, cancela lo pendiente y se calla.
   Si no se sabe si un mensaje salió (corte o error de Zernio), no lo repite: espera 90 segundos a verlo en la conversación y, si no aparece, se detiene y avisa en pantalla.
4. Un mensaje saliente que no esté en nuestros registros se toma como de una persona, aunque Zernio diga «api». La única excepción es el saludo automático de la oficina, por su texto exacto.
5. Solo Dirección devuelve la conversación a Centurionsito, desde Inteligencia › Piloto institucional.

Usa tablas propias (`piloto_*`): no crea prospectos, así que no toca reparto, avisos, faltas, relevos ni reportes. El número propio del bot no cambia.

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

- De 3 a 5 propiedades por ronda y máximo 3 rondas; no repite ni rellena. No pasa del presupuesto sin permiso; con permiso, hasta 10 % arriba.
- Cada propiedad va en un mensaje con su foto de portada, precio, dos cualidades y liga. La ficha en PDF sale una vez, cuando la propiedad le interesa; si no hay foto o WhatsApp no la acepta, sale desde el principio. Si cambia de precio o se cancela antes de salir, no sale.
- Aviso de privacidad en el primer mensaje, una sola vez.
- Tipo de inmueble: se busca la palabra entera («hospital» no es «hospitalidad») y se distingue lo que es, lo que su anuncio dice que podría adaptarse y lo que solo tiene cerca. Lo adaptable se ofrece solo si no queda nada que lo sea, y se aclara.
- El nombre de WhatsApp se usa como referencia, no como dato confirmado.
- Entregar solo registra la solicitud: el servidor detiene frases como «le comunico con un asesor» o «ya le avisé», porque Salvia no ve si 21Online avisó.
- Citas: solo se registran como solicitud.
- Al entregar, el cliente recibe un resumen natural en el chat, que la asesora ve en 21Online. El resumen interno se queda en Salvia.
- Todo mensaje de la IA pasa por un filtro que detiene código, claves, instrucciones y datos no verificados. Si falla dos veces, va un mensaje seguro.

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

- `Simulador` calcula a quién le tocaría el cliente con las reglas de `Motor.asignar`: su asesor, captador de la **primera propiedad que confirmó**, guardia, menos clientes abiertos y oficina. Solo lee. Lo que la IA sugirió no cuenta como interés.
- Al entregar, manda un mensaje de diagnóstico (🧪) solo al teléfono autorizado o al ensayo. La IA no ve ni los comandos ni el diagnóstico.
- Comandos: `/reiniciar`, `/cliente_nuevo`, `/cliente_existente [nombre]`, `/identidad_real`, `/perfil`, `/asignacion`, `/resumen`, `/estado`, `/detener`. Se atienden después de comprobar el teléfono completo. Si una persona tomó la conversación o está en pausa, ninguno la devuelve: eso se hace en Salvia.
- Antes de abrir el piloto a clientes hay que quitar el diagnóstico y los comandos.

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

La conexión es `Destino21`. Hoy solo existe `SinAcceso21`: la entrega queda en `PENDIENTE_ASIGNACION` y no se asigna ni se avisa a nadie. Agregar la conexión no la enciende: además hace falta `C21_ASSIGN_ENABLED=true`. Lo que esperó más de dos horas no se manda solo, porque pudo asignarse a mano. Las notas de 21Online admiten 500 letras (visto el 24-dic-2026); la nuestra va en partes con folio. Mientras tanto Dirección asigna en 21Online y lo marca en la pantalla del piloto. Al recibir la credencial se escribe la conexión real y se reemplaza esa clase. La solicitud está en `TICKET-21ONLINE.md`.
