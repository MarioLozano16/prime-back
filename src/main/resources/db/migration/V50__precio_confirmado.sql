-- Un precio arriba del tope de seguridad entra al inventario solo si Dirección confirmó ese precio exacto. Si cambia, se vuelve a confirmar.
create table precio_confirmado (llave text primary key, precio numeric not null, quien text not null, en timestamptz not null);
