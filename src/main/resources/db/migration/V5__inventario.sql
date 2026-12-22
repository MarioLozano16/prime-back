-- Identificador de la propiedad en 21Online: con él se actualiza sin duplicar.
alter table propiedad add column origen_id text unique;
