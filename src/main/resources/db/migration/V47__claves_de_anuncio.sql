-- La misma propiedad tiene dos claves: la GI de los anuncios y la de la oficina. Los anuncios que traen las dos («GI-1889365 | 634312 | …») dicen cuál es cuál.
create table propiedad_clave (clave text primary key check (clave = lower(clave)), propiedad_id bigint not null references propiedad(id) on delete cascade, de text not null, en timestamptz not null default now());
create index propiedad_clave_de on propiedad_clave (propiedad_id);
insert into propiedad_clave(clave, propiedad_id, de)
  select lower(m[1]), min(p.id), 'ANUNCIO' from zernio_evento z cross join lateral regexp_match(z.anuncio_nombre, '\m(GI-\d{5,9})\s*\|\s*(\d{6})\M') m join propiedad p on not p.prueba and split_part(p.clave, '--', 1) = m[2]
  where m is not null and not exists (select 1 from propiedad q where lower(q.clave) = lower(m[1])) group by lower(m[1]) having count(distinct p.id) = 1;
-- Lo que quedó sin determinar se vuelve a mirar una vez; lo que decidió una persona no se toca.
update asignacion set huella = null where estado = 'INFORMACION_INSUFICIENTE';
