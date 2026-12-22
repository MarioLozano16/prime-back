# Arquitectura

WhatsApp → Meta → webhook (firma) → tabla `entrada` → `Recepcion` → `Coordinador` (cliente, caso, respuesta) → `Motor` (reparto) → tabla `salida` → `Buzon` (revalida y envía) → Meta.

- Todo cambio de reparto toma un cerrojo de PostgreSQL, así que dos copias de la app no se pisan.
- Un envío dudoso no se repite: queda como fallido y avisa.
- El navegador solo habla con el front; Next reenvía `/api/v1` a la API. El WebSocket solo dice «cambió algo».
- La IA llena datos; nunca redacta ni decide.
