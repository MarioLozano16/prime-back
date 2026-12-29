-- Qué tan seguro es que pidió esa propiedad. ALTA: la nombró. MEDIA: solo una coincide con lo que describió. BAJA: coinciden varias o no se sabe cuál.
-- «clave» solo se llena con ALTA; lo demás queda como sugerencia para que la confirme una persona. Sigue sin guardarse el mensaje.
alter table zernio_evento add confianza text check (confianza in ('ALTA','MEDIA','BAJA')), add candidatas text[];
