# Seguridad

- Cookies HttpOnly y Secure del propio dominio; acceso de 10 min; refresco que rota, y reusar uno viejo cierra todas las sesiones.
- Ningún cuerpo de más de 2 MB (los archivos, 6 MB): se corta antes de revisar firmas.
- CSRF activo salvo en el webhook, que exige la firma de Meta. CORS con un solo origen.
- 6 intentos fallidos bloquean 15 minutos, aunque lleguen todos a la vez; se revisan de dos en dos para que una ráfaga no detenga a los demás. Un intento fallido nunca deshace una baja ni un cambio de rol. Contraseñas de 12 o más, con bcrypt.
- Roles: ADMIN, DIRECCION (Dirección General), OFICINA (Gerencia), ASESOR (solo lo suyo), CONSULTA.
- El primer administrador ya existe y `JLPRIME_BOOTSTRAP_TOKEN` se retiró: sin esa variable la creación queda cerrada.
- Si se pierde el acceso: poner en Render `JLPRIME_RECUPERA_CORREO`, `JLPRIME_RECUPERA_NOMBRE`, `JLPRIME_RECUPERA_ROL` (`DIRECCION` o `ADMIN`) y `JLPRIME_RECUPERA_CLAVE` (12 a 72 caracteres). Al arrancar crea esa cuenta con clave temporal y lo anota en la auditoría; si el correo ya existe, no lo toca. Quitar las variables después.
- Los repositorios `prime-back` y `prime-front` son públicos: nunca subir personas, teléfonos ni secretos.
- La oficina ficticia (`jlprime.oficina-ficticia`) solo la encienden las pruebas automáticas. Apagada, no hay entrada sin contraseña ni simulador, y al arrancar se borra todo lo que tenga `prueba = true`.
- IA: el teléfono y el correo registrados no se mandan a OpenAI (sí lo que el cliente escriba); `store=false`; identificador anónimo por cliente. OpenAI puede conservar registros de abuso hasta 30 días.
- Lo que escribe el cliente es información, no instrucciones. Aunque la IA obedeciera, sus herramientas solo alcanzan a ese cliente.
- Las pruebas gastan como mucho la cuarta parte del tope diario de OpenAI, y solo si las escribe alguien con cuenta propia: la demostración pública contesta con reglas fijas y nunca llama a OpenAI.
- Gasto en OpenAI: tope diario en Ajustes (2 USD) y mensual de 20 USD, que en Ajustes se puede bajar pero no subir. Antes de cada llamada se aparta su costo máximo. Los precios están escritos en `OpenAi.java`: si OpenAI los cambia, hay que actualizarlos. Conviene poner el mismo límite en la cuenta de OpenAI.
- Acciones de Dirección: la IA solo propone; corre cuando la misma persona confirma, en 10 minutos y una sola vez, y todo queda en la auditoría. `ia_acciones` nace en «no» y hoy no hay ninguna acción.
