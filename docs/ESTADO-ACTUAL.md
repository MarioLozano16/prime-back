# Estado actual

2 de enero de 2027. Qué está encendido de verdad: `AUDITORIA-OPERACION.md`.

- La API oficial es la única fuente de 21Online. La anterior solo corre si alguien enciende `C21_LEGACY_ENABLED`.
- Robot de 21Online: en su propio servidor (Contabo, 9 USD al mes), conectado a Salvia sin puertos abiertos. Se recupera solo si se cae o si el servidor reinicia (probado el 31-dic-2026). Todavía no entra a 21Online: falta la cuenta y la IP autorizada. No corrige nada mientras dure la supervisión (13-ene-2027). Se va a mudar a un servidor en Ciudad de México. Ver `ROBOT.md`.
- Instagram, Messenger y formularios de Meta: se leen por Zernio cada 2 minutos, sin contestar. Entran al mismo reparto, plazos, relevo y fichas que WhatsApp. Se ven en Control de asignaciones › Canales.
- Televisión de la oficina (`/tv`): prospectos en tiempo real con su estado, tablero, guardia, cierres y captaciones, con un ambiente para cada día del año que se administra en Gestión de televisiones. Ver `TELEVISION.md`.
- Guardias de enero 2027: capturadas también en 21Online. Febrero en adelante hay que capturarlo allá.

- API: `https://jlprime-api.onrender.com` (plan `0.5c-512mb`, de pago: ya no se duerme).
- CRM: `https://prime-front-drab.vercel.app`. Sin entrada de demostración ni datos ficticios desde el 29-dic-2026.
- Base `jlprime-db` en Render, plan `0.1c-256mb`, de pago. `render.yaml` fija los dos planes para que un despliegue no los cambie.
- OpenAI conectado. `gpt-6-luna` probado de verdad con un cliente ficticio; `gpt-6.2-sol` integrado y probado solo con una IA simulada.
- WhatsApp: número propio del bot, ya de uso interno (fichas a asesores): a un desconocido le contesta una vez al día con el número de la oficina. `WHATSAPP_SOLO_NUMEROS` está vacía. Con un número ahí vuelve el piloto: solo se habla con ese teléfono y no sale nada a asesores ni a dirección.
- Token de Meta permanente (sin vencimiento). En la cuenta del bot están aprobadas todas las plantillas, también las `_v2` con botones (31-dic-2026). Prueba real de ida y vuelta con el número nuevo: bien, 3.3 s.
- El bot se llama Centurionsito y atiende los 365 días a toda hora. El reparto a personas espera a la siguiente apertura; 25 de diciembre y 1 de enero no se reparte.
- Cada minuto revisa que nadie quede sin respuesta. Las alertas urgentes van por WhatsApp a dirección a los números de `reportes_telefonos` (Ajustes), de 9:00 a 20:00; las fallas graves del servicio, a cualquier hora.
- Clientes que 21Online ya asignó: el sistema los respeta si se importa la lista (teléfono y asesor). 21Online no la exporta; mientras tanto no hay forma automática de saberlo.
- Los reportes de las 9:00 y 20:30 se guardan siempre y, en el piloto, van al número autorizado con la marca «piloto».
- El inventario, el directorio y las guardias reales se importaron desde el CRM con cuenta de administrador.
- Centurionsito atiende en el número institucional. El modo y a quién atiende se ven y se cambian en Inteligencia › Asistente comercial. Al confirmarse la asignación en 21Online, el asesor recibe la ficha en su WhatsApp por el número propio de Meta y contesta con botones: `PILOTO-ZERNIO.md`. Los reportes de las 9:00 y 20:30 suman sus cifras; con el 80 % del gasto autorizado de OpenAI sale una alerta (`IA_POR_TOPAR`).
- Centurionsito interno, para el equipo, en el mismo número de las fichas: encendido en modo de pruebas desde el 2-ene-2027, con una sola persona de Dirección; falta la prueba real: `asistente-interno/00-RESUMEN.md`.
- Messenger, Instagram, formularios y comentarios: publicados y apagados (`REDES_ENABLED=false`) hasta conectar la página.
- Cloudinary conectado. Las fotos se copian después de importar el inventario.

## Seguir en otra computadora

1. Clonar `prime-back` y `prime-front` juntos en la carpeta personal, con Java 21 y la versión de Node que pide Next.js 16.
2. Servidor: `./mvnw verify` (levanta su propio PostgreSQL). CRM: `npm ci`, `npm run lint`, `npm run typecheck`, `npm test`, `npx playwright install chromium` y `npm run e2e`. En una computadora sin `~/jlprime-tools` no hace falta `env.sh`.
3. No hay secretos locales: todos viven en Render y Vercel. Para subir cambios hace falta la cuenta de GitHub del dueño; cada push a `main` despliega.
4. El directorio, las guardias, el inventario y la revisión del sistema anterior son privados: se pasan a mano, nunca por estos repositorios.

## 2-ene-2027: revisión antes del robot

- Escenarios, apertura, volumen y clasificación de prospectos: `ESCENARIOS.md`.
- Dirección tiene «Lo que necesita su atención» (`web/Prioridades.java`, `GET /direccion/prioridades`): clientes esperando, prospectos sin asesor, guardias vacías, con hueco o con una sola persona, y oportunidades en riesgo. Se revisa cada 5 minutos con lo ya leído: no gasta API ni manda WhatsApp. También se le pregunta al asistente interno.
- V54 agrega dos columnas: cuándo llegó la ficha y cuándo se pidió el cambio. El código anterior funciona con ellas.

## 2-ene-2027: operación y precios

- Dirección abre con «Cómo va la operación» (`GET /direccion/operacion`, `web/Operacion.java`): prospectos, reparto, fichas, robot, visitas, guardia, avisos y conexiones, cada uno con lo confirmado, pendiente, con falla, suspendido, lo que no se sabe y lo que requiere a alguien. Solo lee.
- Un precio arriba de 300 millones entra si Dirección confirma ese precio exacto (V50, Calidad de datos).
- `RutasTest` revisa todas las rutas: sin sesión no responde ninguna y toda escritura dice quién puede.
