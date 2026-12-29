-- Copia de lo que entrega la API Externa de 21Online, tal como llega. Solo lectura: nada de aquí regresa a 21Online.
create table espejo21 (
  tipo text not null check (tipo in ('Office','Member','Property','Client','Lead')), llave text not null, datos jsonb not null,
  modificado timestamptz, visto_en timestamptz not null, retirado_en timestamptz, primary key (tipo, llave));
