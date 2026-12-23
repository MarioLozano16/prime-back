-- Messenger, Instagram y formularios de anuncios de Meta. El identificador de una red no es un teléfono.
alter table cliente add facebook_id text unique, add instagram_id text unique, add ultimo_canal text not null default 'WHATSAPP' check (ultimo_canal in ('WHATSAPP','FACEBOOK','INSTAGRAM'));
alter table salida add canal text not null default 'WHATSAPP' check (canal in ('WHATSAPP','FACEBOOK','INSTAGRAM'));
-- Lo que hay que leer en Meta puede fallar un rato: se vuelve a intentar más tarde.
alter table entrada add no_antes timestamptz;
