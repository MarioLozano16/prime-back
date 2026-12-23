-- Alertas urgentes a dirección por WhatsApp: lo anterior a este cambio no se manda.
alter table alerta add avisada_en timestamptz;
update alerta set avisada_en = en;
create index alerta_por_avisar on alerta(id) where urgente and not resuelta and avisada_en is null;
-- Quién atiende ya a cada cliente en 21Online: se consulta antes de repartir, para no asignarlo dos veces.
create table cartera (telefono text primary key, asesor_id bigint not null references asesor(id), leido_en timestamptz not null);
