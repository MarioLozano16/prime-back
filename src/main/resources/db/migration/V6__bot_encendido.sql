-- Dirección pidió encender el bot (22 dic 2026), solo en el número de prueba de Meta. Se apaga en Ajustes.
update ajuste set valor = 'si' where clave = 'bot_activo';
insert into auditoria(quien, accion, objeto, detalle, en) values ('sistema', 'AJUSTE', 'bot_activo', 'Encendido a petición de Dirección para la prueba privada', now());
