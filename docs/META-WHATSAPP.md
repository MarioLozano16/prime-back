# WhatsApp (Meta)

- App: **PrimeBot**, `30246130538328515`, publicada el 22-dic-2026 (sin publicar, Meta no entrega mensajes reales). Portafolio: JL Prime Asset Holdings.
- **Número propio del bot** desde el 23-dic-2026: Phone Number ID `1554702504373540`, cuenta `3757867904379625`. El teléfono no se escribe aquí. Abierto a todos el 23-dic-2026 por orden de Mario: `WHATSAPP_SOLO_NUMEROS` vacía. Para volver al piloto se pone ahí el teléfono autorizado.
- Para volver al número de prueba basta con regresar a Render los dos identificadores siguientes.
- Número de prueba: +1 555 147 9047. Phone Number ID `1427571930439366`. Cuenta `1446893724087996`. API `v25.0`.
- Webhook: `https://<api>/api/webhooks/whatsapp`, campo `messages`.
- Secretos, solo en Render: `WHATSAPP_ACCESS_TOKEN`, `META_APP_SECRET`, `WHATSAPP_VERIFY_TOKEN`.
- Plantillas que usa el sistema, por crear en `es_MX`: `nuevo_lead_asesor`, `ficha_prospecto_asignado`, `ficha_prospecto_guardia`, `ficha_prospecto_cambio`, `lista_leads_asesor`, `recordatorio_lead`, `advertencia_faltas`, `resumen_cliente`, `aviso_segunda_propiedad`, `cita_propuesta`, `cita_confirmada`, `cita_recordatorio`, `cita_reagendar`, `seguimiento_visita`. Contestar a un cliente que acaba de escribir no necesita plantilla.
- Meta avisa que una app sin publicar solo recibe webhooks de prueba enviados desde su panel.
- Para producción: publicar la app, token permanente de usuario del sistema, plantillas aprobadas, método de pago y verificación del negocio.
- **No tocar** el número institucional ni su proveedor actual sin autorización escrita de Mario.

## Si la llave vence

El 22 de diciembre venció la llave temporal y los mensajes se quedaron sin salir. Ahora, si Meta contesta con el código 190, cada mensaje espera: al cliente hasta 23 horas desde su último mensaje, al asesor 12 y a dirección 6. Con la llave nueva sale solo, después de volver a validarse. Nadie recibe falta por un aviso que no salió. Se revisa cada hora y se avisa tres días antes de que venza.
