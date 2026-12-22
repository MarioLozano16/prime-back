# Estado actual

22 de diciembre de 2026.

- API: `https://jlprime-api.onrender.com` (plan `0.5c-512mb`, de pago: ya no se duerme).
- CRM: `https://prime-front-drab.vercel.app`. Entrada de demostración sin contraseña, solo con datos ficticios (`JLPRIME_DEMO`).
- Base `jlprime-db` en Render, plan `0.1c-256mb`, de pago. `render.yaml` fija los dos planes para que un despliegue no los cambie.
- Agente de IA programado y probado con una IA simulada. Falta probarlo con OpenAI real: requiere `OPENAI_API_KEY` y saldo.
- WhatsApp de prueba: Meta verificó el webhook y `messages` está suscrito. Falta el primer mensaje real.
- El bot para clientes reales nace apagado (`bot_activo = no`).
- El número institucional sigue en su servicio actual.
