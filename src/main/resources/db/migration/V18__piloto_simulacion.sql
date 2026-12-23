-- Reparto simulado y comandos privados del piloto. Solo tablas del piloto.
alter table piloto_caso add column escenario text not null default 'REAL' check (escenario in ('REAL','NUEVO','EXISTENTE')), add column protegido_id bigint references asesor(id);
alter table piloto_mensaje drop constraint piloto_mensaje_autor_check, add constraint piloto_mensaje_autor_check check (autor in ('CLIENTE','BOT','PERSONA','SISTEMA','COMANDO','DIAGNOSTICO'));
alter table piloto_envio drop constraint piloto_envio_tipo_check, add constraint piloto_envio_tipo_check check (tipo in ('TEXTO','FICHA','IMAGEN','DIAGNOSTICO'));
