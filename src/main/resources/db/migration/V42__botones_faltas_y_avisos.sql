-- El asesor contesta la ficha con un botón, y las faltas se ligan al prospecto institucional. Las de siempre siguen ligadas a su lead.
alter table piloto_canalizacion add aceptado_en timestamptz, add no_puede_en timestamptz, add recordatorios int not null default 0;
alter table aviso_asesor drop constraint aviso_asesor_tipo_check, add constraint aviso_asesor_tipo_check check (tipo in ('ASIGNACION','REASIGNACION','ACTUALIZACION','PARCIAL','COORDINAR'));
alter table falta alter lead_id drop not null, add caso_id bigint references piloto_caso(id), add evidencia text, add constraint falta_de_quien check (lead_id is not null or caso_id is not null);
insert into ajuste(clave, valor, nota) values
 ('faltas_institucionales', 'no', 'Faltas en los prospectos del WhatsApp de la oficina. En no: solo se anotan en los movimientos y no pausan a nadie'),
 ('seleccion_dias', '7', 'Días que abre la página con las propiedades que se le mandan al cliente'),
 ('direccion_inversion', '-', 'Quiénes de Dirección atienden a inversionistas, para las alertas. Un guion: solo dice Dirección'),
 ('direccion_quejas', '-', 'Quién de Dirección atiende quejas y a quien pide a gerencia, para las alertas. Un guion: solo dice Dirección');
