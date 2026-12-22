-- Fotos por WhatsApp, y propiedades cuyo precio no se publica.
alter table salida drop constraint salida_tipo_check;
alter table salida add constraint salida_tipo_check check (tipo in ('TEXTO','BOTONES','PLANTILLA','DOCUMENTO','IMAGEN'));
alter table propiedad add column precio_oculto boolean not null default false;
alter table sincronizacion drop constraint sincronizacion_fuente_check;
alter table sincronizacion add constraint sincronizacion_fuente_check check (fuente in ('EXCEL','API','SITIO','FOTOS'));
