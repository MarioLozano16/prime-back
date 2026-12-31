package com.jlprime.api.c21;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.slf4j.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.*;
import tools.jackson.databind.*;

/** Lee las fichas públicas del sitio de la oficina, que publica 21Online. El ID es el mismo del Excel, así que nada se duplica. No guarda calles ni datos de personas. */
@Component
public class Portal {
    private static final Logger LOG = LoggerFactory.getLogger(Portal.class);
    private static final Duration CADA = Duration.ofHours(6); private static final int MAXIMO = 1000;
    private static final Pattern LOC = Pattern.compile("<loc>\\s*([^<\\s]+/propiedad/([A-Za-z0-9-]{1,40}))\\s*</loc>"), DATOS = Pattern.compile("<script type=\"application/ld\\+json\"[^>]*>(.*?)</script>", Pattern.DOTALL),
            ID = Pattern.compile("/properties/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})/"), TIPO = Pattern.compile("\\b(Activo|Activa|Apartado|Apartada|Pendiente) (\\p{Lu}[\\p{L} /]{2,40}?) (Venta|Renta)\\b");
    private static final Map<String, long[]> PRECIOS = Map.of("VENTA", new long[]{100_000, 300_000_000}, "RENTA", new long[]{1_000, 1_000_000});
    /** Una ficha ya leída. */
    public record Ficha(Propiedad p, List<String> fotos) { }

    private final Cloudinary fotos; private final String sitio; private final Repos.Propiedades propiedades; private final Importador importador; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj; private final RestClient http;
    private final ObjectMapper json = new ObjectMapper(); private Instant proxima = Instant.EPOCH; private Map<String, String> publicadas = Map.of();
    public Portal(Config cfg, Repos.Propiedades propiedades, Importador importador, JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj, Cloudinary fotos) {
        this.fotos = fotos;
        this.sitio = Config.vacio(cfg.sitio()) ? "" : cfg.sitio().replaceAll("/+$", ""); this.propiedades = propiedades; this.importador = importador; this.jdbc = jdbc; this.tx = tx; this.reloj = reloj;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build()); f.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().requestFactory(f).defaultHeader("User-Agent", "JLPrimeCRM/1.0").build();
    }
    /** Solo los enlaces públicos: los datos y las fotos vienen de la API oficial. */
    public void vuelta() {
        if (sitio.isEmpty()) return;
        if (!reloj.ahora().isBefore(proxima)) {
            Instant inicio = reloj.ahora(); proxima = inicio.plus(CADA);
            try { publicadas = Map.copyOf(mapa(sitio)); LOG.info("Sitio de la oficina: {} enlaces", publicadas.size()); }
            catch (HttpClientErrorException.Forbidden e) { proxima = inicio.plus(CADA.multipliedBy(4)); importador.anotar("SITIO", inicio, false, "El sitio no permite que un servidor lea su lista de enlaces; hay que pedir el permiso a 21Online"); }      // se respeta: un intento al día
            catch (RuntimeException e) { importador.anotar("SITIO", inicio, false, e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName()); }
        }
        enlazar();
    }
    private Map<String, String> mapa(String base) {
        Map<String, String> fichas = new LinkedHashMap<>(); for (Matcher m = LOC.matcher(bajar(base + "/sitemap.xml")); m.find(); ) if (m.group(1).startsWith(base + "/")) fichas.put(m.group(2), m.group(1));
        if (fichas.isEmpty() || fichas.size() > MAXIMO) throw new Cliente21.Error("El sitio trae " + fichas.size() + " fichas"); return fichas;
    }
    /** Lectura completa de las fichas: ya no corre sola. */
    public void sincronizar(String base, long pausa) {
        Instant inicio = reloj.ahora(); int nuevas = 0, cambian = 0, iguales = 0, fallan = 0; Map<String, Integer> fuera = new TreeMap<>();
        try {
            Map<String, String> fichas = mapa(base);
            publicadas = Map.copyOf(fichas);
            for (var e : fichas.entrySet()) {
                try {
                    Ficha f = leer(bajar(e.getValue()), e.getKey(), e.getValue());
                    String r = tx.execute(t -> guardar(f)); if (r.equals("NUEVA")) nuevas++; else if (r.equals("CAMBIA")) cambian++; else iguales++;
                } catch (IllegalArgumentException x) { fuera.merge(x.getMessage(), 1, Integer::sum);
                } catch (HttpClientErrorException.Forbidden | HttpClientErrorException.TooManyRequests x) {       // el sitio no lo permite: se respeta y no se insiste
                    throw new Cliente21.Error("El sitio no permite que un servidor lea sus fichas; hay que pedir el permiso a 21Online. Solo se usan los enlaces");
                } catch (RuntimeException x) { fallan++; LOG.warn("Ficha {}: {}", e.getKey(), x.getClass().getSimpleName()); }
                Thread.sleep(pausa);
            }
            boolean bien = fallan * 5 <= fichas.size();
            int retiradas = bien ? retirar(base, fichas.values()) : 0;
            String r = fichas.size() + " fichas: " + nuevas + " nuevas, " + cambian + " con cambios, " + iguales + " iguales, " + retiradas + " retiradas, " + fallan + " con error, omitidas " + fuera;
            LOG.info("Sitio de la oficina: {}", r); importador.anotar("SITIO", inicio, bien, r);
        } catch (InterruptedException e) { Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            String m = e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); LOG.error("Sitio de la oficina: {}", m); importador.anotar("SITIO", inicio, false, m);
        }
    }
    /** A las importadas del Excel les pone el enlace a su ficha pública, donde están las fotos. */
    public int enlazar() {
        List<Propiedad> ps = propiedades.findAll().stream().filter(p -> !p.prueba && p.fichaUrl == null && publicadas.containsKey(p.clave.replaceAll("--\\d+$", ""))).toList();
        ps.forEach(p -> p.fichaUrl = publicadas.get(p.clave.replaceAll("--\\d+$", ""))); propiedades.saveAll(ps); if (!ps.isEmpty()) LOG.info("Sitio de la oficina: {} propiedades enlazadas a su ficha", ps.size());
        return ps.size();
    }
    private String bajar(String url) { String s = http.get().uri(java.net.URI.create(url)).retrieve().body(String.class); return s == null ? "" : s; }

    /** Lo que ya no está publicado deja de ofrecerse, sin borrarse. */
    private int retirar(String base, Collection<String> vivas) {
        List<Propiedad> ps = propiedades.findAll().stream().filter(p -> !p.prueba && p.origenId != null && p.estado.equals("ACTIVA") && p.fichaUrl != null && p.fichaUrl.startsWith(base + "/propiedad/") && !vivas.contains(p.fichaUrl)).toList();
        ps.forEach(p -> { p.estado = "PENDIENTE"; p.actualizadaEn = reloj.ahora(); }); propiedades.saveAll(ps); return ps.size();
    }

    /** IllegalArgumentException: la ficha se entiende, pero no debe ofrecerse. */
    Ficha leer(String html, String clave, String url) {
        Map<String, JsonNode> g = new HashMap<>();
        for (Matcher m = DATOS.matcher(html); m.find(); ) for (JsonNode x : json.readTree(m.group(1)).path("@graph")) { String id = x.path("@id").asString(""); g.putIfAbsent(id.substring(id.indexOf('#') + 1), x); }
        JsonNode l = g.get("listing"), casa = g.get("place"), oferta = g.get("offer");
        if (l == null || casa == null || oferta == null) throw new IllegalArgumentException("Sin datos");
        List<String> fotos = new ArrayList<>(); for (JsonNode x : l.path("image")) if (x.asString("").startsWith("https://")) fotos.add(x.asString("")); if (fotos.isEmpty() && l.path("image").asString("").startsWith("https://")) fotos.add(l.path("image").asString(""));
        Matcher id = ID.matcher(String.join(" ", fotos)); if (!id.find()) throw new IllegalArgumentException("Sin fotos");
        Propiedad p = new Propiedad(); p.origenId = id.group(1); p.clave = clave; p.fichaUrl = url; p.fotoUrl = fotos.getFirst();
        String negocio = oferta.path("businessFunction").asString(""); p.operacion = negocio.endsWith("#Sell") ? "VENTA" : negocio.endsWith("#LeaseOut") ? "RENTA" : null;
        if (p.operacion == null) throw new IllegalArgumentException("Sin operación");
        if (!oferta.path("priceCurrency").asString("").equals("MXN")) throw new IllegalArgumentException("Precio en otra moneda");
        p.precio = numero(oferta.path("price")); long[] r = PRECIOS.get(p.operacion);
        if (p.precio == null || p.precio.compareTo(BigDecimal.valueOf(r[0])) < 0 || p.precio.compareTo(BigDecimal.valueOf(r[1])) > 0) throw new IllegalArgumentException("Precio fuera de lo normal");
        p.precio = p.precio.setScale(2, RoundingMode.HALF_UP);
        p.titulo = corta(limpio(l.path("name").asString("")), 200); p.descripcion = corta(limpio(l.path("description").asString("")), 4000);
        JsonNode dir = casa.path("address"); p.zona = corta(String.join(", ", java.util.stream.Stream.of(dir.path("addressLocality").asString(""), dir.path("addressRegion").asString("")).filter(s -> !s.isBlank()).distinct().toList()), 120);
        if (p.titulo.isEmpty() || p.zona.isEmpty()) throw new IllegalArgumentException("Sin título o ubicación");
        String visible = html.replaceAll("(?s)<script.*?</script>|<style.*?</style>", " ").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " "); Matcher t = TIPO.matcher(visible);
        boolean hay = t.find(); JsonNode camino = g.containsKey("breadcrumb") ? g.get("breadcrumb").at("/itemListElement/2/name") : json.missingNode();
        p.tipo = hay ? t.group(2) : camino.asString("").isBlank() ? "Inmueble" : corta(camino.asString(""), 60); p.estado = !hay || t.group(1).startsWith("Activ") ? "ACTIVA" : t.group(1).startsWith("Apart") ? "EN_CONTRATO" : "PENDIENTE";
        BigDecimal con = numero(casa.at("/floorSize/value")), rec = numero(casa.path("numberOfBedrooms")), ban = numero(casa.path("numberOfFullBathrooms")), medios = numero(casa.path("numberOfPartialBathrooms")), ter = null, est = null;
        for (JsonNode x : casa.path("additionalProperty")) switch (x.path("propertyID").asString("")) { case "lotSize" -> ter = numero(x.path("value")); case "parkingSpaces" -> est = numero(x.path("value")); default -> { } }
        if (entre(rec, 20)) p.recamaras = rec.intValue(); if (entre(ban, 20)) p.banos = ban.add(entre(medios, 10) ? medios.multiply(new BigDecimal("0.5")) : BigDecimal.ZERO).setScale(1, RoundingMode.HALF_UP);
        BigDecimal sup = p.tipo.toLowerCase().startsWith("terreno") && entre(ter, 100_000_000) ? ter : entre(con, 100_000_000) ? con : entre(ter, 100_000_000) ? ter : null; p.superficieM2 = sup == null ? null : sup.setScale(2, RoundingMode.HALF_UP);
        List<String> c = new ArrayList<>(); if (entre(con, 100_000_000)) c.add("Construcción: " + llano(con) + " m²."); if (entre(ter, 100_000_000)) c.add("Terreno: " + llano(ter) + " m²."); if (entre(est, 99)) c.add("Estacionamientos: " + est.intValue() + ".");
        p.caracteristicas = String.join(" ", c);
        return new Ficha(p, fotos);
    }
    private static BigDecimal numero(JsonNode x) { try { String s = x.asString(""); return s.isEmpty() || s.length() > 20 ? null : new BigDecimal(s); } catch (RuntimeException e) { return null; } }
    private static boolean entre(BigDecimal n, long max) { return n != null && n.signum() > 0 && n.compareTo(BigDecimal.valueOf(max)) <= 0; }
    private static String llano(BigDecimal n) { return n.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
    private static String corta(String s, int n) { return s.substring(0, Math.min(n, s.length())); }
    /** Sin etiquetas, correos, enlaces ni teléfonos: a veces los asesores los escriben en la descripción. */
    static String limpio(String s) { return s.replaceAll("<[^>]+>", " ").replaceAll("https?://\\S+|www\\.\\S+|\\S+@\\S+\\.\\w+", "").replaceAll("(?<![\\d$,.])\\+?\\(?\\d(?:[ .()-]{0,2}\\d){9,12}(?!\\d)", "").replaceAll("[ \\t]+", " ").replaceAll("\\s*\\n\\s*", "\n").strip(); }

    private String guardar(Ficha f) {
        Propiedad n = f.p, p = jdbc.query("select id from propiedad where origen_id = ? and not prueba", (rs, i) -> rs.getLong(1), n.origenId).stream().findFirst().flatMap(propiedades::findById)
                .or(() -> propiedades.findByClaveIgnoreCase(n.clave).filter(x -> !x.prueba && x.origenId == null)).orElse(null);
        String r = "IGUAL";
        if (p == null) {
            if (propiedades.findByClaveIgnoreCase(n.clave).isPresent()) throw new IllegalArgumentException("La clave ya la usa otra propiedad");
            n.actualizadaEn = reloj.ahora(); p = propiedades.save(n); r = "NUEVA";
        } else {
            String antes = huella(p);
            p.origenId = n.origenId; p.titulo = n.titulo; p.descripcion = n.descripcion; p.operacion = n.operacion; p.tipo = n.tipo; p.precio = n.precio; p.estado = n.estado; p.fichaUrl = n.fichaUrl; p.caracteristicas = n.caracteristicas;
            p.recamaras = n.recamaras; p.banos = n.banos; p.superficieM2 = n.superficieM2;
            if (!p.zona.toLowerCase().contains(n.zona.split(",")[0].toLowerCase())) p.zona = n.zona;       // la del Excel trae la colonia: se conserva
            if (!antes.equals(huella(p))) { p.actualizadaEn = reloj.ahora(); r = "CAMBIA"; }
        }
        Long id = p.id;
        propiedades.saveAndFlush(p); fotos.registrar(id, f.fotos);
        return r;
    }
    private static String huella(Propiedad p) { return String.join("|", p.titulo, p.descripcion, p.operacion, p.tipo, p.zona, p.estado, p.precio.toPlainString(), p.caracteristicas, String.valueOf(p.fichaUrl), String.valueOf(p.recamaras), p.banos == null ? "" : llano(p.banos), p.superficieM2 == null ? "" : llano(p.superficieM2)); }
}
