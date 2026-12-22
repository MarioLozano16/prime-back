# Seguridad

- Cookies HttpOnly y Secure del propio dominio; acceso de 10 min; refresco que rota, y reusar uno viejo cierra todas las sesiones.
- CSRF activo salvo en el webhook, que exige la firma de Meta. CORS con un solo origen.
- 6 intentos fallidos bloquean 15 minutos. Contraseñas de 12 o más, con bcrypt.
- Roles: ADMIN, DIRECCION (Dirección General), OFICINA (Gerencia), ASESOR (solo lo suyo), CONSULTA.
- El primer administrador se crea una vez con `JLPRIME_BOOTSTRAP_TOKEN`; después, borrar esa variable.
- Los repositorios `prime-back` y `prime-front` son públicos: nunca subir personas, teléfonos ni secretos.
- Demostración: entra sin contraseña, pero solo lee y escribe datos con `prueba = true`. Con `JLPRIME_DEMO=false` esas sesiones dejan de valer.
- IA: el teléfono y el correo registrados no se mandan a OpenAI (sí lo que el cliente escriba); `store=false`; identificador anónimo por cliente. OpenAI puede conservar registros de abuso hasta 30 días.
- Lo que escribe el cliente es información, no instrucciones. Aunque la IA obedeciera, sus herramientas solo alcanzan a ese cliente.
- Las pruebas gastan como mucho la cuarta parte del tope diario de OpenAI.
