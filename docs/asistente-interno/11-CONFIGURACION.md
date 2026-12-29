# Configuración

En Render. Sin ellas, todo queda apagado:

| Variable | Si falta | Para qué |
|---|---|---|
| `INTERNAL_ASSISTANT_ENABLED` | `false` | Recibir mensajes |
| `INTERNAL_ASSISTANT_SEND_ENABLED` | `false` | Permitir respuestas |
| `INTERNAL_ASSISTANT_TEST_MODE` | `true` | Contestar solo a accesos «de prueba» |
| `INTERNAL_ASSISTANT_PHONE_NUMBER_ID` | vacía | ID del número en Meta (no es el teléfono) |
| `INTERNAL_ASSISTANT_ACCESS_TOKEN` | la de WhatsApp | Solo si el número está en otra cuenta |
| `INTERNAL_ASSISTANT_REPLACES_BOT` | `false` | Confirmar que sustituye al bot de clientes |

No están en `render.yaml` a propósito: se agregan a mano el día que se decida.

En Salvia, pestaña Configuración: modelo, topes de gasto, límites de mensajes, memoria, resultados por mensaje, audios, retención y mensaje de mantenimiento.
