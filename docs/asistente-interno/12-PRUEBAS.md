# Pruebas

- `ReglasAsistenteTest`: búsqueda, claves, permisos, ficha pública, lectura de archivos y aislamiento del código, sin base.
- `AsistenteInternoTest`: de punta a punta con PostgreSQL y con WhatsApp e IA simulados: accesos, límites, horarios, duplicados, memoria, fallas, presupuesto, audio, documentos, reportes, solicitudes, recordatorios, que nadie se dé permisos y panel.
- `AsistenteApagadoTest`: cómo queda en producción y la convivencia con las fichas en el mismo número.
- `ConsultasTest`: 112 preguntas y a qué consulta llega cada una.
- CRM: `e2e/interno.spec.ts`.

Corren en GitHub en cada subida. Ninguna usa la base de producción ni envía mensajes.

**Sin probar todavía:** un mensaje real por WhatsApp, una nota de voz real y la calidad de la IA real en conversaciones largas.
