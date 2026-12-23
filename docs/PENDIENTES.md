# Pendientes

1. Probar `gpt-6.2-sol` real desde Pruebas y el Centro de Inteligencia, con una cuenta propia.
2. Crear el primer administrador y borrar `JLPRIME_BOOTSTRAP_TOKEN`.
3. Token de larga duración de Meta. Cloudinary: `CLOUDINARY_API_KEY` y `CLOUDINARY_API_SECRET`.
4. Pedir a 21Online nacional la «API Externa»: ver `21ONLINE.md`.
5. Con la cuenta de administrador, en este orden: Equipo › Importar directorio, después las guardias vigentes y al final Propiedades › Importar de 21Online. Encender a los asesores solo al cambiar de sistema.
5b. Plantillas: la app las da de alta sola en la cuenta de prueba; Meta las aprueba. En la cuenta institucional solo mira.
5c. Messenger, Instagram, formularios y comentarios: programados y probados con eventos ficticios (`RedesTest`). Falta conectar la página: `META_PAGINA_ID`, `META_PAGINA_TOKEN`, `META_INSTAGRAM_ID`, permisos de Meta y suscribir `messages`, `messaging_postbacks`, `leadgen` y `feed`. `REDES_RESPONDE` se queda en `false` mientras otro sistema conteste.
5d. Escritura en 21Online; vigilancia externa que consulte `/actuator/health/operacion`.
6. Revisar el aviso de privacidad: los mensajes se procesan con OpenAI.
7. Apagar la demostración (`JLPRIME_DEMO`) cuando ya no haga falta.
8. Refresco de sesión sin margen: si se pierde esa respuesta en una red móvil, hay que volver a entrar.
9. `/leads` entrega los 500 más recientes; falta paginar.
10. Lo marcado Pendiente o Parcial en `REGLAS-NEGOCIO.md`.
