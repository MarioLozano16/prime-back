-- De qué anuncio o portal llegó el cliente: solo lo que consta en el mensaje; nunca se adivina.
alter table lead add origen text, add origen_url text;
insert into ajuste values ('telefonos_equipo','-','Teléfonos del equipo que no son clientes, a 10 dígitos y separados por comas; un guion si no hay');
