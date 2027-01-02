package com.jlprime.api.web;

import com.jlprime.api.asignacion.Control;
import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;

/** Lo que 21Online tiene registrado, visto desde Dirección. Sale de la copia que ya se lee: no gasta consultas ni escribe allá. No dice si a alguien lo atendieron: la API no lo trae. */
@RestController
@RequestMapping("/api/v1")
public class Direccion {
    private final JdbcTemplate jdbc; private final Reloj reloj; private final Espejo21 espejo; private final Control control; private final Repos.Propiedades propiedades; private final ObjectMapper json;
    public Direccion(JdbcTemplate jdbc, Reloj reloj, Espejo21 espejo, Control control, Repos.Propiedades propiedades, ObjectMapper json) { this.jdbc = jdbc; this.reloj = reloj; this.espejo = espejo; this.control = control; this.propiedades = propiedades; this.json = json; }

    private record Caso(String llave, ZonedDateTime entro, String medio, String quien, String casa, boolean cerrado, boolean telefono, String operacion, String zona, BigDecimal precio, String moneda) { }
    /** anterior: el mismo tramo del periodo pasado; vacío si entonces todavía no había registros. */
    public record Cuenta(long total, Long anterior) { }
    public record Tramo(LocalDate desde, long prospectos, long clientes, boolean enCurso) { }
    public record Canal(String canal, long total, Long anterior) { }
    public record Persona(String llave, String nombre, boolean activa, long recibidos, long abiertos, long propiedades) { }
    public record Casa(Long id, String clave, String titulo, long prospectos) { }

    public record Grupo(String nombre, long total) { }
    /** Quien pregunta: qué días, por dónde llegaron, con quién están y si querían comprar o rentar. */
    public record Pide(@Pattern(regexp = "dia|ayer|semana|mes|mes_anterior|rango") String por, LocalDate desde, LocalDate hasta, @Size(max = 60) String canal, @Size(max = 60) String asesora, @Pattern(regexp = "VENTA|RENTA") String operacion) {
        boolean filtra() { return lleno(canal) || lleno(asesora) || lleno(operacion); }
        boolean cabe(Caso x) { return (!lleno(canal) || canal.equals(medio(x))) && (!lleno(asesora) || asesora.equals(x.quien == null ? "ninguna" : x.quien)) && (!lleno(operacion) || operacion.equals(x.operacion)); }
    }
    private static boolean lleno(String s) { return s != null && !s.isEmpty(); }
    /** fin nunca pasa de ahora. antes–tope es el mismo tramo del periodo previo. */
    private record Tiempo(ZonedDateTime inicio, ZonedDateTime fin, ZonedDateTime antes, ZonedDateTime tope, ChronoUnit unidad, List<ZonedDateTime> tramos) { }
    private static Tiempo tiempo(Pide q, ZonedDateTime ahora) {
        ZonedDateTime hoy = ahora.truncatedTo(ChronoUnit.DAYS), mes = hoy.withDayOfMonth(1);
        if ("rango".equals(q.por)) {
            if (q.desde == null || q.hasta == null || q.desde.isAfter(q.hasta) || q.desde.isAfter(hoy.toLocalDate())) throw new IllegalArgumentException("Revisen las fechas del periodo"); long dias = ChronoUnit.DAYS.between(q.desde, q.hasta) + 1; if (dias > 366) throw new IllegalArgumentException("El periodo puede abarcar hasta un año");
            ZonedDateTime de = q.desde.atStartOfDay(Horario.ZONA), a = q.hasta.plusDays(1).atStartOfDay(Horario.ZONA), fin = a.isAfter(ahora) ? ahora : a, antes = de.minusDays(dias); ChronoUnit u = dias <= 31 ? ChronoUnit.DAYS : dias <= 92 ? ChronoUnit.WEEKS : ChronoUnit.MONTHS;
            return new Tiempo(de, fin, antes, antes.plus(Duration.between(de, fin)), u, Stream.iterate(de, d -> d.isBefore(fin), d -> d.plus(1, u)).toList());
        }
        ZonedDateTime inicio = switch (q.por == null ? "semana" : q.por) { case "dia" -> hoy; case "ayer" -> hoy.minusDays(1); case "mes" -> mes; case "mes_anterior" -> mes.minusMonths(1); default -> hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); };
        boolean cerrado = List.of("ayer", "mes_anterior").contains(String.valueOf(q.por)); ChronoUnit u = switch (String.valueOf(q.por)) { case "dia", "ayer" -> ChronoUnit.DAYS; case "mes", "mes_anterior" -> ChronoUnit.MONTHS; default -> ChronoUnit.WEEKS; };
        ZonedDateTime fin = cerrado ? inicio.plus(1, u) : ahora, antes = inicio.minus(1, u), corte = antes.plus(Duration.between(inicio, fin)); return new Tiempo(inicio, fin, antes, cerrado || corte.isAfter(inicio) ? inicio : corte, u, IntStream.rangeClosed(-11, 0).mapToObj(i -> inicio.plus(i, u)).toList());
    }
    private List<Caso> casos() {
        return jdbc.query("with casa as (select distinct on (k) lower(regexp_replace(clave, '--\\d+$', '')) k, operacion, zona, precio, moneda from propiedad where not prueba order by k, estado = 'ACTIVA' desc, id) select e.llave, (e.datos->>'OriginalEntryTimestamp')::timestamptz, nullif(e.datos->>'ContactMedium', ''), nullif(e.datos->>'AssignedMemberKey', ''), nullif(e.datos->>'InterestListingKey', ''), coalesce(e.datos->>'Stage', '') like 'Cerrado%', cardinality(e.telefonos) > 0, p.operacion, p.zona, p.precio, p.moneda from espejo21 e left join casa p on p.k = lower(e.datos->>'InterestListingKey') where e.tipo = 'Lead' and e.retirado_en is null",
            (r, i) -> new Caso(r.getString(1), r.getTimestamp(2) == null ? null : r.getTimestamp(2).toInstant().atZone(Horario.ZONA), r.getString(3), r.getString(4), r.getString(5), r.getBoolean(6), r.getBoolean(7), r.getString(8), r.getString(9), r.getBigDecimal(10), r.getString(11)));
    }

    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
    @GetMapping("/direccion") public Map<String, Object> ver(@Valid Pide q) { return panorama(q); }
    /** Sin revisar sesión: quien lo llama desde dentro ya comprobó el permiso. */
    public Map<String, Object> panorama(Pide q) {
        ZonedDateTime ahora = reloj.mx(); Tiempo t = tiempo(q, ahora); List<Caso> crudos = casos(), todos = crudos.stream().filter(q::cabe).toList();
        List<Caso> xs = todos.stream().filter(x -> x.entro != null).toList(), abiertos = todos.stream().filter(x -> !x.cerrado).toList(), van = entre(xs, t.inicio, t.fin), previos = entre(xs, t.antes, t.tope);
        List<ZonedDateTime> altas = jdbc.query("select (datos->>'OriginalEntryTimestamp')::timestamptz from espejo21 where tipo = 'Client' and retirado_en is null and datos->>'OriginalEntryTimestamp' is not null", (r, i) -> r.getTimestamp(1).toInstant().atZone(Horario.ZONA));
        ZonedDateTime primero = crudos.stream().map(Caso::entro).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null), primerCliente = altas.stream().min(Comparator.naturalOrder()).orElse(null); boolean hay = primero != null && !primero.isAfter(t.antes), hayClientes = primerCliente != null && !primerCliente.isAfter(t.antes);

        var m = new LinkedHashMap<String, Object>(); m.put("por", q.por == null ? "semana" : q.por); m.put("desde", t.inicio.toLocalDate()); m.put("hasta", t.fin.toInstant()); m.put("ahora", ahora.toInstant()); m.put("registrosDesde", primero == null ? null : primero.toLocalDate()); m.put("filtrado", q.filtra());
        m.put("prospectos", new Cuenta(van.size(), hay ? (long) previos.size() : null)); m.put("clientesNuevos", new Cuenta(cuantas(altas, t.inicio, t.fin), hayClientes ? cuantas(altas, t.antes, t.tope) : null)); m.put("clientes", jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Client' and retirado_en is null", Long.class));
        Set<String> antes = yaEstaban(t.inicio); m.put("yaTenianRegistro", van.stream().filter(x -> antes.contains(x.llave)).count()); m.put("sinTelefono", van.stream().filter(x -> !x.telefono).count()); m.put("sinPropiedad", van.stream().filter(x -> x.casa == null).count()); m.put("sinMedio", van.stream().filter(x -> x.medio == null).count());
        m.put("abiertos", abiertos.size()); m.put("sinResponsable", abiertos.stream().filter(x -> x.quien == null).count()); m.put("tramo", t.unidad.name());
        m.put("serie", serie(xs, altas, t, primero, ahora)); m.put("canales", canales(van, previos, hay)); m.put("medios", crudos.stream().map(Direccion::medio).distinct().sorted().toList()); m.put("equipo", equipo(van, abiertos)); m.put("interes", interes(van)); m.put("inventario", inventario(t));
        m.put("zonas", grupos(van.stream().filter(x -> x.zona != null).map(Caso::zona), 10)); m.put("presupuestos", grupos(van.stream().filter(x -> x.precio != null).map(Direccion::rango), 12)); m.put("operaciones", grupos(van.stream().map(x -> x.operacion == null ? "Sin propiedad ligada" : x.operacion.equals("RENTA") ? "Renta" : "Venta"), 3));
        var a = jdbc.queryForMap("select count(*) evaluadas, count(*) filter (where acerto) correctas, count(*) filter (where acerto is false) incorrectas, count(*) filter (where acerto is false and clase = 'DIFERENCIA_POLITICA') por_configuracion, count(*) filter (where acerto is null) sin_determinar from asignacion where entro_en >= ? and entro_en < ?", Timestamp.from(t.inicio.toInstant()), Timestamp.from(t.fin.toInstant())); a.put("encendida", control.activo("sombra")); m.put("asignaciones", a);
        Map<String, Instant> leido = new HashMap<>(); jdbc.query("select tipo, max(visto_en) from espejo21 group by tipo", r -> { leido.put(r.getString(1), r.getTimestamp(2).toInstant()); });
        m.put("sincronizacion", espejo.estado().stream().peek(x -> x.computeIfAbsent("leido", k -> leido.get((String) x.get("tipo")))).toList()); m.put("consultasMes", control.leidoEsteMes()); m.put("consultasTope", control.numero("api_mes")); return m;
    }

    public record Registro(Long id, String nombre, Instant entro, String medio, String asesora, String propiedad, String etapa) { }
    /** Quiénes forman una cifra del tablero, con los mismos filtros. id: su ficha aquí; vacío si el caso no se importó. */
    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
    @GetMapping("/direccion/registros") public List<Registro> registros(@Valid Pide q, @RequestParam @Pattern(regexp = "recibidos|recurrentes|sinTelefono|sinPropiedad|sinMedio|abiertos|sinResponsable|incorrectas") String que) {
        Tiempo t = tiempo(q, reloj.mx()); List<Caso> todos = casos().stream().filter(q::cabe).toList(), van = entre(todos.stream().filter(x -> x.entro != null).toList(), t.inicio, t.fin);
        Set<String> solo = que.equals("recurrentes") ? yaEstaban(t.inicio) : que.equals("incorrectas") ? new HashSet<>(jdbc.queryForList("select lead_key from asignacion where acerto is false and entro_en >= ? and entro_en < ?", String.class, Timestamp.from(t.inicio.toInstant()), Timestamp.from(t.fin.toInstant()))) : Set.of();
        List<String> llaves = (List.of("abiertos", "sinResponsable", "incorrectas").contains(que) ? todos : van).stream().filter(x -> switch (que) { case "recurrentes", "incorrectas" -> solo.contains(x.llave); case "sinTelefono" -> !x.telefono; case "sinPropiedad" -> x.casa == null; case "sinMedio" -> x.medio == null; case "abiertos" -> !x.cerrado; case "sinResponsable" -> !x.cerrado && x.quien == null; default -> true; })
            .sorted(Comparator.comparing(Caso::entro, Comparator.nullsLast(Comparator.reverseOrder()))).limit(1000).map(Caso::llave).toList();
        Map<String, Registro> r = new HashMap<>(); jdbc.query("select e.llave, l.id, coalesce(c.nombre, nullif(trim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), ''), nullif(e.datos->>'LegalName', ''), 'Sin nombre'), (e.datos->>'OriginalEntryTimestamp')::timestamptz, nullif(e.datos->>'ContactMedium', ''), m.datos->>'MemberFullName', nullif(e.datos->>'InterestListingKey', ''), nullif(e.datos->>'Stage', '') from espejo21 e left join lead l on l.externo_id = e.llave left join cliente c on c.id = l.cliente_id left join espejo21 m on m.tipo = 'Member' and m.llave = e.datos->>'AssignedMemberKey' where e.tipo = 'Lead' and e.llave = any(?)",
            x -> { r.put(x.getString(1), new Registro(x.getObject(2, Long.class), x.getString(3), x.getTimestamp(4) == null ? null : x.getTimestamp(4).toInstant(), x.getString(5), x.getString(6), x.getString(7), x.getString(8))); }, (Object) llaves.toArray(String[]::new));
        return llaves.stream().map(r::get).filter(Objects::nonNull).toList();
    }
    private static String medio(Caso x) { return x.medio == null ? "Sin dato" : x.medio; }
    private static List<Grupo> grupos(Stream<String> xs, int n) { return xs.collect(Collectors.groupingBy(x -> x, Collectors.counting())).entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(n).map(e -> new Grupo(e.getKey(), e.getValue())).toList(); }
    /** El precio de la propiedad que pidió, no lo que dijo que puede pagar. Cada moneda por su lado. */
    private static String rango(Caso x) {
        double p = x.precio.doubleValue(); String m = x.moneda == null || x.moneda.equals("MXN") ? "" : " " + x.moneda; if (!m.isEmpty()) return (x.operacion.equals("RENTA") ? "Renta" : "Venta") + " en" + m;
        return x.operacion.equals("RENTA") ? p < 10_000 ? "Renta de menos de $10,000" : p < 20_000 ? "Renta de $10,000 a $20,000" : p < 40_000 ? "Renta de $20,000 a $40,000" : "Renta de $40,000 o más" : p < 1_500_000 ? "Venta de menos de $1.5 millones" : p < 3_000_000 ? "Venta de $1.5 a $3 millones" : p < 5_000_000 ? "Venta de $3 a $5 millones" : p < 10_000_000 ? "Venta de $5 a $10 millones" : "Venta de $10 millones o más";
    }
    private static List<Caso> entre(List<Caso> xs, ZonedDateTime de, ZonedDateTime a) { return xs.stream().filter(x -> !x.entro.isBefore(de) && x.entro.isBefore(a)).toList(); }
    private static long cuantas(List<ZonedDateTime> xs, ZonedDateTime de, ZonedDateTime a) { return xs.stream().filter(x -> !x.isBefore(de) && x.isBefore(a)).count(); }
    /** Su teléfono ya estaba en un cliente o prospecto anterior. Cinco minutos de margen: 21Online crea al cliente junto con el prospecto. */
    private Set<String> yaEstaban(ZonedDateTime desde) {
        return new HashSet<>(jdbc.queryForList("with t as materialized (select tipo, llave, (datos->>'OriginalEntryTimestamp')::timestamptz entro, unnest(telefonos) tel from espejo21 where tipo in ('Client','Lead') and retirado_en is null) select distinct t.llave from t join (select tel, min(entro) entro from t group by tel) p using (tel) where t.tipo = 'Lead' and t.entro >= ? and p.entro < t.entro - interval '5 minutes'", String.class, Timestamp.from(desde.toInstant())));
    }
    /** Sin los tramos anteriores al primer registro: un cero de entonces no significaría nada. */
    private static List<Tramo> serie(List<Caso> xs, List<ZonedDateTime> altas, Tiempo t, ZonedDateTime primero, ZonedDateTime ahora) {
        return primero == null ? List.of() : t.tramos.stream().filter(d -> d.plus(1, t.unidad).isAfter(primero)).map(d -> { ZonedDateTime s = d.plus(1, t.unidad), a = s.isAfter(t.fin) ? t.fin : s; return new Tramo(d.toLocalDate(), entre(xs, d, a).size(), cuantas(altas, d, a), s.isAfter(ahora)); }).toList();
    }
    private static List<Canal> canales(List<Caso> van, List<Caso> previos, boolean hay) {
        Map<String, Long> a = medios(van), b = medios(previos); return Stream.concat(a.keySet().stream(), hay ? b.keySet().stream() : Stream.empty()).distinct().map(k -> new Canal(k, a.getOrDefault(k, 0L), hay ? b.getOrDefault(k, 0L) : null)).sorted(Comparator.comparingLong(Canal::total).reversed().thenComparing(Canal::canal)).toList();
    }
    private static Map<String, Long> medios(List<Caso> xs) { return xs.stream().collect(Collectors.groupingBy(Direccion::medio, Collectors.counting())); }
    private List<Persona> equipo(List<Caso> van, List<Caso> abiertos) {
        Map<String, Long> recibe = van.stream().filter(x -> x.quien != null).collect(Collectors.groupingBy(Caso::quien, Collectors.counting())), tiene = abiertos.stream().filter(x -> x.quien != null).collect(Collectors.groupingBy(Caso::quien, Collectors.counting())), capto = new HashMap<>();
        jdbc.query("select a.externo_id, count(*) from propiedad p join asesor a on a.id = p.captador_id where not p.prueba and p.estado = 'ACTIVA' and a.externo_id is not null group by 1", r -> { capto.put(r.getString(1), r.getLong(2)); });
        return jdbc.query("select llave, datos->>'MemberFullName', datos->>'MemberStatus' = 'Active' and retirado_en is null from espejo21 where tipo = 'Member'", (r, i) -> { String k = r.getString(1); return new Persona(k, r.getString(2), r.getBoolean(3), recibe.getOrDefault(k, 0L), tiene.getOrDefault(k, 0L), capto.getOrDefault(k, 0L)); })
            .stream().filter(p -> p.nombre != null && (p.activa || p.recibidos + p.abiertos + p.propiedades > 0)).sorted(Comparator.comparingLong(Persona::recibidos).thenComparingLong(Persona::abiertos).reversed().thenComparing(Persona::nombre)).toList();
    }
    private List<Casa> interes(List<Caso> van) {
        return van.stream().filter(x -> x.casa != null).collect(Collectors.groupingBy(Caso::casa, Collectors.counting())).entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(10)
            .map(e -> propiedades.porClave(e.getKey()).filter(p -> !p.prueba).map(p -> new Casa(p.id, e.getKey(), p.titulo, e.getValue())).orElse(new Casa(null, e.getKey(), null, e.getValue()))).toList();
    }
    private Map<String, Object> inventario(Tiempo t) {
        var de = java.sql.Date.valueOf(t.inicio.toLocalDate()); var a = java.sql.Date.valueOf(t.fin.minusNanos(1).toLocalDate());
        var m = jdbc.queryForMap("select count(*) disponibles, count(*) filter (where operacion = 'VENTA') venta, count(*) filter (where operacion = 'RENTA') renta, count(*) filter (where captador_id is null) sin_captadora, count(*) filter (where foto_url is null and not exists (select 1 from foto f where f.propiedad_id = p.id)) sin_foto, count(*) filter (where descripcion = '') sin_descripcion from propiedad p where not prueba and estado = 'ACTIVA'");
        // Nuevas, por la fecha en que 21Online dice que salieron al mercado; retiradas, por el día en que dejaron de aparecer en la lectura.
        m.put("nuevas", jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Property' and left(datos->>'OnMarketDate', 10) between ? and ?", Long.class, de.toString(), a.toString()));
        m.put("retiradas", jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Property' and retirado_en >= ? and retirado_en < ?", Long.class, Timestamp.from(t.inicio.toInstant()), Timestamp.from(t.fin.toInstant()))); return m;
    }

    // ---------- Lo que 21Online sabe de una propiedad y la ficha no mostraba ----------
    public record Dato(String nombre, String valor) { }
    private static final Map<String, String> CAMPOS = new LinkedHashMap<>(), SI_NO = new LinkedHashMap<>();
    static {
        for (String[] c : new String[][]{{"UnparsedAddress", "Dirección"}, {"PostalCode", "Código postal"}, {"YearBuilt", "Año de construcción"}, {"DirectionFaces", "Orientación"}, {"AssociationAmenities", "Amenidades"}, {"CommunityFeatures", "Del fraccionamiento"}, {"ExteriorFeatures", "Exterior"}, {"PatioAndPorchFeatures", "Patio y terraza"}, {"LotFeatures", "Terreno"},
            {"ParkingFeatures", "Estacionamiento"}, {"SecurityFeatures", "Seguridad"}, {"Appliances", "Equipamiento"}, {"Flooring", "Pisos"}, {"Fencing", "Bardas"}, {"Utilities", "Servicios"}, {"WaterSource", "Agua"}, {"Sewer", "Drenaje"}, {"OnMarketDate", "En el mercado desde"}, {"CloseDate", "Fecha de cierre"}}) CAMPOS.put(c[0], c[1]);
        for (String[] c : new String[][]{{"PoolPrivateYN", "Alberca propia"}, {"SpaYN", "Spa o jacuzzi"}, {"CoolingYN", "Aire acondicionado"}, {"HeatingYN", "Calefacción"}, {"FireplaceYN", "Chimenea"}, {"WaterfrontYN", "Frente al agua"}}) SI_NO.put(c[0], c[1]);
    }
    /** Solo lo que trae: un dato vacío no quiere decir que no lo tenga. */
    @GetMapping("/propiedades/{id}/21online") public List<Dato> ficha(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Propiedad p = propiedades.findById(id).filter(x -> x.prueba == u.prueba).orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe")); if (p.prueba) return List.of();
        String s = jdbc.queryForList("select datos::text from espejo21 where tipo = 'Property' and retirado_en is null and lower(llave) = lower(?)", String.class, p.clave.replaceAll("--\\d+$", "")).stream().findFirst().orElse(null); if (s == null) return List.of(); JsonNode x = json.readTree(s); var r = new ArrayList<Dato>();
        CAMPOS.forEach((k, nombre) -> { JsonNode v = x.path(k); String t = v.isArray() ? v.valueStream().map(y -> y.asString("")).filter(y -> !y.isBlank()).collect(Collectors.joining(", ")) : v.asString(""); if (k.endsWith("Date") && t.length() >= 10) t = t.substring(8, 10) + "/" + t.substring(5, 7) + "/" + t.substring(0, 4); if (!t.isBlank()) r.add(new Dato(nombre, t)); });
        String si = SI_NO.entrySet().stream().filter(e -> x.path(e.getKey()).asBoolean(false)).map(Map.Entry::getValue).collect(Collectors.joining(", ")); if (!si.isEmpty()) r.add(new Dato("También tiene", si));
        if (x.path("AssociationFee").isNumber() && x.path("AssociationFee").decimalValue().signum() > 0) r.add(new Dato("Mantenimiento", "$" + String.format(Locale.US, "%,.0f", x.path("AssociationFee").decimalValue()) + " " + x.path("AssociationFeeCurrency").asString("MXN") + (x.path("AssociationFeeFrequency").asString("").equalsIgnoreCase("Monthly") ? " al mes" : "") + (x.path("AssociationFeeIncludedInListPrice").asBoolean(false) ? ", ya incluido en el precio" : "")));
        return r;
    }
}
