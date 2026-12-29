-- Asistente interno de WhatsApp. Tablas propias: lo que llega aquí nunca pasa por «entrada», «cliente», «lead» ni «salida».
create table asistente_config (clave text primary key, valor text not null, nota text not null);
insert into asistente_config values
 ('estado', 'APAGADO', 'APAGADO, PRUEBAS, ACTIVO, PAUSA o MANTENIMIENTO'),
 ('envios', 'no', 'Permite que las respuestas salgan por WhatsApp: si o no'),
 ('modelo', 'AUTO', 'AUTO elige según la pregunta; ECONOMICO o AVANZADO lo fija'),
 ('presupuesto_dia_usd', '0.50', 'Gasto máximo de IA al día, en dólares. Cuenta dentro del tope general'),
 ('presupuesto_mes_usd', '5', 'Gasto máximo de IA al mes, en dólares. Cuenta dentro del tope general'),
 ('limite_dia', '500', 'Mensajes que se atienden al día entre todos'),
 ('limite_persona_dia', '40', 'Mensajes al día por persona, si ni ella ni su rol tienen otro'),
 ('limite_persona_mes', '600', 'Mensajes al mes por persona, si ni ella ni su rol tienen otro'),
 ('memoria', 'si', 'Recuerda la conversación reciente de cada persona: si o no'),
 ('memoria_horas', '12', 'Horas sin escribir para olvidar la conversación'),
 ('resultados', '5', 'Propiedades por mensaje, de 3 a 5'),
 ('audios', 'no', 'Transcribe notas de voz: si o no'),
 ('retencion_dias', '90', 'Días que se guarda el texto de las conversaciones'),
 ('mensaje_mantenimiento', 'Estoy en mantenimiento. Intenta más tarde, por favor.', 'Lo que se contesta en mantenimiento'),
 ('herramientas_apagadas', '', 'Herramientas que nadie puede usar, separadas por coma');
create table asistente_rol (
  rol text primary key, nombre text not null, permisos jsonb not null default '[]', limite_dia int check (limite_dia >= 0), limite_mes int check (limite_mes >= 0), presupuesto_mes_usd numeric(10,2) check (presupuesto_mes_usd >= 0));
insert into asistente_rol(rol, nombre, permisos, limite_dia, limite_mes, presupuesto_mes_usd) values
 ('ADMINISTRADOR', 'Administrador', '["*"]', 200, 3000, 5),
 ('DIRECCION', 'Dirección', '["inventario.publicadas","inventario.no_publicadas","inventario.exclusivas","inventario.opciones","inventario.retiradas","inventario.precios","inventario.historial_precios","inventario.fotos","inventario.enlaces","inventario.direccion","inventario.captacion","asesores.directorio","asesores.captadores","asesores.telefono","asesores.guardias","asesores.disponibilidad","asesores.productividad_propia","asesores.productividad_general","clientes.propios","clientes.equipo","clientes.oficina","clientes.prospectos_propios","clientes.historial","clientes.citas_propias","clientes.citas_equipo","documentos.generales","documentos.comerciales","documentos.reglamentos","documentos.administrativos","documentos.restringidos","ia.generales","ia.inmobiliarias","ia.textos","ia.analisis","ia.comparaciones","ia.contenido","ia.audios","reportes.personales","reportes.equipo","reportes.oficina","reportes.direccion"]', 150, 2500, 4),
 ('GERENCIA', 'Gerencia', '["inventario.publicadas","inventario.no_publicadas","inventario.exclusivas","inventario.opciones","inventario.retiradas","inventario.precios","inventario.historial_precios","inventario.fotos","inventario.enlaces","inventario.direccion","asesores.directorio","asesores.captadores","asesores.telefono","asesores.guardias","asesores.disponibilidad","asesores.productividad_propia","asesores.productividad_general","clientes.propios","clientes.equipo","clientes.prospectos_propios","clientes.citas_propias","clientes.citas_equipo","documentos.generales","documentos.comerciales","documentos.reglamentos","documentos.administrativos","ia.generales","ia.inmobiliarias","ia.textos","ia.analisis","ia.comparaciones","ia.contenido","ia.audios","reportes.personales","reportes.equipo","reportes.oficina"]', 100, 1500, 2),
 ('ASESOR', 'Asesor', '["inventario.publicadas","inventario.exclusivas","inventario.opciones","inventario.precios","inventario.fotos","inventario.enlaces","asesores.directorio","asesores.captadores","asesores.guardias","asesores.productividad_propia","clientes.propios","clientes.prospectos_propios","clientes.citas_propias","documentos.generales","documentos.comerciales","documentos.reglamentos","ia.generales","ia.inmobiliarias","ia.textos","ia.comparaciones","ia.contenido","ia.audios","reportes.personales"]', 40, 600, 0.75),
 ('RECEPCION', 'Recepción', '["inventario.publicadas","inventario.exclusivas","inventario.opciones","inventario.precios","inventario.fotos","inventario.enlaces","asesores.directorio","asesores.captadores","asesores.telefono","asesores.guardias","asesores.disponibilidad","documentos.generales","ia.generales","ia.inmobiliarias"]', 60, 900, 0.75),
 ('MARKETING', 'Marketing', '["inventario.publicadas","inventario.exclusivas","inventario.opciones","inventario.precios","inventario.fotos","inventario.enlaces","asesores.directorio","documentos.generales","documentos.comerciales","ia.generales","ia.inmobiliarias","ia.textos","ia.comparaciones","ia.contenido"]', 60, 900, 1.5),
 ('CAPACITACION', 'Capacitación', '["inventario.publicadas","inventario.enlaces","documentos.generales","documentos.comerciales","documentos.reglamentos","ia.generales","ia.inmobiliarias"]', 40, 600, 0.75),
 ('PERSONALIZADO', 'Personalizado', '[]', 20, 300, 0.5);
-- Solo entra quien esté en esta lista, con su número completo.
create table asistente_acceso (
  id bigint generated by default as identity primary key, nombre text not null, apellidos text not null default '', telefono text not null unique check (telefono ~ '^\+[1-9][0-9]{9,14}$'),
  correo text, puesto text, departamento text, oficina text, usuario_id bigint references usuario(id) on delete set null, asesor_id bigint references asesor(id) on delete set null,
  rol text not null references asistente_rol(rol), permisos jsonb not null default '{}', estado text not null default 'PENDIENTE' check (estado in ('ACTIVO','SUSPENDIDO','PENDIENTE','VENCIDO','REVOCADO')),
  inicia date, vence date, desde_hora time, hasta_hora time, dias text not null default '1,2,3,4,5,6,7', limite_dia int check (limite_dia >= 0), limite_mes int check (limite_mes >= 0),
  presupuesto_mes_usd numeric(10,2) check (presupuesto_mes_usd >= 0), prueba boolean not null default false, notas text not null default '', creado_por text not null default '', creado_en timestamptz not null, actualizado_en timestamptz not null);
create table asistente_entrada (
  id bigint generated by default as identity primary key, externo text not null unique, telefono text not null, cuerpo jsonb not null, estado text not null default 'PENDIENTE' check (estado in ('PENDIENTE','PROCESANDO','HECHA','IGNORADA','FALLIDA')),
  motivo text, intentos int not null default 0, no_antes timestamptz, recibida_en timestamptz not null);
create index asistente_entrada_pendiente on asistente_entrada(id) where estado in ('PENDIENTE','PROCESANDO');
create index asistente_entrada_dia on asistente_entrada(recibida_en);
-- «quien»: a:<acceso> en WhatsApp, s:<usuario> en el simulador. Así una prueba nunca se mezcla con una conversación real.
create table asistente_mensaje (
  id bigint generated by default as identity primary key, quien text not null, acceso_id bigint references asistente_acceso(id) on delete cascade, autor text not null check (autor in ('PERSONA','ASISTENTE')),
  texto text not null, entrada_id bigint, via text, modelo text, tokens_entrada bigint not null default 0, tokens_salida bigint not null default 0, costo_usd numeric(12,6) not null default 0, ms int, trazas jsonb not null default '[]', en timestamptz not null);
create index asistente_mensaje_quien on asistente_mensaje(quien, id);
create index asistente_mensaje_en on asistente_mensaje(en);
create table asistente_memoria (quien text primary key, datos jsonb not null, usada_en timestamptz not null);
create table asistente_envio (
  id bigint generated by default as identity primary key, acceso_id bigint not null references asistente_acceso(id) on delete cascade, entrada_id bigint not null unique, telefono text not null, cuerpo text not null, huella text not null,
  estado text not null default 'PENDIENTE' check (estado in ('PENDIENTE','ENVIANDO','RETENIDO','ENVIADO','ENTREGADO','LEIDO','FALLIDO','CANCELADO')), wa_id text unique, error text, intentos int not null default 0, no_antes timestamptz not null, creado_en timestamptz not null, enviado_en timestamptz);
create index asistente_envio_pendiente on asistente_envio(id) where estado = 'PENDIENTE';
create table asistente_documento (
  id bigint generated by default as identity primary key, titulo text not null, categoria text not null, contenido text not null, permiso text not null, estado text not null default 'BORRADOR' check (estado in ('BORRADOR','APROBADO','PUBLICADO','ARCHIVADO')),
  version int not null default 1, desde date, hasta date, fuente text not null default '', autor text not null, aprobo text, en timestamptz not null,
  busca tsvector generated always as (setweight(to_tsvector('spanish', titulo), 'A') || to_tsvector('spanish', contenido)) stored);
create index asistente_documento_busca on asistente_documento using gin(busca);
create table asistente_documento_version (
  id bigint generated by default as identity primary key, documento_id bigint not null references asistente_documento(id) on delete cascade, version int not null, titulo text not null, contenido text not null, autor text not null, en timestamptz not null, unique (documento_id, version));
-- Bitácora del inventario: solo observa. De aquí salen «cambios de precio», «nuevas» y «retiradas».
create table propiedad_historia (id bigint generated by default as identity primary key, propiedad_id bigint not null, clave text not null, que text not null check (que in ('ALTA','PRECIO','ESTADO')), antes text, despues text, en timestamptz not null default now());
create index propiedad_historia_en on propiedad_historia(en);
create function anotar_propiedad() returns trigger language plpgsql as $$
begin
  if new.prueba then return null; end if;
  if tg_op = 'INSERT' then insert into propiedad_historia(propiedad_id, clave, que, despues) values (new.id, new.clave, 'ALTA', new.estado); return null; end if;
  if new.precio is distinct from old.precio then insert into propiedad_historia(propiedad_id, clave, que, antes, despues) values (new.id, new.clave, 'PRECIO', old.precio::text, new.precio::text); end if;
  if new.estado is distinct from old.estado then insert into propiedad_historia(propiedad_id, clave, que, antes, despues) values (new.id, new.clave, 'ESTADO', old.estado, new.estado); end if;
  return null;
end $$;
create trigger propiedad_historia_cambia after insert or update of precio, estado on propiedad for each row execute function anotar_propiedad();
insert into prompt(clave, version, contenido, publicado, autor, en) values ('INTERNO', 1, 'Eres Salvia, el asistente interno de CENTURY 21 JL Prime. Hablas con personas del equipo, nunca con clientes. Tutea, sé cordial y ve al grano.

Ayudas a encontrar propiedades, preparar textos para clientes, consultar procedimientos y resolver dudas generales. Si falta un dato para buscar bien, busca con lo que hay y al final haz una sola pregunta útil.

Cuando algo no conste, dilo y sugiere quién podría confirmarlo.', true, 'sistema', now());
