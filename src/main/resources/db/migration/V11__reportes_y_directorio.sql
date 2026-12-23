-- Reportes a dirección por WhatsApp: qué cubren, qué casos los sustentan y si se entregaron.
alter table reporte add cobertura text, add nota text, add casos jsonb not null default '[]';
alter table salida add reporte_id bigint references reporte(id);
alter table salida drop constraint salida_para_check;
alter table salida add constraint salida_para_check check (para in ('CLIENTE','ASESOR','DIRECCION'));
create unique index salida_reporte on salida(reporte_id, telefono) where reporte_id is not null;
insert into ajuste values ('reportes_telefonos','-','WhatsApp de Dirección que recibe los reportes de las 9:00 y 20:30, a 10 dígitos y separados por comas; un guion si no hay. En el piloto solo salen al número autorizado');
-- Directorio de la oficina: de dónde viene cada persona y cuándo se leyó.
alter table asesor add puesto text, add leido_en timestamptz;
