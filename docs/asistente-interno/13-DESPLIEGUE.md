# Despliegue y activación

El código va en `main`, apagado. `V53` agrega permisos, roles y la tabla de solicitudes; no toca datos comerciales.

Para encenderlo, en este orden:

1. En Salvia: Personas y accesos → dar de alta **un** teléfono de prueba, Activo y «de prueba».
2. En Render: `INTERNAL_ASSISTANT_ENABLED=true`, `INTERNAL_ASSISTANT_SHARED_NUMBER=true`, `INTERNAL_ASSISTANT_SEND_ENABLED=true`, `INTERNAL_ASSISTANT_TEST_MODE=true`.
3. En Salvia: Resumen → Modo de pruebas → Permitir envíos.
4. Desde el teléfono de prueba, escribir «hola» al número de las fichas. Comprobar que contesta una sola vez.
5. Comprobar que una ficha con sus botones sigue igual y que no apareció ningún prospecto nuevo.
6. Para más personas: darlas de alta una por una. Después, `INTERNAL_ASSISTANT_TEST_MODE=false` y Activar.

**Detener de inmediato:** panel → Detener envíos, o Apagar. Con Apagar, el número queda como antes: fichas, botones y reportes siguen. **Quitar por completo:** `INTERNAL_ASSISTANT_ENABLED=false`. No hace falta regresar `V53`: sin el asistente, nadie lee esas tablas.
