# Pruebas

| Tipo | Qué | Resultado |
|---|---|---|
| Local automática | 114 pruebas con PostgreSQL 17 real; WhatsApp y OpenAI simulados (`./mvnw verify`) | En verde, 22 dic 2026 |
| Local manual | Arranque en modo producción, 600 peticiones, 322 MB | Correcto |
| Real en Render | API en `https://jlprime-api.onrender.com`: salud 200, conexión interna y migración aplicada, sin sesión 401, webhook con token malo 403 y sin firma 401 | Correcto, 22 dic 2026 |
| Real en Vercel | CRM en línea y conectado con la API | Correcto, 22 dic 2026 |
| Real con OpenAI, `gpt-6-luna` | Cliente ficticio en producción, 3 mensajes: datos registrados, propiedad consultada, reparto a un asesor de prueba, calificación, resumen y visita anotada. Aparte: intento de manipulación rechazado, sin promesas de plusvalía ni crédito, queja pasada a una persona | Correcto, 22 dic 2026; 0.0044 USD la conversación |
| Real con OpenAI, `gpt-6.2-sol` | | Pendiente: requiere entrar con cuenta propia, la demostración ya no llega a OpenAI |
| Real con WhatsApp | Webhook verificado por Meta | Falta el primer mensaje |
| Local automática | Servidor con PostgreSQL 17 real y los servicios externos simulados; robot contra una página de mentira; CRM y televisión en un navegador real con la API interceptada | En verde, 1 ene 2027. `AuditoriaTest` guarda las fallas que encontró la revisión de ese día |

El `Dockerfile` corre `./mvnw verify`: si una prueba falla, Render no publica.

Las pruebas con IA simulada comprueban lo que hace el sistema con lo que la IA pida; no miden qué tan bien conversa el modelo.
