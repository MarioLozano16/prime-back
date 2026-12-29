# Pruebas

- `ReglasAsistenteTest`: búsqueda, claves, permisos, ficha pública y aislamiento del código, sin base.
- `AsistenteInternoTest`: de punta a punta con PostgreSQL y con WhatsApp e IA simulados: aislamiento, accesos, límites, horarios, duplicados, memoria por persona, cambios de permisos, fallas, presupuesto, audio, documentos y panel.
- `AsistenteApagadoTest`: cómo queda en producción y qué pasa si el número es el del bot.
- CRM: `e2e/interno.spec.ts`.

Corren en GitHub en cada subida. Ninguna usa la base de producción ni envía mensajes.

**Sin probar todavía:** un mensaje real de WhatsApp en el número del asistente y la calidad de las respuestas de la IA real en conversaciones largas. Lo primero necesita el número; lo segundo se puede ver desde el simulador.
