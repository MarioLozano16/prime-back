package com.jlprime.api.c21;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * APAGADA: la fuente oficial es Espejo21. Solo corre si alguien pone C21_LEGACY_ENABLED=true, y entonces cada día sale un aviso a Dirección.
 * API oficial de la plataforma anterior de 21Online (/api/docs). De ahí salen descripción y fotos, solo de propiedades activas que ya tenemos.
 * Precio y estado NO: esa plataforma tiene en promoción muchas que la nueva ya canceló.
 */
@Component
public class Anterior {
    private static final Logger LOG = LoggerFactory.getLogger(Anterior.class); private static final int PAGINAS = 60; private static final Duration CADA = Duration.ofHours(6);
    private final Config.C21 cfg; private final Cliente21 cliente; private final Repos.Propiedades propiedades; private final Cloudinary fotos; private final Importador importador; private final TransactionTemplate tx; private final Reloj reloj; private final Espejo21 espejo;
    private final Set<Long> vistas = new HashSet<>(); private Instant limpia = Instant.EPOCH, hasta = Instant.EPOCH; private boolean probada; private int recortadas;
    public Anterior(Config cfg, Cliente21 cliente, Repos.Propiedades propiedades, Cloudinary fotos, Importador importador, TransactionTemplate tx, Reloj reloj, Espejo21 espejo) {
        this.espejo = espejo;
        this.cfg = cfg.c21(); this.cliente = cliente; this.propiedades = propiedades; this.fotos = fotos; this.importador = importador; this.tx = tx; this.reloj = reloj;
    }
    public void vuelta() { if (cfg.faltan().isEmpty() && !reloj.ahora().isBefore(hasta)) completar(cliente); }
    public void completar(Cliente21 api) {
        Instant inicio = reloj.ahora(); if (inicio.isAfter(limpia.plus(CADA))) { vistas.clear(); limpia = inicio; }
        List<Propiedad> ps = propiedades.findAll().stream().filter(p -> !p.prueba && p.estado.equals("ACTIVA") && p.clave.matches("\\d{4,9}--\\d+") && !vistas.contains(p.id)).toList(); if (ps.isEmpty()) { if (vistas.isEmpty()) probar(api); return; }
        int halladas = 0, conFotos = 0; recortadas = 0; Set<String> raras = new TreeSet<>();
        try {
            // Se recorren las páginas de la oficina: ahí la clave llega vacía, así que se une por el identificador, que es el número de nuestra clave, o porque todos sus datos coinciden.
            Map<String, JsonNode> leidas = new LinkedHashMap<>();
            for (int pagina = 1; pagina <= PAGINAS; pagina++) {
                Map<String, String> q = new LinkedHashMap<>(); q.put("page", "" + pagina); q.put("status", "enPromocion"); q.put("idAfiliados", cfg.officeId());
                JsonNode r = api.leer("/api/propiedades", q); boolean nueva = false;
                for (JsonNode x : r.isArray() ? r : r.path("hydra:member")) nueva |= leidas.putIfAbsent(x.path("id").asString("") + "/" + x.path("clave").asString(""), x) == null;
                if (!nueva) break;                               // página vacía o repetida: se acabó
            }
            Map<Long, JsonNode> son = new LinkedHashMap<>(); Map<String, Integer> por = new TreeMap<>();
            for (Propiedad p : ps) {
                String n = p.clave.replaceAll("--.*", "");
                for (String campo : List.of("id", "clave")) {
                    JsonNode x = leidas.values().stream().filter(z -> n.equals(numero(z.path(campo).asString("")))).findFirst().orElse(null);
                    if (x != null) { son.put(p.id, x); por.merge(campo, 1, Integer::sum); break; }
                }
            }
            for (Propiedad p : ps) if (!son.containsKey(p.id)) {
                List<JsonNode> xs = leidas.values().stream().filter(x -> igual(p, x)).toList();
                if (xs.size() == 1 && !son.containsValue(xs.getFirst()) && ps.stream().filter(o -> igual(o, xs.getFirst())).count() == 1) { son.put(p.id, xs.getFirst()); por.merge("datos", 1, Integer::sum); }
            }
            for (var e : son.entrySet()) { halladas++; if (guardar(e.getKey(), e.getValue(), raras)) conFotos++; }
            LOG.info("21Online, fotos: {} fichas leídas, identificadores {}; unidas por {}", leidas.size(), rango(leidas.values()), por);
            ps.forEach(p -> vistas.add(p.id));
            String m = ps.size() + " consultadas, " + halladas + " encontradas, " + conFotos + " con fotos, " + recortadas + " descripciones sin su precio o disponibilidad vieja; activas sin fotos: " + fotos.sinFotos(); LOG.info("21Online, fotos y descripción: {}{}", m, raras.isEmpty() ? "" : ". Rutas de foto sin dirección completa: " + raras); importador.anotar("FOTOS", inicio, true, m);
        } catch (RuntimeException e) {
            hasta = reloj.ahora().plus(Duration.ofMinutes(30)); String m = e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); LOG.error("21Online, fotos y descripción: {}", m); importador.anotar("FOTOS", inicio, false, m);
        }
    }
    /** «613682», «613682--656» o «656-613682»: el número de la propiedad es el mismo. */
    private String numero(String clave) { return Pattern.compile("\\d{4,9}").matcher(clave).results().map(m -> m.group()).filter(n -> !n.equals(cfg.officeId())).findFirst().orElse(""); }
    /** La misma propiedad sin duda: operación, precio, superficie y colonia iguales. */
    private static boolean igual(Propiedad p, JsonNode x) {
        java.math.BigDecimal precio = cifra(x, p.operacion.equals("VENTA") ? "precioVenta" : "precioRenta"); String colonia = llano(x.path("colonia").asString(""));
        return p.superficieM2 != null && precio != null && precio.compareTo(p.precio) == 0 && colonia.length() > 2 && llano(p.zona).contains(colonia)
                && java.util.stream.Stream.of("m2C", "m2T").map(k -> cifra(x, k)).anyMatch(m -> m != null && m.subtract(p.superficieM2).abs().doubleValue() < 1);
    }
    private static java.math.BigDecimal cifra(JsonNode x, String k) { try { java.math.BigDecimal n = new java.math.BigDecimal(x.path(k).asString("").replace(",", "").strip()); return n.signum() > 0 ? n : null; } catch (NumberFormatException e) { return null; } }
    private static String llano(String t) { return java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase().replaceAll("\\s+", " ").strip(); }
    private static String rango(Collection<JsonNode> xs) { LongSummaryStatistics n = xs.stream().map(x -> x.path("id").asString("")).filter(i -> i.matches("\\d{1,15}")).mapToLong(Long::parseLong).summaryStatistics(); return n.getCount() == 0 ? "sin número" : n.getMin() + " a " + n.getMax(); }
    private static final Pattern VIEJO = Pattern.compile("(?iu)\\$|\\b(precio|pesos|mxn|m\\.?n\\.?|mdp|mill[oó]n(es)?|usd|d[oó]lares|oferta|descuento|rebajad[oa]|remate|vendid[oa]|apartad[oa]|rentad[oa]|(no )?disponible|disponibilidad)\\b|\\b\\d{1,3}([.,]\\d{3}){2,}");
    /** Precio, disponibilidad y operación mandan los de hoy: la frase vieja que hable de eso se quita completa. */
    static String vigente(String d, String operacion) {
        Pattern otra = Pattern.compile(operacion.equals("VENTA") ? "(?iu)\\b(en|se) renta\\b" : "(?iu)\\b(en venta|se vende)\\b");
        return Arrays.stream(d.split("(?<=[.!?;])\\s+|\\n")).map(String::strip).filter(f -> !f.isEmpty() && !VIEJO.matcher(f).find() && !otra.matcher(f).find()).collect(java.util.stream.Collectors.joining("\n"));
    }
    /** Sin inventario todavía: al menos se sabe si la llave sirve. No guarda nada. */
    private void probar(Cliente21 api) {
        if (probada) return; probada = true;
        try { JsonNode r = api.leer("/api/propiedades", Map.of("page", "1", "status", "enPromocion", "idAfiliados", cfg.officeId())); LOG.info("21Online, llave: bien; la primera página trae {} propiedades", (r.isArray() ? r : r.path("hydra:member")).size()); }
        catch (RuntimeException e) { LOG.error("21Online, llave: {}", e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName()); }
    }
    private boolean guardar(Long id, JsonNode x, Set<String> raras) {
        List<JsonNode> fs = new ArrayList<>(); x.path("fotos").forEach(fs::add); fs.sort(Comparator.comparingInt(f -> f.path("orden").asInt(999)));
        List<String> urls = new ArrayList<>();
        for (JsonNode f : fs) { String u = f.path("path").asString(""); if (u.startsWith("https://")) { if (!urls.contains(u)) urls.add(u); } else raras.add(u.replaceAll("[0-9a-fA-F]{8,}", "H").replaceAll("\\d+", "N")); }
        String d = Portal.limpio(x.path("descripcion").asString("")), v = vigente(d, propiedades.findById(id).orElseThrow().operacion); if (!v.equals(d)) recortadas++; d = v; List<String> mas = new ArrayList<>();
        if (x.path("alberca").asBoolean(false)) mas.add("Con alberca."); if (x.path("mascotas").asBoolean(false)) mas.add("Acepta mascotas."); if (x.path("aceptaCreditos").asBoolean(false)) mas.add("Acepta créditos.");
        String texto = (d + "\n" + String.join(" ", mas)).strip(), desc = texto.substring(0, Math.min(4000, texto.length()));
        tx.executeWithoutResult(t -> {
            Propiedad p = propiedades.findById(id).orElseThrow(); if (!desc.isEmpty() && !espejo.trae(p.clave)) p.descripcion = desc; p.precioOculto = x.path("ocultarPrecioInternet").asBoolean(false); p.precioOcultoDe = "API_ANTERIOR"; propiedades.saveAndFlush(p);
            if (!urls.isEmpty()) fotos.registrar(id, urls);
        });
        return !urls.isEmpty();
    }
}
