-- El identificador del asesor en 21Online: con él se reconoce al captador y a quien ya atiende a un cliente, no por nombre.
alter table asesor add externo_id text unique;
