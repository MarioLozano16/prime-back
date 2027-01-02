-- Cómo se ve la televisión de la oficina: tema, mensajes, festividades y eventos. Un solo documento; quién lo cambió queda en la auditoría.
create table tv_ambiente (id int primary key default 1 check (id = 1), datos jsonb, version int not null default 0, quien text, en timestamptz);
insert into tv_ambiente default values;
