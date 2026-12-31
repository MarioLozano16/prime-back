-- La agenda de Comercialización en Google. GOOGLE: lo que otra persona anotó ahí y ocupa a un asesor.
alter table cita21 drop constraint cita21_de_check, add constraint cita21_de_check check (de in ('ENLACE','AGENDA','GOOGLE'));
-- Lo que Salvia copió a ese calendario. La llave hace el identificador del evento: repetir una copia no lo duplica.
create table google_cita (
  llave text primary key, asesor_id bigint not null references asesor(id) on delete cascade, inicio timestamptz not null, huella text not null, copiada_en timestamptz not null);
create table google_estado (
  id int primary key default 1 check (id = 1), leida_en timestamptz, copiada_en timestamptz, sin_asesor int not null default 0, error text, desde timestamptz);
insert into google_estado default values;
-- Una persona puede tener dos turnos el mismo día, por ejemplo mañana y tarde. Que no se encimen lo revisa Salvia al capturarlos.
alter table guardia drop constraint guardia_asesor_id_fecha_key, add constraint guardia_asesor_id_fecha_inicio_key unique (asesor_id, fecha, inicio);
-- El aviso de que el cliente escribió y la persona que lo atiende no le ha contestado.
alter table piloto_caso add olvido_id bigint references alerta(id) on delete set null;
