# Estado actual

22 de diciembre de 2026.

- API: `https://jlprime-api.onrender.com` (plan `0.5c-512mb`, de pago: ya no se duerme).
- CRM: `https://prime-front-drab.vercel.app`. Entrada de demostración sin contraseña, solo con datos ficticios (`JLPRIME_DEMO`).
- Base `jlprime-db` en Render, plan `0.1c-256mb`, de pago. `render.yaml` fija los dos planes para que un despliegue no los cambie.
- OpenAI conectado. `gpt-6-luna` probado de verdad con un cliente ficticio; `gpt-6.2-sol` integrado y probado solo con una IA simulada.
- WhatsApp de prueba: Meta verificó el webhook y `messages` está suscrito. Falta el primer mensaje real.
- El bot para clientes reales nace apagado (`bot_activo = no`).
- El número institucional sigue en su servicio actual.
