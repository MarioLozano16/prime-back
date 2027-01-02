package com.jlprime.api.asignacion;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.math.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Qué propiedad pidió quien escribe. Solo da una clave cuando la nombró; si la describió, sugiere y decide una persona. */
@Component
public class Identificador {
    /** clave: solo con ALTA. candidatas: las que coinciden cuando no es seguro. */
    public record Hallazgo(String clave, String confianza, String origen, List<String> candidatas, String duda) {
        static final Hallazgo NADA = new Hallazgo(null, null, null, List.of(), null);
        static Hallazgo es(String clave, String origen) { return new Hallazgo(clave, "ALTA", origen, List.of(), null); }
        static Hallazgo duda(List<String> cs, String origen, String que) { return new Hallazgo(null, cs.size() == 1 ? "MEDIA" : "BAJA", origen, cs, que); }
    }
    private static final int VARIAS = 5;
    private static final Duration OPCIONES = Duration.ofDays(30);
    private static final Pattern SUELTO = Pattern.compile("(?<![\\d$.,/+-])\\d{4,12}(?![\\d/]|[.,-]\\d| ?(?:pesos|mil|mdp|millon|m2|metros))"),
        COSA = Pattern.compile("(?:casa|casita|depa|depto|departamento|penthouse|loft|terreno|lote|predio|edificio|local|oficina|despacho|consultorio|bodega|nave|hotel|rancho|quinta|villa|propiedad|inmueble)"),
        UNA_EN_PARTICULAR = Pattern.compile("\\b(?:la|el|esta|este|esa|ese|dicha|dicho|su) " + COSA + "\\b|\\b(?:sigue|esta|aun|todavia)\\b[^.?!]{0,25}\\bdisponible\\b|\\b(?:la|el) que (?:anuncian|publicaron|tienen|vi|sale|aparece)\\b|\\b(?:anuncio|publicacion)\\b"),
        BUSCA = Pattern.compile("\\b(?:busco|buscando|busca|necesito|que (?:casas|propiedades|opciones|terrenos|departamentos)|tiene[ns]? (?:casas|propiedades|opciones|terrenos|departamentos|algo))\\b"),
        LUGAR = Pattern.compile("\\b(?:la|el|opcion)(?: opcion)?(?: numero)? (primera|primero|segunda|segundo|tercera|tercero|cuarta|cuarto|quinta|ultima|ultimo|[1-9])\\b(?! (?:vez|visita|recamara|cita|piso|planta|semana|millon|mdp|mil|de " + "(?:enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre))|[.,:]\\d| ?(?:am|pm)\\b)"),
        COMPARTIDA = Pattern.compile("\\b(?:la|el|las|los) que me (?:mando|mandaste|mandaron|envio|enviaste|enviaron|compartio|compartiste|compartieron|paso|pasaste|pasaron|recomendo|recomendaron)\\b"),
        CUARTOS = Pattern.compile("\\b(\\d{1,2}|una|dos|tres|cuatro|cinco|seis) (?:recamara|habitacion|cuarto|rec\\b)"), METROS = Pattern.compile("\\b(\\d{2,6}) ?(?:m2|mts|metros)");
    private static final List<String> LUGARES = List.of("primer", "segund", "tercer", "cuart", "quint"), NUMEROS = List.of("una", "dos", "tres", "cuatro", "cinco", "seis"), TIENE = List.of("alberca", "jacuzzi", "elevador", "roof garden", "vigilancia", "jardin", "chimenea", "un nivel", "una planta");
    private final JdbcTemplate jdbc; private final Repos.Propiedades propiedades; private final Datos d;
    public Identificador(JdbcTemplate jdbc, Repos.Propiedades propiedades, Datos d) { this.jdbc = jdbc; this.propiedades = propiedades; this.d = d; }

    /**
     * Lo que dijo alguien al escribir, por cualquier canal: solo la clave de la propiedad y si se vio completo, nunca el mensaje.
     * quien: su teléfono a diez dígitos, su correo o su identificador de Instagram o Messenger. Repetirlo no lo duplica.
     */
    public void anota(String id, String conversacion, String quien, String texto, JsonNode meta, String red, Instant en, Instant ya) {
        JsonNode ref = meta.path("referral"); String toco = meta.at("/referredProduct/product_retailer_id").asString("").strip();
        String anuncio = String.join(" ", ref.path("headline").asString(""), ref.path("body").asString(""), ref.path("source_url").asString(""), ref.path("ref").asString(""), ref.at("/ads_context_data/ad_title").asString(""), meta.at("/ad/name").asString("")).strip();
        String nombre = corto(meta.at("/ad/name"), ref.path("headline")); aprende(nombre); boolean ve = !texto.isBlank() || !anuncio.isBlank() || !toco.isEmpty(), deAnuncio = ref.isObject() || !meta.path("ad").isMissingNode(); Hallazgo h = de(texto, toco, anuncio, quien, en); String origen = h.origen() != null ? h.origen() : deAnuncio ? "ANUNCIO" : null, liga = plataforma(ref.path("source_url").asString(""));
        String duda = quien == null ? "Sin teléfono: no se puede unir al prospecto" : !ve ? "No traía texto" : h.duda() != null && (!deAnuncio || !h.candidatas().isEmpty()) ? h.duda() : h.clave() == null && !toco.isEmpty() ? "Tocó un producto del catálogo que no está en el inventario" : h.clave() == null && deAnuncio ? "Vino de un anuncio que no dice qué propiedad" : null;
        jdbc.update("insert into zernio_evento(id, tipo, conversacion, telefono, clave, origen, dudas, dicho_en, recibido_en, anuncio, anuncio_nombre, campana, confianza, candidatas, plataforma) values (?, 'message.received', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, string_to_array(?, ','), ?) on conflict (id) do nothing", id, conversacion, quien, h.clave(), origen, duda, Timestamp.from(en), Timestamp.from(ya),
            corto(meta.at("/ad/adId"), ref.path("source_id"), meta.at("/ad/platformPostId")), nombre, corto(meta.at("/ad/campaignName"), meta.at("/ad/campaignId")), h.confianza(), h.candidatas().isEmpty() ? null : String.join(",", h.candidatas()), liga == null && deAnuncio ? red : liga);
    }
    /** Solo lo que dice la liga del anuncio; si no viene, no se supone. */
    static String plataforma(String liga) { return liga.matches("(?i)https?://([\\w-]+\\.)*(facebook\\.com|fb\\.me|fb\\.com)(/.*)?") ? "Facebook" : liga.matches("(?i)https?://([\\w-]+\\.)*instagram\\.com(/.*)?") ? "Instagram" : null; }
    /** El primero que traiga algo. */
    private static String corto(JsonNode... xs) { for (JsonNode n : xs) { String s = n.asString("").strip(); if (!s.isEmpty()) return s.substring(0, Math.min(200, s.length())); } return null; }

    /** De lo más seguro a lo menos: la nombró, la tocó en el catálogo, eligió una de las que se le mandaron, el anuncio la nombra, la describió. */
    public Hallazgo de(String texto, String producto, String anuncio, String telefono, Instant en) {
        List<String> dijo = nombradas(texto); if (dijo.size() == 1) return Hallazgo.es(dijo.getFirst(), "MENSAJE");
        if (dijo.size() > 1) return new Hallazgo(null, "BAJA", "MENSAJE", dijo.stream().limit(VARIAS).toList(), "Nombra varias propiedades: " + lista(dijo));
        String toco = producto == null || producto.isBlank() ? null : inventario(producto.strip()); if (toco != null) return Hallazgo.es(toco, "PRODUCTO");
        Hallazgo opcion = opcion(texto, telefono, en); if (opcion != Hallazgo.NADA) return opcion;
        List<String> trae = nombradas(anuncio); if (trae.size() == 1) return Hallazgo.es(trae.getFirst(), "ANUNCIO");
        String t = Lectura.plano(texto); boolean particular = UNA_EN_PARTICULAR.matcher(t).find() && !BUSCA.matcher(t).find();
        if (particular) { List<String> cs = descritas(texto); if (!cs.isEmpty()) return Hallazgo.duda(cs, "MENSAJE", "Por lo que describió podría ser la " + lista(cs) + ": hay que confirmarlo"); }
        if (!anuncio.isBlank()) { List<String> cs = descritas(anuncio); if (!cs.isEmpty()) return Hallazgo.duda(cs, "ANUNCIO", "El anuncio se parece a la " + lista(cs) + ": hay que confirmarlo"); }
        String portal = Lectura.portal(texto); if (portal != null) return Hallazgo.duda(List.of(), "MENSAJE", "Mandó una liga de " + portal + ", que no dice cuál de las propiedades es");
        return particular ? Hallazgo.duda(List.of(), "MENSAJE", "Habla de una propiedad en particular, pero no se sabe cuál") : Hallazgo.NADA;
    }
    private static String lista(List<String> cs) { return String.join(" o la ", cs.stream().map(c -> c.replaceAll("--\\d+$", "")).toList()); }

    /** Las claves que escribió. Un número solo cuenta como clave si está en el inventario. */
    private List<String> nombradas(String texto) {
        if (texto.isBlank()) return List.of(); var son = new LinkedHashMap<String, String>();
        for (String c : Lectura.claves(texto)) if (c.matches("(?i).*\\d{4,}.*|GI-.+")) son.putIfAbsent(unica(c), c);
        for (Matcher m = SUELTO.matcher(texto); m.find(); ) if (!m.group().endsWith("000")) if (inventario(m.group()) != null) son.putIfAbsent(unica(m.group()), m.group());
        return son.entrySet().stream().map(x -> x.getKey().equals(corta(x.getValue())) ? x.getValue() : x.getKey()).toList();
    }
    /** La GI del anuncio y la de la oficina son la misma: cuenta como una sola, con la de la oficina. */
    private String unica(String c) { String k = inventario(c); return corta(k == null ? c : k); }
    private static final Pattern GI = Pattern.compile("(?i)(?<![\\w-])GI-\\d{5,9}(?!\\w)"), PAR = Pattern.compile("(?i)(?<![\\w-])(GI-\\d{5,9})\\s*\\|\\s*(\\d{6})(?!\\w)");
    /** El nombre de nuestros anuncios trae las dos claves. Lo que escriba un cliente no enseña nada. */
    private void aprende(String anuncio) { if (anuncio == null) return; Matcher m = PAR.matcher(anuncio); if (m.find() && inventario(m.group(1)) == null) propiedades.porClave(m.group(2)).filter(p -> !p.prueba).ifPresent(p -> guarda(m.group(1), p.id, "ANUNCIO")); }
    /** Una GI queda verificada cuando alguien escribió solo esa y 21Online la ligó sola, siempre a la misma propiedad. Si ligó dos distintas, deja de estarlo. */
    public void verifica() {
        if (jdbc.update("""
            insert into propiedad_clave as k (clave, propiedad_id, de, verificada_en)
            select x.gi, min(x.casa), '21ONLINE', case when count(distinct x.casa) = 1 then max(x.en) end from (
              select lower(m.gis[1]) gi, p.id casa, m.en from (
                select right(c.telefono, 10) tel, s.en, array(select distinct upper(g[1]) from regexp_matches(s.texto, '(?<![\\w-])(GI-\\d{5,9})(?!\\w)', 'gi') g) gis
                from piloto_mensaje s join piloto_caso c on c.id = s.caso_id where s.autor = 'CLIENTE' and not c.simulado and s.texto ~* 'GI-\\d{5}') m
              join espejo21 e on e.tipo = 'Lead' and e.retirado_en is null and e.telefonos @> array[m.tel] and (e.datos->>'OriginalEntryTimestamp')::timestamptz between m.en - interval '10 minutes' and m.en + interval '10 minutes'
              join propiedad p on not p.prueba and lower(split_part(p.clave, '--', 1)) = lower(e.datos->>'InterestListingKey')
              where cardinality(m.gis) = 1 and not exists (select 1 from espejo21_cambio h where h.tipo = 'Lead' and h.llave = e.llave and h.campo = 'PROPIEDAD')) x
            group by x.gi having count(distinct x.casa) = 1 or exists (select 1 from propiedad_clave y where y.clave = x.gi)
            on conflict (clave) do update set verificada_en = excluded.verificada_en, de = case when excluded.verificada_en is null then k.de else '21ONLINE' end, propiedad_id = case when excluded.verificada_en is null then k.propiedad_id else excluded.propiedad_id end
            where (k.verificada_en is null) <> (excluded.verificada_en is null) or excluded.verificada_en is not null and k.propiedad_id <> excluded.propiedad_id""") > 0) repasa();
    }
    /** Una persona dijo qué promueve el anuncio: desde ahí se conoce también su GI. */
    public void confirma(String anuncio, long propiedad, String quien) {
        if (anuncio == null) return; Matcher m = GI.matcher(anuncio); if (!m.find()) return; String k = m.group(); if (m.find() || propiedades.findByClaveIgnoreCase(k).isPresent()) return; guarda(k, propiedad, quien);
    }
    private void guarda(String clave, long propiedad, String de) {
        if (jdbc.update("insert into propiedad_clave(clave, propiedad_id, de) values (lower(?), ?, ?) on conflict (clave) do update set propiedad_id = excluded.propiedad_id, de = excluded.de where propiedad_clave.propiedad_id <> excluded.propiedad_id and excluded.de <> 'ANUNCIO' and propiedad_clave.verificada_en is null", clave, propiedad, de) > 0) repasa();
    }
    /** Alguien leyó la clave en la ficha de 21Online: vale como verificada. No se le quita a otra propiedad. */
    public void leida(String gi, Propiedad p, String quien) {
        if (jdbc.queryForObject("select count(*) from propiedad_clave where clave = lower(?) and propiedad_id <> ? and verificada_en is not null", Integer.class, gi, p.id) > 0) throw new IllegalArgumentException("La " + gi + " ya está verificada en otra propiedad");
        jdbc.update("update propiedad_clave set verificada_en = null where propiedad_id = ? and clave <> lower(?)", p.id, gi);
        jdbc.update("insert into propiedad_clave(clave, propiedad_id, de, verificada_en) values (lower(?), ?, ?, ?) on conflict (clave) do update set propiedad_id = excluded.propiedad_id, de = excluded.de, verificada_en = excluded.verificada_en", gi, p.id, quien, Timestamp.from(d.reloj.ahora())); repasa();
    }
    /** Lo que quedó sin determinar se vuelve a mirar una vez. Lo anterior al corte no se vuelve a decidir. */
    private void repasa() { jdbc.update("update asignacion set huella = null where estado = 'INFORMACION_INSUFICIENTE' and entro_en >= ?", Timestamp.from(d.corte())); }
    /** La propiedad que nombra un anuncio: [clave, null] si es segura; [null, clave] si su GI no se conoce pero solo una de las capturadas con GI está en esa colonia. */
    public String[] nombra(String anuncio) {
        if (anuncio == null) return new String[2]; List<String> son = nombradas(anuncio); if (son.size() != 1) return new String[2]; String k = inventario(son.getFirst()); if (k != null) return new String[]{k, null};
        if (!GI.matcher(anuncio).find()) return new String[2]; List<String> ya = jdbc.queryForList("select p.clave from propiedad_clave k join propiedad p on p.id = k.propiedad_id", String.class);
        List<String> cs = propiedades.findAll().stream().filter(p -> !p.prueba && p.estado.equals("ACTIVA") && p.clave.startsWith("GI-") && !ya.contains(p.clave) && enZona(p, anuncio)).map(p -> p.clave).toList(); return new String[]{null, cs.size() == 1 ? cs.getFirst() : null};
    }
    private static String corta(String c) { return c.replaceAll("--\\d+$", "").toLowerCase(); }
    private String inventario(String c) { return propiedades.porClave(c.replaceAll("--\\d+$", "")).filter(p -> !p.prueba).map(p -> p.clave).orElse(null); }

    /** «La segunda» es el lugar dentro de lo último que se le mandó; «la 2», el número que vio. */
    private Hallazgo opcion(String texto, String telefono, Instant en) {
        String t = Lectura.plano(texto); Matcher m = LUGAR.matcher(t); boolean lugar = m.find(), compartida = COMPARTIDA.matcher(t).find(); if (telefono == null || !lugar && !compartida) return Hallazgo.NADA;
        record Vista(int numero, String clave) { }
        List<Vista> xs = jdbc.query("select o.numero, p.clave from piloto_opcion o join propiedad p on p.id = o.propiedad_id join (select x.caso_id, x.prueba, max(x.ronda) ronda from piloto_opcion x join piloto_caso c on c.id = x.caso_id and c.prueba = x.prueba where not c.simulado and right(c.telefono, 10) = ? and x.en between ? and ? group by 1, 2 order by max(x.en) desc limit 1) u on u.caso_id = o.caso_id and u.prueba = o.prueba and u.ronda = o.ronda where not p.prueba and o.en <= ? order by o.numero",
            (r, i) -> new Vista(r.getInt(1), r.getString(2)), telefono, Timestamp.from(en.minus(OPCIONES)), Timestamp.from(en), Timestamp.from(en));
        if (xs.isEmpty()) return Hallazgo.NADA; List<String> todas = xs.stream().map(Vista::clave).toList();
        if (lugar) {
            String cual = m.group(1); int i = cual.startsWith("ultim") ? xs.size() - 1 : LUGARES.indexOf(LUGARES.stream().filter(cual::startsWith).findFirst().orElse(""));
            String clave = cual.matches("\\d") ? xs.stream().filter(x -> x.numero == Integer.parseInt(cual)).map(Vista::clave).findFirst().orElse(null) : i >= 0 && i < xs.size() ? xs.get(i).clave : null;
            if (clave != null) return Hallazgo.es(clave, "OPCION");
        }
        return Hallazgo.duda(todas, "OPCION", "Habla de una de las que se le mandaron, pero no queda claro cuál: " + lista(todas));
    }

    /** Las activas que cumplen TODO lo que dijo. Hace falta la zona o el precio y otro dato más; si coinciden demasiadas, no dice nada. */
    private List<String> descritas(String texto) {
        String t = Lectura.plano(texto); var montos = Lectura.montos(texto, false); Matcher c = CUARTOS.matcher(t), s = METROS.matcher(t); boolean tipo = Busqueda.nombraTipo(texto), renta = t.matches("(?s).*\\b(renta|rentan|rento|alquil\\w+)\\b.*"), venta = t.matches("(?s).*\\b(venta|venden|vende|comprar)\\b.*");
        Integer cuartos = !c.find() ? null : NUMEROS.contains(c.group(1)) ? (Integer) (NUMEROS.indexOf(c.group(1)) + 1) : Integer.valueOf(c.group(1)); BigDecimal metros = s.find() ? new BigDecimal(s.group(1)) : null; List<String> tiene = TIENE.stream().filter(t::contains).toList();
        List<Propiedad> activas = propiedades.findAll().stream().filter(p -> !p.prueba && p.estado.equals("ACTIVA")).toList(); boolean zona = activas.stream().anyMatch(p -> enZona(p, texto));
        int datos = (tipo ? 1 : 0) + (zona ? 1 : 0) + (montos.isEmpty() ? 0 : 1) + (cuartos == null ? 0 : 1) + (metros == null ? 0 : 1) + tiene.size(); if (!zona && montos.isEmpty() || datos < 2) return List.of();
        List<String> son = activas.stream().filter(p -> (!tipo || Busqueda.tipo(texto, p)) && (!zona || enZona(p, texto)) && (montos.isEmpty() || montos.stream().anyMatch(n -> cerca(n, p.precio, "0.01"))) && (cuartos == null || cuartos.equals(p.recamaras)) && (metros == null || p.superficieM2 != null && cerca(metros, p.superficieM2, "0.02"))
            && (!renta || venta || p.operacion.equals("RENTA")) && (!venta || renta || p.operacion.equals("VENTA")) && tiene.stream().allMatch(x -> Lectura.plano(p.titulo + " " + p.caracteristicas + " " + p.descripcion).contains(x))).map(p -> p.clave).limit(VARIAS + 1).toList();
        return son.size() > VARIAS ? List.of() : son;
    }
    /** La colonia, no la ciudad: decir «Cuernavaca» no distingue a ninguna. */
    private static boolean enZona(Propiedad p, String texto) { return Busqueda.zonaParecida(p.zona.split(",")[0], texto); }
    private static boolean cerca(BigDecimal dijo, BigDecimal es, String margen) { return es != null && dijo.subtract(es).abs().compareTo(es.multiply(new BigDecimal(margen))) <= 0; }
}
