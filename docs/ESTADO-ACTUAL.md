# Estado actual

22 de diciembre de 2026.

- API: `https://jlprime-api.onrender.com` (plan `0.5c-512mb`, de pago: ya no se duerme).
- CRM: `https://prime-front-drab.vercel.app`. Entrada de demostración sin contraseña, solo con datos ficticios (`JLPRIME_DEMO`).
- Base `jlprime-db` en Render, plan `0.1c-256mb`, de pago. `render.yaml` fija los dos planes para que un despliegue no los cambie.
- OpenAI conectado. `gpt-6-luna` probado de verdad con un cliente ficticio; `gpt-6.2-sol` integrado y probado solo con una IA simulada.
- WhatsApp de prueba: recibe y contesta con la IA, solo con el número autorizado (`WHATSAPP_SOLO_NUMEROS`). En el piloto tampoco sale nada a otro teléfono, ni a asesores ni a dirección.
- Los reportes de las 9:00 y 20:30 se guardan siempre y, en el piloto, van al número autorizado con la marca «piloto».
- El inventario, el directorio y las guardias reales se importan desde el CRM con cuenta de administrador; todavía no están en producción.
- El número institucional sigue en su servicio actual.
