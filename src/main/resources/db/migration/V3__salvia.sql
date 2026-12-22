-- Datos que pide el diseño Salvia: medidas y foto de cada propiedad, y saludo editable del agente.
alter table propiedad add column recamaras int check (recamaras between 0 and 99), add column banos numeric(4,1) check (banos between 0 and 99),
  add column superficie_m2 numeric(12,2) check (superficie_m2 > 0), add column foto_url text;
create index mensaje_lead on mensaje(lead_id, id);
insert into ajuste values ('saludo','-','Saludo del primer mensaje; un guion deja el saludo normal');
