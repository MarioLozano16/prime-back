-- Solo lo que alguien ya revisó. Las sugerencias se calculan al consultarlas; «huella» es el precio y lo que pedía el cliente ese día: si cambian, vuelve a quedar por revisar.
create table coincidencia (
  lead_id bigint not null references lead(id) on delete cascade, propiedad_id bigint not null references propiedad(id) on delete cascade,
  estado text not null check (estado in ('REVISADA','DESCARTADA')), huella text not null, quien text not null, en timestamptz not null, primary key (lead_id, propiedad_id));
create index coincidencia_propiedad on coincidencia(propiedad_id);
create index propiedad_historia_propiedad on propiedad_historia(propiedad_id, id);
