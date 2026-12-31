-- A quien se le relevó también recibió ese cliente: cuenta para su tope y para la rotación del día.
create table piloto_relevo (
  id bigserial primary key, caso_id bigint not null references piloto_caso(id) on delete cascade, asesor_id bigint not null references asesor(id), motivo text, turno_en timestamptz);
create index piloto_relevo_asesor on piloto_relevo (asesor_id, turno_en);
