# Estado actual

23 de diciembre de 2026.

- API: `https://jlprime-api.onrender.com` (plan `0.5c-512mb`, de pago: ya no se duerme).
- CRM: `https://prime-front-drab.vercel.app`. Entrada de demostración sin contraseña, solo con datos ficticios (`JLPRIME_DEMO`).
- Base `jlprime-db` en Render, plan `0.1c-256mb`, de pago. `render.yaml` fija los dos planes para que un despliegue no los cambie.
- OpenAI conectado. `gpt-6-luna` probado de verdad con un cliente ficticio; `gpt-6.2-sol` integrado y probado solo con una IA simulada.
- WhatsApp: número propio del bot, abierto a todos desde el 23-dic-2026 (`WHATSAPP_SOLO_NUMEROS` vacía). Con un número ahí vuelve el piloto: solo se habla con ese teléfono y no sale nada a asesores ni a dirección.
- Token de Meta permanente (usuario del sistema, sin vencimiento) y las 13 plantillas aprobadas en la cuenta de prueba. Falta una prueba real de ida y vuelta con ese token.
- Los reportes de las 9:00 y 20:30 se guardan siempre y, en el piloto, van al número autorizado con la marca «piloto».
- El inventario, el directorio y las guardias reales se importan desde el CRM con cuenta de administrador; todavía no están en producción.
- El número institucional sigue en su servicio actual.
- Messenger, Instagram, formularios y comentarios: publicados y apagados (`REDES_ENABLED=false`) hasta conectar la página.
- Cloudinary sin conectar: faltan `CLOUDINARY_API_KEY` y `CLOUDINARY_API_SECRET` en Render.
- Falta crear el primer administrador del CRM.

## Seguir en otra computadora

1. Clonar `prime-back` y `prime-front` juntos en la carpeta personal, con Java 21 y la versión de Node que pide Next.js 16.
2. Servidor: `./mvnw verify` (levanta su propio PostgreSQL). CRM: `npm ci`, `npm run lint`, `npm run typecheck`, `npm test`, `npx playwright install chromium` y `npm run e2e`. En una computadora sin `~/jlprime-tools` no hace falta `env.sh`.
3. No hay secretos locales: todos viven en Render y Vercel. Para subir cambios hace falta la cuenta de GitHub del dueño; cada push a `main` despliega.
4. El directorio, las guardias, el inventario y la revisión del sistema anterior son privados: se pasan a mano, nunca por estos repositorios.
