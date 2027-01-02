-- El nombre de un anuncio lo escribe una persona y puede equivocarse. Solo es prueba que 21Online la haya ligado sola a esa propiedad.
alter table propiedad_clave add column verificada_en timestamptz;
