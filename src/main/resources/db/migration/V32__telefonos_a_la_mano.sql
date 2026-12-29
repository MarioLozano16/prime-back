-- Sacar los teléfonos del registro en cada consulta era lo más lento del tablero de Dirección. Se guardan ya calculados y se actualizan solos.
-- Si algún día cambia telefonos21, hay que volver a crear esta columna.
alter table espejo21 add column telefonos text[] generated always as (telefonos21(datos)) stored;
