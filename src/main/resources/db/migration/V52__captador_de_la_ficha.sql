-- La API de 21Online no dice quién captó si esa persona no está publicada en internet. Aquí queda lo que alguien leyó en la ficha.
create table captador_ficha (propiedad_id bigint primary key references propiedad(id) on delete cascade, asesor_id bigint not null references asesor(id) on delete cascade, de text not null, en timestamptz not null default now());
