-- Los prospectos que ya existían en 21Online: su identificador evita cargarlos dos veces y permite revertir el lote.
alter table lead add externo_id text unique, add asesor_externo text, add seguimiento_en timestamptz, add importado_en timestamptz;
