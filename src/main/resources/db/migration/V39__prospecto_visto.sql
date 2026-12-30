-- Cuándo abrió su asesor el prospecto que le entregó el asistente. Vacío: todavía no lo ve.
alter table piloto_canalizacion add column visto_en timestamptz;
