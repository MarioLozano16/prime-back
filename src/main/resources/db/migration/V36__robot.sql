-- El robot que corregiría asignaciones. Nace sin poder escribir: observa si la comparación ya estaba encendida y, si no, queda apagado.
insert into asignacion_control
  select 'modo', case valor when 'si' then 'SUPERVISION' else 'DESACTIVADO' end, 'Qué puede hacer el robot' from asignacion_control where clave = 'sombra';
insert into asignacion_control values
  ('pausa', 'no', 'El robot deja de corregir; la comparación sigue'),
  ('autorizacion', '-', 'El documento con el que 21Online autorizó al robot. Un guion: no hay');
-- La fila se queda para poder volver a la versión anterior.
update asignacion_control set valor = 'no', nota = 'Ya no se usa: lo decide «modo»' where clave = 'ejecucion';
