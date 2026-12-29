# WhatsApp

Se usa la misma aplicación de Meta y el mismo webhook. Meta indica en cada mensaje a qué número llegó (`phone_number_id`), y con eso se separa antes de cualquier paso comercial.

| Número | ID en Meta | Quién lo atiende |
|---|---|---|
| Bot propio | Está en `META-WHATSAPP.md` | Bot de clientes, abierto al público desde el 23 de diciembre |
| Número de prueba de Meta | Está en `META-WHATSAPP.md` | Nadie |
| Institucional | No pasa por aquí | 21Online y el piloto por Zernio |
| Asistente interno | **Por confirmar** | Nadie todavía |

**No se da por hecho que el número de prueba y el del bot sean el mismo.** Si se pone el ID del bot de clientes, el asistente no enciende hasta poner además `INTERNAL_ASSISTANT_REPLACES_BOT=true`. Con eso, el bot deja de contestar en ese número; los botones y las respuestas a avisos de la operación siguen por su camino.

Un número de prueba de Meta solo puede escribir a los teléfonos que se registren en Meta como destinatarios.

- Un mensaje repetido por Meta se atiende una vez.
- Solo se contesta al número que escribió, nunca a otro.
- Un envío se reintenta solo cuando es seguro que no salió.
- Notas de voz: apagadas. Imágenes y documentos: preparados, sin activar.
