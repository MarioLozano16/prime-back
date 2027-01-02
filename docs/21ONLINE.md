# 21Online: qué se puede obtener hoy

Revisado el 22 de diciembre de 2026 con la sesión de Dirección abierta en Chrome, solo lectura. La plataforma nueva no ofrece API; la anterior sí.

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
- Se detienen: ID o clave repetidos, sin precio u operación, y precios fuera de lo normal (venta de 100 mil a 300 millones, renta de mil a un millón). Si uno rebasa el tope y es correcto, Dirección lo marca «No es problema» en Calidad de datos: entra con ese precio exacto, y si cambia se vuelve a confirmar.
- Se avisa de posibles duplicados por dirección. La calle y el número no se guardan, ni el archivo.

## Entrada de leads

En Integraciones existe «Fuentes de leads», con una dirección y una clave propias para **mandar** leads a 21Online. No sirve para leer. No se ha usado.

## Acceso oficial a la API: qué se buscó

Revisado el 22 de diciembre de 2026 con la cuenta de Dirección (Broker / Director Local).
- **Integraciones y todo «Configuración y Sistema»**: no hay sección de API Externa, desarrolladores ni llaves. El catálogo ofrece 7 proveedores (OpenAI, Anthropic, Google Calendar, Outlook, MercadoLibre, Inmuebles24, Lamudi): todos conectan servicios *hacia* 21Online; ninguno entrega sus datos.
- **Manual oficial, «Quién ve qué»**: cada organización decide qué integraciones ofrece y puede habilitarlas a personas concretas; lo que no aparece se pide al administrador de la organización.
- **Plataforma anterior** (`plus.21onlinemx.com`): **sí ofrece API oficial**. Mi Perfil › API Keys › Generar Token Nuevo; documentación en `/api/docs`. Ver abajo.
- **Internet**: no se encontró documentación pública para desarrolladores.

En la plataforma nueva hay que pedir la llave. Canal: 21Online › ícono «?» › Reportar problema. El texto está en `TICKET-21ONLINE.md`; no se ha enviado.

La API interna de la página (`api.21online.lat`) responde 401 sin sesión. No se usa la sesión de una persona como si fuera una conexión.

## API de la plataforma anterior

Token JWT personal con vencimiento, en `Authorization`. Tiene los permisos de su dueño, también de escritura: este sistema solo hace GET.
Recursos: propiedades (con descripción y fotos), clientes, prospectos, seguimientos, embudos, usuarios y medios. Solo usamos propiedades.

Comparación del 22 de diciembre de 2026 (misma clave en ambas):

| | Anterior | Nueva |
|---|---|---|
| Activas | 241 | 121 |
| Activas en las dos | 104 | 104 |
| Solo activas ahí | 137: la nueva tiene 133 canceladas, 3 apartadas y 1 en borrador | 17, de ellas 14 capturadas ya en la nueva (`GI-`) |

Entre las 104, 6 tienen otro precio. El sitio público coincide con la nueva. Por eso **precio y estado salen de la nueva (Excel)** y de la API anterior **solo descripción y fotos** (`Anterior`), pidiendo únicamente las claves activas ya importadas.
El sitio público responde 403 a servidores: se respeta y solo se usan los enlaces de su mapa.

## Qué está listo de nuestro lado

| Pieza | Estado |
|---|---|
| Variables `C21_ENABLED`, `C21_API_BASE_URL`, `C21_API_KEY`, `C21_OFFICE_ID` | Falta solo `C21_API_KEY` |
| `Cliente21`: solo lectura, pausa entre consultas, respeta `Retry-After`, 3 intentos | Probado contra un servidor inventado |
| `Sincronizador`: cada 15 minutos, solo lo que cambió, por páginas; si falla no aplica nada y retoma | Probado con una fuente inventada |
| `Importador`: une por ID, sin duplicados, el mismo para Excel y API | Probado también con el Excel real, en local |
| `sincronizacion`: fecha, origen y resultado de cada actualización | Listo; se ve en Ajustes › Integraciones |
| `Fuente21`: precio y estado automáticos | **Falta**: necesita API de la plataforma nueva |
| `Anterior`: descripción y fotos | Probado con respuestas inventadas; falta probar con el token real |
| Leads, asesores, guardias y agenda de 21Online | **Falta**: igual, depende de la documentación |

Real, importado o simulado: `prueba = true` es simulado; con `origen_id` viene de 21Online; sin ninguno se capturó a mano. La demostración solo ve lo simulado.

La IA consulta siempre nuestra base, nunca 21Online directo. Si el inventario importado tiene más de un día, dice que el asesor confirma disponibilidad y precio.

## API Externa de la 21Online nueva (24-dic-2026)

Contratada por Dirección ($200 MXN al mes por credencial). Variables `C21_LAT_CLIENT_ID` y `C21_LAT_CLIENT_SECRET`; `C21_API_KEY` sigue siendo de la plataforma anterior.

- El pase se pide en `https://api.genioinmobiliario.com/oauth2/token` con `client_credentials` (lo publica su `/.well-known/openid-configuration`). `Lat21` lo comprueba al arrancar y anota en los registros el resultado y los permisos, nunca la credencial.
- Permisos de la credencial en pantalla: `properties:read`, `members:read`, `offices:read`, `properties:write`, `leads:write`, `media:write`, `members:internal`, `clients:read`. No aparece `leads:read`, ni nada sobre conversaciones, notas o avisos.
- 21Online no publica las rutas ni los campos. Falta su documentación (solicitud #1010) para escribir la conexión de `Destino21`. No se prueban escrituras a ciegas: podrían duplicar prospectos o cambiar asesores.

## Pantalla TV

`GET /api/v1/tv/pantalla` (solo una televisión vinculada; no usa la sesión del CRM) alimenta la página `/tv`. Lee solo la copia `espejo21`; no usa la API anterior ni escribe nada.

- **Contadores**: cuántos prospectos vigentes hay hoy en cada etapa en 21Online, de todas las fechas. Una etapa vacía o desconocida va a «Otro». La API no da la fecha de cierre; por eso «Cerrado ganado» es el total y no el del mes.
- **Asesora**: `AssignedMemberKey` del prospecto. «Por confirmar» si 21Online trae una clave sin nombre.
- **Fecha de la tarjeta**: cuándo entró. La API no da el último seguimiento.
- **Captaciones**: propiedades de la oficina con `OnMarketDate` del mes; si falta, el día en que aparecieron, salvo las de la primera carga. `TV_CAPTACIONES` acepta `mes` o un número de días.
- **Avisos**: prospecto visto por primera vez que acaba de entrar; cierre, la primera vez que pasa a ganado. Duran diez minutos y su identificador no cambia al reiniciar.
- **Ritmo**: con una televisión abierta lee los prospectos cada 40 s (3 min de noche) y se frena solo para que el mes no pase del 70 % del cupo. Varias televisiones comparten la misma lectura; sin ninguna no gasta.

### Televisiones vinculadas

- La televisión abre `/tv`, pide un código (`POST /api/v1/tv/solicitud`: 5 minutos, un solo uso) y lo muestra también en QR. Dirección o Administración lo autoriza en **Gestión de televisiones** (`/api/v1/televisiones`). El código no da acceso: la llave solo se entrega al navegador que guarda el secreto de esa solicitud, como en RFC 8628.
- La llave va en la cookie `jl_tv` (HttpOnly, SameSite=Strict, solo para `/api/v1/tv`). En la base queda su huella. No es un usuario: `Seguridad.Filtro` no la conoce, así que cualquier otra ruta responde 401.
- Se comprueba en la base en cada consulta; por eso no hay una llave corta aparte y suspender o desvincular vale desde la siguiente (15 s). Cambia cada día, caduca a los 90 días sin uso y, si vuelve una ya cambiada, la televisión se desvincula sola.
- Todo queda en `auditoria` (`TV_…`). Nada de esto consulta a 21Online.
- Para volver atrás: publicar el commit anterior. La V33 (televisiones) solo agrega dos tablas, que se pueden quedar.

## La clave que liga un mensaje

21Online liga la propiedad cuando el primer mensaje trae su `GI-` de números. La API no entrega esa clave (sus 57 campos, revisados el 2-ene-2027): se ve en la ficha de 21Online y su buscador acepta también el número de seis dígitos. Salvia la da por verificada (`propiedad_clave.verificada_en`) si Dirección la copió de la ficha (`PUT /propiedades/{id}/ficha21`, o en «Enlace y QR») o si 21Online la ligó sola, siempre a la misma propiedad. Lo verificado no lo cambia un anuncio. Si 21Online recibe el mensaje como «[Unsupported message]», no ve la clave y no liga, aunque sea correcta: así fallaron los de GI-1921551. Salvia sí suele conservar el texto.

La API tampoco dice quién captó si esa persona no está publicada en internet (pone «JL Prime» sin identificador): queda lo que se leyó en la ficha (`captador_ficha`) y, si la API llega a decirlo, manda la API.

La del nombre de un anuncio la escribió una persona y no es prueba: los enlaces y códigos QR no la usan y lo dicen.
