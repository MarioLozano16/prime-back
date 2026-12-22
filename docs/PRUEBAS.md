# Pruebas

| Tipo | Qué | Resultado |
|---|---|---|
| Local automática | 44 pruebas con PostgreSQL 17 real y WhatsApp simulado (`./mvnw verify`) | En verde, 22 dic 2026 |
| Local manual | Arranque en modo producción, 600 peticiones, 322 MB | Correcto |
| Real en Render | API en `https://jlprime-api.onrender.com`: salud 200, conexión interna y migración aplicada, sin sesión 401, webhook con token malo 403 y sin firma 401 | Correcto, 22 dic 2026 |
| Real con WhatsApp | | Pendiente |
