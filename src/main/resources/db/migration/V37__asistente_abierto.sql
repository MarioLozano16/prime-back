-- El asistente comercial puede atender a todos los clientes del número institucional, no solo al teléfono de prueba. Nace como estaba: solo el de prueba.
alter table piloto_control add column alcance text not null default 'PILOTO' check (alcance in ('PILOTO','TODOS')), add column abierto_desde timestamptz, add column cambios_desde text;
alter table piloto_caso add column por_leer boolean not null default false, add column visto text, add column devuelta_en timestamptz;
create index piloto_caso_por_leer on piloto_caso (id) where por_leer;
