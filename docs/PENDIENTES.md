# Pendientes

1. Probar `gpt-6.2-sol` real desde Pruebas y el Centro de Inteligencia, con una cuenta propia.
2. Borrar `JLPRIME_BOOTSTRAP_TOKEN` de Render cuando Dirección lo autorice; poner en Ajustes el WhatsApp del dispositivo de guardia (`guardia_telefono`) y después encender a los asesores que reciben.
4. Clientes de 21Online: se traen con «Exportar CSV» del Pipeline (todo el tiempo) y Equipo › Importar de 21Online; se puede repetir sin duplicar. Automático solo con la «API Externa» (ver `21ONLINE.md`).
5. El teléfono de Dirección se administra en Ajustes › Reglas del reparto (`reportes_telefonos`, a 10 dígitos, varios separados por comas); el actual es provisional. Las propiedades activas que no están en la plataforma anterior y necesitan fotos a mano: la lista sale en Ajustes › Integraciones.
5b. Plantillas: la app da de alta sola las que falten en la cuenta del bot; Meta las aprueba. Nunca se configura aquí la cuenta institucional.
5c. Messenger, Instagram, formularios y comentarios: programados y probados con eventos ficticios (`RedesTest`). Falta conectar la página: `META_PAGINA_ID`, `META_PAGINA_TOKEN`, `META_INSTAGRAM_ID`, permisos de Meta y suscribir `messages`, `messaging_postbacks`, `leadgen` y `feed`. `REDES_RESPONDE` se queda en `false` mientras otro sistema conteste. Mientras tanto `Canales` lee Instagram, Messenger y formularios por Zernio, sin contestar.
5d. Robot de 21Online: servidor propio listo (`ROBOT.md`). Falta iniciar su sesión con la cuenta que designe Dirección (último punto de esta lista), comprobar mover y cancelar citas, y abrir conversaciones de Instagram y Messenger para transferirlas. Enlaces de calendario de cada asesor: opcionales, con el robot se lee la agenda del equipo.
6. Aviso de privacidad: el piloto institucional lo manda en el primer mensaje; el número propio del bot no lo manda desde el 23-dic-2026. Dirección decide si se repone ahí. Debe decir que los mensajes se procesan con OpenAI.
6b. Asistente comercial: ver `PILOTO-ZERNIO.md`. La API oficial de 21Online no permite cambiar al asesor: cuando no coincide con quien toca, Dirección lo mueve en el Pipeline. Falta: que Dirección decida si las faltas cuentan (`faltas_institucionales`), y quién sin guardia entra al reparto. Citas, seguimiento y captaciones del número institucional solo se registran como solicitud: entran con tres días hábiles sin errores y autorización de Dirección.
7. Borrar de Render `JLPRIME_DEMO`: ya no se usa.
8. Refresco de sesión sin margen: si se pierde esa respuesta en una red móvil, hay que volver a entrar.
9. `/leads?todos=true` entrega hasta 5,000; falta paginar.
10. Lo marcado Pendiente o Parcial en `REGLAS-NEGOCIO.md`.

- **Robot sin entrar a 21Online (31-dic-2026):** está encendido y conectado a Salvia. Falta que Dirección recupere la cuenta, designe una solo para el robot y confirme la IP fija de Contabo. Después, ROBOT.md › Salida fija. Antes se muda a Vultr, Ciudad de México.
- **De la revisión contra los documentos del reparto y la atención (31-dic-2026):** falta decidir o autorizar el aviso al captador cuando llega a su tope (plantilla de Meta), el «Acepto» de los tres de Dirección para inversionistas, el primer WhatsApp a quien llena un formulario y si se leen las fotos. Sin programar: EasyBroker y Mercado Libre.
- **Google Calendar (31-dic-2026):** programado y probado con un Google simulado; apagado hasta tener credencial. Calendario confirmado: el de Comercialización. Falta que Dirección (1) cree en Google Cloud una cuenta de servicio con la API de Calendar, (2) le comparta ese calendario con permiso para «hacer cambios en eventos», (3) ponga en Render `GOOGLE_CALENDAR_CUENTA` (el archivo JSON completo) y `GOOGLE_CALENDAR_ID` (el correo del calendario), y (4) desconecte el Google de Mario en 21Online para no duplicar.
- `C21_ASSIGN_ENABLED` se queda apagada: ese camino no pasa por el control de asignaciones.
