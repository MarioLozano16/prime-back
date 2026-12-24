# Pendientes

1. Probar `gpt-6.2-sol` real desde Pruebas y el Centro de Inteligencia, con una cuenta propia.
2. Borrar `JLPRIME_BOOTSTRAP_TOKEN` de Render cuando Dirección lo autorice; poner en Ajustes el WhatsApp del dispositivo de guardia (`guardia_telefono`) y después encender a los asesores que reciben.
4. Clientes de 21Online: se traen con «Exportar CSV» del Pipeline (todo el tiempo) y Equipo › Importar de 21Online; se puede repetir sin duplicar. Automático solo con la «API Externa» (ver `21ONLINE.md`).
5. Poner el teléfono de dirección (`reportes_telefonos`). Las propiedades activas que no están en la plataforma anterior y necesitan fotos a mano: la lista sale en Ajustes › Integraciones.
5b. Plantillas: la app da de alta sola las que falten en la cuenta del bot; Meta las aprueba. Nunca se configura aquí la cuenta institucional.
5c. Messenger, Instagram, formularios y comentarios: programados y probados con eventos ficticios (`RedesTest`). Falta conectar la página: `META_PAGINA_ID`, `META_PAGINA_TOKEN`, `META_INSTAGRAM_ID`, permisos de Meta y suscribir `messages`, `messaging_postbacks`, `leadgen` y `feed`. `REDES_RESPONDE` se queda en `false` mientras otro sistema conteste.
5d. Escritura en 21Online; vigilancia externa que consulte `/actuator/health/operacion`.
6. Aviso de privacidad: el piloto institucional lo manda en el primer mensaje; el número propio del bot no lo manda desde el 23-dic-2026. Dirección decide si se repone ahí. Debe decir que los mensajes se procesan con OpenAI.
6b. Piloto en el número institucional: ver `PILOTO-ZERNIO.md`. Falta comprobar en real el aviso a la asesora en 21Online, la pausa cuando ella conteste y la llegada de fotos y PDF. La canalización automática espera la «API Externa» de 21Online (solicitud #1010). Dirección debe confirmar cada cuántos minutos rota la guardia (hoy 10).
7. Apagar la demostración (`JLPRIME_DEMO`) cuando ya no haga falta.
8. Refresco de sesión sin margen: si se pierde esa respuesta en una red móvil, hay que volver a entrar.
9. `/leads?todos=true` entrega hasta 5,000; falta paginar.
10. Lo marcado Pendiente o Parcial en `REGLAS-NEGOCIO.md`.
