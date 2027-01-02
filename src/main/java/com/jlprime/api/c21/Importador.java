package com.jlprime.api.c21;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Compara las propiedades de 21Online con las nuestras, por ID, y aplica los cambios. Sirve igual para el Excel y para la API. Lo que no viene no se toca. */
@Service
public class Importador {
    public record Cambio(String campo, String antes, String despues) { }
    public record Renglon(int fila, String id, String clave, String titulo, String accion, String motivo, List<Cambio> cambios) { }
    public record Plan(int total, Map<String, Long> cuenta, long avisos, Collection<String> asesoresSinAlta, String huella, List<Renglon> filas) { }
    private static final Map<String, String> ESTADOS = Map.of("activo", "ACTIVA", "apartada", "EN_CONTRATO", "pendiente", "PENDIENTE", "cerrado", "CERRADA", "cancelado", "CANCELADA", "borrador", "BORRADOR");
    private static final Set<String> VIGENTES = Set.of("ACTIVA", "EN_CONTRATO", "PENDIENTE");
    private static final List<String> COLUMNAS = List.of("id", "clave", "estado", "operación", "tipo", "subtipo", "colonia", "municipio / ciudad", "precio", "moneda");
    /** Fuera de estos precios casi siempre es un error de captura. */
    private static final Map<String, long[]> PRECIOS = Map.of("VENTA", new long[]{100_000, 300_000_000}, "RENTA", new long[]{1_000, 1_000_000});
    private static final String MEDIDAS = "(Construcción: [\\d.,]+ m²\\.)? ?(Terreno: [\\d.,]+ m²\\.)? ?(Estacionamientos: \\d+\\.)?";

    public record Ultima(String fuente, Instant cuando, String resultado) { }
    private final Repos.Propiedades propiedades; private final Repos.Asesores asesores; private final Datos d; private final JdbcTemplate jdbc;
    public Importador(Repos.Propiedades propiedades, Repos.Asesores asesores, Datos d, JdbcTemplate jdbc) { this.propiedades = propiedades; this.asesores = asesores; this.d = d; this.jdbc = jdbc; }

    @Transactional(readOnly = true) public Plan revisar(List<Map<String, String>> filas) { return plan(filas, new ArrayList<>()); }
    /** Con huella solo aplica lo que alguien revisó; la API no la lleva. */
    @Transactional public Plan aplicar(List<Map<String, String>> filas, String huella, String fuente, Instant inicio, Usuario u) {
        d.cerrojo(); List<Propiedad> listas = new ArrayList<>(); Plan p = plan(filas, listas);
        if (huella != null && !p.huella.equals(huella)) throw new IllegalStateException("El inventario cambió desde la vista previa. Revísela de nuevo.");
        propiedades.saveAll(listas); anotar(fuente, inicio, true, p.cuenta.toString());
        d.auditar(u, "INVENTARIO", "21Online " + fuente, p.cuenta.toString());
        return p;
    }
    void anotar(String fuente, Instant inicio, boolean bien, String resultado) {
        jdbc.update("insert into sincronizacion(fuente, modulo, inicio, fin, bien, resultado) values (?, 'PROPIEDADES', ?, ?, ?, ?)", fuente, Timestamp.from(inicio), Timestamp.from(d.reloj.ahora()), bien, resultado);
    }
    /** La última que salió bien, de esa fuente o de cualquiera (null). */
    public Optional<Ultima> ultima(String fuente) {
        return jdbc.query("select fuente, inicio, resultado from sincronizacion where bien and fuente <> 'FOTOS' and (cast(? as text) is null or fuente = ?) order by inicio desc limit 1", (rs, i) -> new Ultima(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getString(3)), fuente, fuente).stream().findFirst();
    }

    private Plan plan(List<Map<String, String>> fs, List<Propiedad> listas) {
        if (fs.isEmpty()) throw new IllegalArgumentException("No vienen propiedades");
        List<String> faltan = COLUMNAS.stream().filter(c -> fs.stream().noneMatch(f -> f.containsKey(c))).toList();
        if (!faltan.isEmpty()) throw new IllegalArgumentException("Faltan columnas: " + String.join(", ", faltan) + ". Use el inventario básico de 21Online.");
        Map<String, Long> ids = veces(fs, f -> v(f, "id")), claves = veces(fs, f -> v(f, "clave").toLowerCase()), lugares = veces(fs, Importador::lugar);
        Map<String, Propiedad> porId = new HashMap<>(), porClave = new HashMap<>();
        for (Propiedad p : propiedades.findAll()) { if (p.origenId != null) porId.put(p.origenId, p); porClave.put(p.clave.toLowerCase(), p); }
        Map<String, Long> gente = new HashMap<>(), ids21 = new HashMap<>(); Set<String> tocayos = new HashSet<>();
        for (Asesor a : asesores.findAll()) if (!a.prueba) { if (gente.put(llano(a.nombre), a.id) != null) tocayos.add(llano(a.nombre)); if (a.externoId != null) ids21.put(a.externoId, a.id); }
        Map<Long, Long> ficha = new HashMap<>(); jdbc.query("select propiedad_id, asesor_id from captador_ficha", x -> { ficha.put(x.getLong(1), x.getLong(2)); });
        gente.keySet().removeAll(tocayos);       // con dos del mismo nombre no se adivina

        Map<String, BigDecimal> confirmados = new HashMap<>(); jdbc.query("select llave, precio from precio_confirmado", x -> { confirmados.put(x.getString(1), x.getBigDecimal(2)); });
        List<Renglon> r = new ArrayList<>(); long avisos = 0; Set<String> sinAlta = new TreeSet<>();
        for (int i = 0; i < fs.size(); i++) {
            Map<String, String> f = fs.get(i); String id = v(f, "id"), clave = v(f, "clave"), estado = ESTADOS.get(v(f, "estado").toLowerCase()); int n = i + 2;
            Propiedad vieja = porId.get(id), conClave = porClave.get(clave.toLowerCase());
            String mal = id.isEmpty() || id.length() > 60 ? "Sin ID" : ids.get(id) > 1 ? "El ID se repite en el archivo" : estado == null ? "Estado desconocido" : null;
            if (mal != null) { r.add(new Renglon(n, id, clave, "", "ERROR", mal, List.of())); continue; }
            if (vieja == null && !VIGENTES.contains(estado)) { r.add(new Renglon(n, id, clave, "", "OMITIDA", "No está a la venta ni en renta", List.of())); continue; }
            if (vieja == null && conClave != null && !conClave.prueba && conClave.origenId == null) vieja = conClave;       // se capturó a mano: se liga
            if (!clave.matches("[A-Za-z0-9-]{1,40}")) mal = "Clave no válida"; else if (claves.get(clave.toLowerCase()) > 1) mal = "La clave se repite en el archivo"; else if (conClave != null && conClave != vieja) mal = "La clave ya la usa otra propiedad";
            Propiedad p = new Propiedad(); List<String> notas = new ArrayList<>();
            if (mal == null) mal = llenar(p, f, estado, notas, confirmados.get(clave.replaceAll("--\\d+$", "")));
            if (mal != null) {
                if (vieja != null && !VIGENTES.contains(estado)) {       // aunque lo demás venga mal, lo que ya no se vende deja de ofrecerse
                    p = copia(vieja); p.estado = estado; p.origenId = id;
                } else if (vieja != null && vieja.estado.equals("ACTIVA") && !vieja.precioOculto && mal.matches("(Precio fuera|Sin precio|Solo se admiten).*")) {       // el precio que teníamos ya no es el de 21Online: no se dice hasta que alguien lo confirme
                    p = copia(vieja); p.precioOculto = true; p.precioOcultoDe = "SIN_DATO"; p.actualizadaEn = d.reloj.ahora(); listas.add(p); r.add(new Renglon(n, id, clave, vieja.titulo, "CAMBIA", mal, List.of(new Cambio("Precio público", "sí", "por confirmar")))); avisos++; continue;
                } else { r.add(new Renglon(n, id, clave, vieja == null ? "" : vieja.titulo, "ERROR", mal, List.of())); continue; }
            }
            boolean api = f.containsKey("asesor id"); Long cap = api && !v(f, "asesor id").isEmpty() ? ids21.get(v(f, "asesor id")) : gente.get(llano(v(f, "asesor")));
            if (api && vieja != null && v(f, "asesor id").isEmpty() && v(f, "asesor").isEmpty()) cap = ficha.get(vieja.id);       // no lo dice, que no es lo mismo que no tener: vale lo que se leyó en la ficha
            if (cap == null && VIGENTES.contains(estado) && !v(f, "asesor").isEmpty()) sinAlta.add(v(f, "asesor"));
            if (VIGENTES.contains(estado) && lugares.get(lugar(f)) > 1) notas.add("Posible duplicado: otra vigente tiene la misma dirección y operación");
            p.origenId = id; p.captadorId = cap != null || api ? cap : vieja == null ? null : vieja.captadorId;        // la API dice quién es hoy: el anterior no se conserva
            if (vieja != null) { p.titulo = vieja.titulo; if (!vieja.caracteristicas.matches(MEDIDAS)) p.caracteristicas = vieja.caracteristicas; }       // lo escrito a mano se respeta
            List<Cambio> cs = vieja == null ? List.of() : cambios(vieja, p); String aviso = notas.isEmpty() ? null : String.join(". ", notas); if (aviso != null) avisos++;
            r.add(new Renglon(n, id, p.clave, p.titulo, vieja == null ? "NUEVA" : cs.isEmpty() ? "IGUAL" : "CAMBIA", aviso, cs));
            if (vieja == null) { if (api) { p.precioOculto = true; p.precioOcultoDe = "SIN_DATO"; } p.actualizadaEn = d.reloj.ahora(); listas.add(p); } else if (!cs.isEmpty()) { Propiedad w = copia(p); w.id = vieja.id; w.fichaUrl = vieja.fichaUrl; w.fotoUrl = vieja.fotoUrl; w.descripcion = vieja.descripcion; w.precioOculto = vieja.precioOculto; w.precioOcultoDe = vieja.precioOcultoDe; w.actualizadaEn = d.reloj.ahora(); listas.add(w); }
        }
        Map<String, Long> cuenta = new LinkedHashMap<>(); for (String a : List.of("NUEVA", "CAMBIA", "IGUAL", "OMITIDA", "ERROR")) cuenta.put(a, r.stream().filter(x -> x.accion.equals(a)).count());
        return new Plan(fs.size(), cuenta, avisos, sinAlta, huella(r, listas), r);
    }
    /** Pasa la fila a la propiedad; devuelve el error, si hay. */
    private static String llenar(Propiedad p, Map<String, String> f, String estado, List<String> notas, BigDecimal confirmado) {
        String op = v(f, "operación").toUpperCase(), tipo = v(f, "subtipo").isEmpty() ? v(f, "tipo") : v(f, "subtipo"), colonia = v(f, "colonia"), ciudad = v(f, "municipio / ciudad"); BigDecimal precio = numero(f, "precio");
        if (!op.matches("VENTA|RENTA")) return "Sin operación (venta o renta)";
        if (tipo.isEmpty() || tipo.length() > 60) return "Sin tipo de propiedad";
        if (colonia.isEmpty() && ciudad.isEmpty()) return "Sin ubicación";
        if (precio == null || precio.signum() <= 0) return "Sin precio";
        if (!v(f, "moneda").equalsIgnoreCase("MXN")) return "Solo se admiten precios en pesos";
        long[] rango = PRECIOS.get(op);
        if (precio.compareTo(BigDecimal.valueOf(rango[0])) < 0 || precio.compareTo(BigDecimal.valueOf(rango[1])) > 0 && (confirmado == null || precio.compareTo(confirmado) != 0)) return "Precio fuera de lo normal para " + op.toLowerCase() + ": corríjalo en 21Online o captúrela a mano";
        p.clave = v(f, "clave"); p.operacion = op; p.tipo = tipo; p.estado = estado; p.precio = precio.setScale(2, RoundingMode.HALF_UP);
        p.zona = corta(Stream.of(colonia, ciudad).filter(s -> !s.isEmpty()).distinct().collect(Collectors.joining(", ")), 120); p.titulo = corta(tipo + " en " + op.toLowerCase() + " en " + (colonia.isEmpty() ? ciudad : colonia), 200);
        BigDecimal rec = numero(f, "recámaras"), ban = numero(f, "baños"), medios = numero(f, "medios baños"), con = numero(f, "m² construcción"), ter = numero(f, "m² terreno"), est = numero(f, "estacionamientos");
        if (rec != null && rec.compareTo(BigDecimal.valueOf(20)) > 0) notas.add("Recámaras fuera de lo normal: no se guardan"); else if (rec != null && rec.signum() > 0) p.recamaras = rec.intValue();
        if (ban != null && ban.signum() > 0 && ban.compareTo(BigDecimal.valueOf(20)) <= 0) p.banos = ban.add(medios == null || medios.compareTo(BigDecimal.TEN) > 0 ? BigDecimal.ZERO : medios.multiply(new BigDecimal("0.5"))).setScale(1, RoundingMode.HALF_UP);
        boolean suelo = tipo.toLowerCase().startsWith("terreno");       // un cuarto de 21 m² no es la medida del terreno
        p.superficieM2 = Stream.of(Optional.ofNullable(suelo ? ter : con), Optional.ofNullable(suelo ? con : ter)).flatMap(Optional::stream).filter(x -> x.signum() > 0 && x.precision() - x.scale() <= 10).findFirst().map(x -> x.setScale(2, RoundingMode.HALF_UP)).filter(x -> x.signum() > 0).orElse(null);
        List<String> c = new ArrayList<>();
        if (con != null && con.signum() > 0) c.add("Construcción: " + texto(con) + " m²."); if (ter != null && ter.signum() > 0) c.add("Terreno: " + texto(ter) + " m²."); if (est != null && est.signum() > 0 && est.compareTo(BigDecimal.valueOf(99)) <= 0) c.add("Estacionamientos: " + est.intValue() + ".");
        p.caracteristicas = String.join(" ", c);
        return null;
    }
    private static List<Cambio> cambios(Propiedad a, Propiedad b) {
        List<Cambio> r = new ArrayList<>();
        Object[][] xs = {{"Clave", a.clave, b.clave}, {"Operación", a.operacion, b.operacion}, {"Tipo", a.tipo, b.tipo}, {"Zona", a.zona, b.zona}, {"Precio", a.precio, b.precio}, {"Estado", a.estado, b.estado}, {"Recámaras", a.recamaras, b.recamaras}, {"Baños", a.banos, b.banos},
                {"Superficie", a.superficieM2, b.superficieM2}, {"Características", a.caracteristicas, b.caracteristicas}, {"Asesor", a.captadorId, b.captadorId}, {"ID de 21Online", a.origenId, b.origenId}};
        for (Object[] x : xs) { String antes = texto(x[1]), despues = texto(x[2]); if (!antes.equals(despues)) r.add(new Cambio((String) x[0], antes, despues)); }
        return r;
    }
    private static Propiedad copia(Propiedad a) {
        Propiedad p = new Propiedad(); p.id = a.id; p.origenId = a.origenId; p.clave = a.clave; p.titulo = a.titulo; p.operacion = a.operacion; p.tipo = a.tipo; p.zona = a.zona; p.moneda = a.moneda; p.estado = a.estado; p.caracteristicas = a.caracteristicas;
        p.fichaUrl = a.fichaUrl; p.fotoUrl = a.fotoUrl; p.descripcion = a.descripcion; p.precioOculto = a.precioOculto; p.precioOcultoDe = a.precioOcultoDe; p.precio = a.precio; p.banos = a.banos; p.superficieM2 = a.superficieM2; p.recamaras = a.recamaras; p.captadorId = a.captadorId; p.prueba = a.prueba; p.actualizadaEn = a.actualizadaEn;
        return p;
    }
    private static String huella(List<Renglon> r, List<Propiedad> ps) {
        StringBuilder s = new StringBuilder(r.toString());
        for (Propiedad p : ps) s.append(p.id).append(cambios(new Propiedad(), p)).append(p.titulo);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.toString().getBytes(StandardCharsets.UTF_8))); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static Map<String, Long> veces(List<Map<String, String>> fs, java.util.function.Function<Map<String, String>, String> f) { return fs.stream().collect(Collectors.groupingBy(f, Collectors.counting())); }
    /** Solo cuentan las vigentes con calle; las demás no se comparan entre sí. */
    private static String lugar(Map<String, String> f) {
        return !VIGENTES.contains(ESTADOS.getOrDefault(v(f, "estado").toLowerCase(), "")) || v(f, "calle").isEmpty() ? v(f, "id") : llano(String.join("|", v(f, "calle"), v(f, "número"), v(f, "interior"), v(f, "colonia"), v(f, "operación")));
    }
    private static String v(Map<String, String> f, String k) { return f.getOrDefault(k, ""); }
    private static BigDecimal numero(Map<String, String> f, String k) { try { return v(f, k).isEmpty() || v(f, k).length() > 40 ? null : new BigDecimal(v(f, k)); } catch (NumberFormatException e) { return null; } }
    private static String texto(Object x) { return x == null ? "" : x instanceof BigDecimal n ? n.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : x.toString(); }
    private static String corta(String s, int n) { return s.substring(0, Math.min(n, s.length())); }
    static String llano(String s) { return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase().replaceAll("\\s+", " ").strip(); }
}
