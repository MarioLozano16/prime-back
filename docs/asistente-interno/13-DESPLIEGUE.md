# Despliegue y activación

El código ya va en `main`, apagado. La migración `V24` solo agrega tablas y un disparador que observa.

Para encenderlo, en este orden:

1. Confirmar el número (`16-PENDIENTES.md`) y que esté en la misma aplicación de Meta que el webhook.
2. En Salvia: dar de alta uno o dos accesos y marcarlos «de prueba». Probar sus preguntas en el simulador.
3. En Render: `INTERNAL_ASSISTANT_PHONE_NUMBER_ID` y `INTERNAL_ASSISTANT_ENABLED=true`. Si es el número del bot de clientes, también `INTERNAL_ASSISTANT_REPLACES_BOT=true`.
4. En Salvia: Modo de pruebas. Escribir desde un acceso de prueba: la respuesta aparece como «retenido» y no sale.
5. En Render: `INTERNAL_ASSISTANT_SEND_ENABLED=true`. En Salvia: Permitir envíos. Escribir otra vez y comprobar que llega.
6. Comprobar que en Salvia no apareció ningún cliente ni prospecto nuevo por esos mensajes.
7. Para todo el equipo: `INTERNAL_ASSISTANT_TEST_MODE=false` y Activar.

**Detener de inmediato:** panel → Detener envíos, o Apagar. **Quitar por completo:** `INTERNAL_ASSISTANT_ENABLED=false`; si sustituía al bot, el bot vuelve a atender ese número.
