# 21Online: qué se puede obtener hoy

Revisado el 22 de diciembre de 2026 con la sesión de Dirección abierta en Chrome, solo lectura. **No hay conexión entre 21Online y este sistema.**

## Hoy, a mano y con una persona dentro de su sesión

| Información | Cómo | Comprobado |
|---|---|---|
| Inventario | Propiedades › Descargar inventario › básico (Excel) | Sí: 402 propiedades desde enero de 2025, 121 activas |
| Guardias | Calendario de Guardias, día por día | Sí, se ven; no se encontró descarga |
| Asesores | Directorio de usuarios | Sí, se ve; no se encontró descarga |
| Leads y bandeja | CRM y Bandeja Omnicanal | Sí, se ven; no se extrajeron |
| Reglas de asignación | Asignación de leads | Sí, se ven |

Columnas del inventario básico: ID, clave, fechas de alta y publicación, estado, operación, exclusividad, tipo, subtipo, dirección, precio, moneda, m² de construcción y terreno, recámaras, baños, medios baños, estacionamientos y asesor.
No trae número MLS (viene vacío), fotos, descripción, enlace de la ficha, propietario ni comisión. Hay claves repetidas: el identificador único es el ID.

El archivo es de uso interno: incluye direcciones y precios que pueden estar ocultos en portales. No se sube a los repositorios, y antes de que el bot lo use Dirección debe decidir qué se puede decir a un cliente.

### Importar ese archivo

`POST /propiedades/importacion` muestra qué cambiaría sin escribir; `/aplicar` solo hace lo que se revisó. Solo ADMIN y DIRECCION con cuenta propia; la demostración no puede.
- Se actualiza por ID. Lo que no viene en el archivo no se toca, y un título, foto o enlace puesto a mano se respeta.
- Entran las activas, apartadas y pendientes; las demás solo si ya estaban, para dejar de ofrecerlas.
- Se detienen: ID o clave repetidos, sin precio u operación, y precios fuera de lo normal (venta de 100 mil a 300 millones, renta de mil a un millón).
- Se avisa de posibles duplicados por dirección. La calle y el número no se guardan, ni el archivo.

## Entrada de leads

En Integraciones existe «Fuentes de leads», con una dirección y una clave propias para **mandar** leads a 21Online. No sirve para leer. No se ha usado.

## Lo que requiere la API Externa oficial

- Leer inventario, leads, asesores y guardias de forma automática y continua.
- Actualizar leads o etapas en 21Online desde este sistema.
- Mantener los dos sistemas sincronizados sin una persona conectada.

La API interna de la página (`api.21online.lat`) responde 401 sin sesión. No se usa la sesión de una persona como si fuera una conexión: vence en 24 horas y no es un acceso autorizado para sistemas.
La API Externa la activa 21Online nacional por ticket. El ticket no se ha enviado y no se ha visto su documentación, así que sus alcances exactos están por confirmar.
