# prime-back

Back end de la app JL Prime: Cloudflare Worker `jlprime-app`.

`worker.js` es el archivo ya empaquetado, no el código fuente original.

Conexiones que usa: `ASSETS`, `DB` (D1), `LLAVE_BOT`, `CODIGO_ALTA` y `ORDENES`. Los valores se configuran en Cloudflare y nunca se guardan aquí.

Falta: la estructura de la base D1 y la configuración de Wrangler.
