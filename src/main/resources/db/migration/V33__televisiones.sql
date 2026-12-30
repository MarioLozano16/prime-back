-- Televisiones de la oficina: cada una con su propia llave (aquí solo la huella) y las solicitudes de vinculación, que duran minutos.
create table televisor (
  id uuid primary key, nombre text not null, ubicacion text not null default '',
  estado text not null default 'ACTIVA' check (estado in ('ACTIVA','SUSPENDIDA','REVOCADA')),
  huella text, huella_antes text, rotada_en timestamptz,
  autorizada_por text not null, autorizada_en timestamptz not null, revocada_en timestamptz,
  vista_en timestamptz, datos_en timestamptz, navegador text not null default '', pantalla text, sonido boolean, completa boolean, version text,
  orden text check (orden in ('ACTUALIZAR','RECARGAR')), orden_id uuid, orden_en timestamptz, orden_hecha_en timestamptz);
create table televisor_solicitud (
  id uuid primary key, codigo text not null unique, secreto text not null unique, navegador text not null default '',
  estado text not null default 'PENDIENTE' check (estado in ('PENDIENTE','APROBADA','RECHAZADA','CANCELADA')),
  creada_en timestamptz not null, vence_en timestamptz not null, televisor_id uuid references televisor on delete cascade);
create index televisor_solicitud_creada on televisor_solicitud(creada_en);
