-- El plazo corre desde que 21Online muestra al asesor que toca, no desde que Salvia lo eligió. Sin eso, turno_en va vacío.
alter table piloto_canalizacion add column etapa21 text, add column alerta_id bigint references alerta(id) on delete set null;
-- Los relevos anteriores se contaron sin comprobar la entrega: no valen como falta de respuesta y el caso vuelve a quien le tocaba.
update piloto_canalizacion set turno_en = null, avisos = 0, relevados = '{}' where estado = 'PENDIENTE_ASIGNACION';
-- Esas alertas culpaban a quien nunca tuvo al prospecto: se cierran, pero se conservan.
update alerta set resuelta = true where tipo = 'ASISTENTE_PLAZO' and not resuelta;
