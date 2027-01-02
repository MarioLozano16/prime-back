-- La falta se mide desde que la ficha llegó al teléfono, no desde que se encoló.
alter table salida add column entregada_en timestamptz;
-- El plazo para confirmar corre desde que se pidió el cambio, no desde que se ordenó.
alter table asignacion add column pedida_en timestamptz;
