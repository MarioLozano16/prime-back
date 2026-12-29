package com.jlprime.api.web;

import com.jlprime.api.asignacion.Control;
import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.constraints.Pattern;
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

    private record Caso(String llave, ZonedDateTime entro, String medio, String quien, String casa, boolean cerrado, boolean telefono) { }
    /** anterior: el mismo tramo del periodo pasado; vacío si entonces todavía no había registros. */
    public record Cuenta(long total, Long anterior) { }
    public record Tramo(LocalDate desde, long prospectos, long clientes) { }
    public record Canal(String canal, long total, Long anterior) { }
    public record Persona(String nombre, boolean activa, long recibidos, long abiertos, long propiedades) { }
    public record Casa(Long id, String clave, String titulo, long prospectos) { }

    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
    @GetMapping("/direccion") public Map<String, Object> ver(@RequestParam(defaultValue = "semana") @Pattern(regexp = "dia|semana|mes") String por) {
        ZonedDateTime ahora = reloj.mx(), hoy = ahora.truncatedTo(ChronoUnit.DAYS), inicio = switch (por) { case "dia" -> hoy; case "mes" -> hoy.withDayOfMonth(1); default -> hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); };
        ChronoUnit unidad = switch (por) { case "dia" -> ChronoUnit.DAYS; case "mes" -> ChronoUnit.MONTHS; default -> ChronoUnit.WEEKS; }; ZonedDateTime antes = inicio.minus(1, unidad), corte = antes.plus(Duration.between(inicio, ahora)); ZonedDateTime tope = corte.isAfter(inicio) ? inicio : corte;
        List<Caso> todos = jdbc.query("select llave, (datos->>'OriginalEntryTimestamp')::timestamptz, nullif(datos->>'ContactMedium', ''), nullif(datos->>'AssignedMemberKey', ''), nullif(datos->>'InterestListingKey', ''), coalesce(datos->>'Stage', '') like 'Cerrado%', cardinality(telefonos21(datos)) > 0 from espejo21 where tipo = 'Lead' and retirado_en is null",
            (r, i) -> new Caso(r.getString(1), r.getTimestamp(2) == null ? null : r.getTimestamp(2).toInstant().atZone(Horario.ZONA), r.getString(3), r.getString(4), r.getString(5), r.getBoolean(6), r.getBoolean(7)));
        List<Caso> xs = todos.stream().filter(x -> x.entro != null).toList(), abiertos = todos.stream().filter(x -> !x.cerrado).toList(), van = entre(xs, inicio, ahora), previos = entre(xs, antes, tope);
        List<ZonedDateTime> altas = jdbc.query("select (datos->>'OriginalEntryTimestamp')::timestamptz from espejo21 where tipo = 'Client' and retirado_en is null and datos->>'OriginalEntryTimestamp' is not null", (r, i) -> r.getTimestamp(1).toInstant().atZone(Horario.ZONA));
        ZonedDateTime primero = xs.stream().map(Caso::entro).min(Comparator.naturalOrder()).orElse(null), primerCliente = altas.stream().min(Comparator.naturalOrder()).orElse(null); boolean hay = primero != null && !primero.isAfter(antes), hayClientes = primerCliente != null && !primerCliente.isAfter(antes);

        var m = new LinkedHashMap<String, Object>(); m.put("por", por); m.put("desde", inicio.toLocalDate()); m.put("hasta", ahora.toInstant()); m.put("registrosDesde", primero == null ? null : primero.toLocalDate());
        m.put("prospectos", new Cuenta(van.size(), hay ? (long) previos.size() : null)); m.put("clientesNuevos", new Cuenta(cuantas(altas, inicio, ahora), hayClientes ? cuantas(altas, antes, tope) : null)); m.put("clientes", jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Client' and retirado_en is null", Long.class));
        m.put("yaTenianRegistro", yaEstaban(inicio)); m.put("sinTelefono", van.stream().filter(x -> !x.telefono).count()); m.put("sinPropiedad", van.stream().filter(x -> x.casa == null).count()); m.put("sinMedio", van.stream().filter(x -> x.medio == null).count());
        m.put("abiertos", abiertos.size()); m.put("sinResponsable", abiertos.stream().filter(x -> x.quien == null).count());
        m.put("serie", serie(xs, altas, inicio, unidad, primero, ahora)); m.put("canales", canales(van, previos, hay)); m.put("equipo", equipo(van, abiertos)); m.put("interes", interes(van)); m.put("inventario", inventario());
        var a = jdbc.queryForMap("select count(*) evaluadas, count(*) filter (where acerto) correctas, count(*) filter (where acerto is false) incorrectas, count(*) filter (where acerto is false and clase = 'DIFERENCIA_POLITICA') por_configuracion, count(*) filter (where acerto is null) sin_determinar from asignacion where entro_en >= ?", Timestamp.from(inicio.toInstant())); a.put("encendida", control.activo("sombra")); m.put("asignaciones", a);
        Map<String, Instant> leido = new HashMap<>(); jdbc.query("select tipo, max(visto_en) from espejo21 group by tipo", r -> { leido.put(r.getString(1), r.getTimestamp(2).toInstant()); });
        m.put("sincronizacion", espejo.estado().stream().peek(x -> x.computeIfAbsent("leido", k -> leido.get((String) x.get("tipo")))).toList()); m.put("consultasMes", control.leidoEsteMes()); m.put("consultasTope", control.numero("api_mes")); return m;
    }
    private static List<Caso> entre(List<Caso> xs, ZonedDateTime de, ZonedDateTime a) { return xs.stream().filter(x -> !x.entro.isBefore(de) && x.entro.isBefore(a)).toList(); }
    private static long cuantas(List<ZonedDateTime> xs, ZonedDateTime de, ZonedDateTime a) { return xs.stream().filter(x -> !x.isBefore(de) && x.isBefore(a)).count(); }
    /** Su teléfono ya estaba en un cliente o prospecto anterior. Cinco minutos de margen: 21Online crea al cliente junto con el prospecto. */
    private long yaEstaban(ZonedDateTime desde) {
        return jdbc.queryForObject("select count(*) from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and (e.datos->>'OriginalEntryTimestamp')::timestamptz >= ? and exists (select 1 from espejo21 o where o.tipo in ('Client','Lead') and o.retirado_en is null and telefonos21(o.datos) && telefonos21(e.datos) and (o.datos->>'OriginalEntryTimestamp')::timestamptz < (e.datos->>'OriginalEntryTimestamp')::timestamptz - interval '5 minutes')", Long.class, Timestamp.from(desde.toInstant()));
    }
    /** Doce periodos hacia atrás, sin los anteriores al primer registro: un cero de entonces no significaría nada. */
    private static List<Tramo> serie(List<Caso> xs, List<ZonedDateTime> altas, ZonedDateTime inicio, ChronoUnit u, ZonedDateTime primero, ZonedDateTime ahora) {
        return primero == null ? List.of() : IntStream.rangeClosed(-11, 0).mapToObj(i -> inicio.plus(i, u)).filter(d -> d.plus(1, u).isAfter(primero)).map(d -> { ZonedDateTime a = d.plus(1, u).isAfter(ahora) ? ahora : d.plus(1, u); return new Tramo(d.toLocalDate(), entre(xs, d, a).size(), cuantas(altas, d, a)); }).toList();
    }
    private static List<Canal> canales(List<Caso> van, List<Caso> previos, boolean hay) {
        Map<String, Long> a = medios(van), b = medios(previos); return Stream.concat(a.keySet().stream(), hay ? b.keySet().stream() : Stream.empty()).distinct().map(k -> new Canal(k, a.getOrDefault(k, 0L), hay ? b.getOrDefault(k, 0L) : null)).sorted(Comparator.comparingLong(Canal::total).reversed().thenComparing(Canal::canal)).toList();
    }
    private static Map<String, Long> medios(List<Caso> xs) { return xs.stream().collect(Collectors.groupingBy(x -> x.medio == null ? "Sin dato" : x.medio, Collectors.counting())); }
    private List<Persona> equipo(List<Caso> van, List<Caso> abiertos) {
        Map<String, Long> recibe = van.stream().filter(x -> x.quien != null).collect(Collectors.groupingBy(Caso::quien, Collectors.counting())), tiene = abiertos.stream().filter(x -> x.quien != null).collect(Collectors.groupingBy(Caso::quien, Collectors.counting())), capto = new HashMap<>();
        jdbc.query("select a.externo_id, count(*) from propiedad p join asesor a on a.id = p.captador_id where not p.prueba and p.estado = 'ACTIVA' and a.externo_id is not null group by 1", r -> { capto.put(r.getString(1), r.getLong(2)); });
        return jdbc.query("select llave, datos->>'MemberFullName', datos->>'MemberStatus' = 'Active' and retirado_en is null from espejo21 where tipo = 'Member'", (r, i) -> { String k = r.getString(1); return new Persona(r.getString(2), r.getBoolean(3), recibe.getOrDefault(k, 0L), tiene.getOrDefault(k, 0L), capto.getOrDefault(k, 0L)); })
            .stream().filter(p -> p.nombre != null && (p.activa || p.recibidos + p.abiertos + p.propiedades > 0)).sorted(Comparator.comparingLong(Persona::recibidos).thenComparingLong(Persona::abiertos).reversed().thenComparing(Persona::nombre)).toList();
    }
    private List<Casa> interes(List<Caso> van) {
        return van.stream().filter(x -> x.casa != null).collect(Collectors.groupingBy(Caso::casa, Collectors.counting())).entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(10)
            .map(e -> propiedades.porClave(e.getKey()).filter(p -> !p.prueba).map(p -> new Casa(p.id, e.getKey(), p.titulo, e.getValue())).orElse(new Casa(null, e.getKey(), null, e.getValue()))).toList();
    }
    private Map<String, Object> inventario() {
        return jdbc.queryForMap("select count(*) disponibles, count(*) filter (where operacion = 'VENTA') venta, count(*) filter (where operacion = 'RENTA') renta, count(*) filter (where captador_id is null) sin_captadora, count(*) filter (where foto_url is null and not exists (select 1 from foto f where f.propiedad_id = p.id)) sin_foto, count(*) filter (where descripcion = '') sin_descripcion from propiedad p where not prueba and estado = 'ACTIVA'");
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
