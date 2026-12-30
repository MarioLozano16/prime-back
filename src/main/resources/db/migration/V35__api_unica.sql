-- La API oficial de 21Online es la única fuente externa. Todo es aditivo: no se borra ninguna tabla, columna ni dato.

-- El cupo se aparta antes de cada consulta, también entre dos copias de Salvia. Una sola fila: quien la bloquea, cuenta.
create table c21_cupo (id boolean primary key default true check (id), minuto timestamptz, van int not null default 0, pausa_hasta timestamptz, pausa_motivo text);
insert into c21_cupo default values;
-- El detalle de c21_consumo. PASE (la credencial) se cuenta aparte: no se sabe si 21Online la descuenta.
create table c21_consumo_detalle (dia date not null, recurso text not null, lecturas int not null default 0, fallidas int not null default 0, reintentos int not null default 0, primary key (dia, recurso));

-- Quién está leyendo cada cosa y qué trajo la última lectura.
alter table espejo21_estado add ocupado_hasta timestamptz, add nuevos int, add cambiados int, add iguales int, add retirados int, add rechazados int;

-- De dónde salió «el precio no se publica». 21Online ya no lo informa: lo que no se sabe no se le dice a un cliente hasta que alguien lo confirme.
alter table propiedad add precio_oculto_de text not null default 'PERSONA' check (precio_oculto_de in ('PERSONA','API_ANTERIOR','SIN_DATO'));
update propiedad p set precio_oculto_de = 'API_ANTERIOR' where not prueba and origen_id is not null and exists (select 1 from foto f where f.propiedad_id = p.id and f.origen like 'https://%.21online.lat/%');
update propiedad set precio_oculto_de = 'SIN_DATO', precio_oculto = true where not prueba and origen_id is not null and precio_oculto_de = 'PERSONA';

-- Las fotos que se sustituyen por las oficiales se guardan, pero ya no se enseñan.
alter table foto add retirada_en timestamptz;

-- Calidad: por qué pasa cada caso, de quién es y cuándo se miró por última vez.
alter table calidad_incidencia add causa text, add asesora text, add comprobada_en timestamptz;
create index calidad_incidencia_causa on calidad_incidencia (causa);

-- Ver un cambio de responsable no prueba que lo hiciera una persona.
alter table asignacion drop constraint asignacion_estado_check;
update asignacion set estado = 'CAMBIO_RESPONSABLE_DETECTADO' where estado = 'CAMBIO_MANUAL';
alter table asignacion add constraint asignacion_estado_check check (estado in (
  'INFORMACION_INSUFICIENTE','ASIGNACION_CORRECTA','EJECUCION_NO_DISPONIBLE','PENDIENTE_EJECUCION','ASIGNANDO','VERIFICANDO','RESPONSABLE_CONFIRMADO','CAMBIO_RESPONSABLE_DETECTADO','CAMBIO_MANUAL_CONFIRMADO','CAMBIO_MANUAL','REQUIERE_REVISION','ERROR_DEFINITIVO','CANCELADO'));      -- CAMBIO_MANUAL ya no se usa: se admite para poder volver a la versión anterior
-- contexto: guardias, ausencias, captadora, propiedad y reglas con las que se decidió. decision_original no se vuelve a escribir. justo: además de poder, le tocaba.
alter table asignacion add contexto text, add decision_original jsonb, add acerto_original boolean, add justo boolean, add turno date;
update asignacion set decision_original = decision, acerto_original = acerto;
