package com.jlprime.api.c21;

import com.jlprime.api.Config;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.*;
import tools.jackson.databind.ObjectMapper;

/** Guarda en Cloudinary las fotos de las propiedades. Mientras no esté conectado se ven desde el sitio de la oficina. */
@Component
public class Cloudinary {
    private static final Logger LOG = LoggerFactory.getLogger(Cloudinary.class); private static final int INTENTOS = 5;
    private final String nube, llave, secreto; private final JdbcTemplate jdbc; private final RestClient http; private Instant hasta = Instant.EPOCH;
    @Autowired public Cloudinary(Config cfg, JdbcTemplate jdbc, @Value("${jlprime.cloudinary-llave:}") String llave, @Value("${jlprime.cloudinary-secreto:}") String secreto, @Value("${jlprime.cloudinary-nube:}") String nube) {
        this(direccion(cfg.cloudinaryUrl(), llave, secreto, nube), jdbc, "https://api.cloudinary.com");
    }
    /** Acepta la dirección completa o la llave y el secreto por separado, aunque uno de los dos haya quedado en CLOUDINARY_URL. */
    public static String direccion(String url, String llave, String secreto, String nube) {
        String u = limpio(url), l = limpio(llave), s = limpio(secreto), n = limpio(nube);
        if (u.contains("@")) return u;
        for (String x : List.of(u, l, s)) if (x.matches("\\d{12,20}")) l = x; else if (x.matches("[A-Za-z0-9_-]{24,40}")) s = x;
        if (l.matches("\\d{6,}") && !s.isEmpty() && !s.equals(l) && !n.isEmpty()) return l + ":" + s + "@" + n;
        if (!u.isEmpty() || !l.isEmpty() || !s.isEmpty()) LOG.warn("Cloudinary incompleto. Llave: {}; secreto: {}; nube: {}", l.matches("\\d{6,}") ? "bien" : "falta", s.isEmpty() || s.equals(l) ? "falta" : "bien", n.isEmpty() ? "falta" : "bien");
        return "";
    }
    private static String limpio(String s) { return s == null ? "" : s.replaceAll("[\\s\"']", "").replaceFirst("^CLOUDINARY_\\w+=", ""); }
    public Cloudinary(String url, JdbcTemplate jdbc, String api) {
        Matcher m = Pattern.compile("(?:CLOUDINARY_URL=)?(?:cloudinary://)?(\\d{6,}):([^@:*<>\\s]+)@([A-Za-z0-9_-]+)/?").matcher(url == null ? "" : url.replaceAll("[\\s\"']", "")); boolean ok = m.matches();
        if (!ok && !Config.vacio(url)) LOG.warn("CLOUDINARY_URL no tiene la forma cloudinary://llave:secreto@nube. Trae cloudinary://: {}; llave numérica: {}; @nube: {}; secreto oculto con asteriscos o <>: {}", url.contains("cloudinary://"), url.matches("(?s).*\\d{6,}:.*"), url.contains("@"), url.matches("(?s).*[*<>].*"));
        this.llave = ok ? m.group(1) : ""; this.secreto = ok ? m.group(2) : ""; this.nube = ok ? m.group(3) : ""; this.jdbc = jdbc;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(40));
        this.http = RestClient.builder().requestFactory(f).baseUrl(api).build();
    }
    public boolean listo() { return !nube.isEmpty(); }
    /** Deja exactamente estas fotos, en este orden; las subidas a mano se conservan. */
    void registrar(Long id, List<String> origenes) {
        for (int i = 0; i < origenes.size(); i++) jdbc.update("insert into foto(propiedad_id, orden, origen) values (?,?,?) on conflict (propiedad_id, origen) do update set orden = excluded.orden", id, i, origenes.get(i));
        jdbc.update("delete from foto where propiedad_id = ? and origen like 'https://%' and not (origen = any(?))", ps -> { ps.setLong(1, id); ps.setArray(2, ps.getConnection().createArrayOf("text", origenes.toArray())); });
        jdbc.update("update propiedad set foto_url = (select coalesce(url, origen) from foto where propiedad_id = ? order by orden, id limit 1) where id = ?", id, id);
    }
    /**
     * Las de la API oficial. Nada se borra: las que salen dejan de enseñarse. Si solo hay fotos heredadas de la API anterior y las oficiales no son más, se quedan las heredadas: son las mismas y volver a subirlas gasta Cloudinary.
     * shortcut: si 21Online sustituye fotos de una heredada sin aumentar el número, no se nota; se resuelve subiendo de nuevo todas.
     */
    void oficiales(Long id, List<String> urls) {
        if (urls.isEmpty()) return; List<String> hay = jdbc.queryForList("select origen from foto where propiedad_id = ? and origen like 'https://%' and retirada_en is null order by orden, id", String.class, id);
        if (hay.equals(urls) || !hay.isEmpty() && hay.stream().noneMatch(u -> u.contains("/media/properties/")) && urls.size() <= hay.size()) return;
        for (int i = 0; i < urls.size(); i++) jdbc.update("insert into foto(propiedad_id, orden, origen) values (?,?,?) on conflict (propiedad_id, origen) do update set orden = excluded.orden, retirada_en = null", id, i, urls.get(i));
        jdbc.update("update foto set retirada_en = now() where propiedad_id = ? and retirada_en is null and origen like 'https://%' and not (origen = any(?))", ps -> { ps.setLong(1, id); ps.setArray(2, ps.getConnection().createArrayOf("text", urls.toArray())); });
        jdbc.update("update propiedad set foto_url = (select coalesce(url, origen) from foto where propiedad_id = ? and retirada_en is null order by orden, id limit 1) where id = ?", id, id);
    }
    /** Las que ya están en Cloudinary, en JPG y de un tamaño que WhatsApp acepta. */
    public List<String> paraEnviar(Long propiedad, int n) { return jdbc.queryForList("select url from foto where propiedad_id = ? and url is not null and retirada_en is null order by orden, id limit ?", String.class, propiedad, n).stream().map(u -> u.replace("/image/upload/", "/image/upload/c_limit,w_1600,q_auto,f_jpg/")).toList(); }
    /** Claves de lo que se ofrece sin una sola foto. */
    public List<String> sinFotos() { return jdbc.queryForList("select clave from propiedad p where estado = 'ACTIVA' and not prueba and foto_url is null and not exists (select 1 from foto where propiedad_id = p.id) order by clave", String.class); }
    public List<String> de(Long propiedad) { return jdbc.queryForList("select coalesce(url, origen) from foto where propiedad_id = ? and retirada_en is null order by orden", String.class, propiedad); }
    public Map<String, Object> estado(boolean conDatos) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("listo", listo()); m.put("faltan", listo() ? List.of() : List.of("CLOUDINARY_API_KEY", "CLOUDINARY_API_SECRET"));
        if (conDatos) jdbc.query("select count(*), count(url) from foto where retirada_en is null", rs -> { m.put("fotos", rs.getLong(1)); m.put("guardadas", rs.getLong(2)); });
        if (conDatos) m.put("sinFotos", sinFotos());
        return m;
    }
    /** Primero las portadas. */
    public void vuelta() {
        if (!listo() || Instant.now().isBefore(hasta)) return;
        record F(long id, long propiedad, String origen) { }
        List<F> fs = jdbc.query("select id, propiedad_id, origen from foto where url is null and retirada_en is null and intentos < ? order by orden, id limit 20", (rs, i) -> new F(rs.getLong(1), rs.getLong(2), rs.getString(3)), INTENTOS); if (fs.isEmpty()) return;
        int bien = 0;
        for (F f : fs) try {
            String u = subir(f.origen, "jlprime/propiedades/" + f.propiedad + "/" + sha("SHA-256", f.origen).substring(0, 20)); bien++;
            jdbc.update("update foto set url = ? where id = ?", u, f.id);
            jdbc.update("update propiedad set foto_url = ? where id = ? and foto_url = ?", u, f.propiedad, f.origen);
        } catch (RestClientResponseException e) {
            int c = e.getStatusCode().value(); LOG.warn("Cloudinary respondió {}", c);
            if (c == 401 || c == 403 || c == 420 || c == 429) { hasta = Instant.now().plus(Duration.ofMinutes(15)); return; }        // llave mala o tope del plan: no es culpa de la foto
            jdbc.update("update foto set intentos = intentos + 1 where id = ?", f.id);
        } catch (RuntimeException e) { LOG.warn("Cloudinary: {}", e.getClass().getSimpleName()); jdbc.update("update foto set intentos = intentos + 1 where id = ?", f.id); }
        LOG.info("Cloudinary: {} fotos guardadas, faltan {}", bien, jdbc.queryForObject("select count(*) from foto where url is null", Long.class));
    }
    /** Una foto elegida en el CRM. Solo imágenes de verdad: se revisa el contenido, no el nombre. */
    public String agregar(Long propiedad, byte[] b) {
        if (!listo()) throw new IllegalArgumentException("Falta conectar Cloudinary");
        String h = HexFormat.of().formatHex(b, 0, Math.min(12, b.length)), tipo = h.startsWith("ffd8ff") ? "jpeg" : h.startsWith("89504e47") ? "png" : h.startsWith("52494646") && h.endsWith("57454250") ? "webp" : null;
        if (tipo == null) throw new IllegalArgumentException("Solo se aceptan fotos JPG, PNG o WebP");
        if (jdbc.queryForObject("select count(*) from foto where propiedad_id = ? and retirada_en is null", Integer.class, propiedad) >= 40) throw new IllegalArgumentException("Esa propiedad ya tiene 40 fotos");
        String datos = Base64.getEncoder().encodeToString(b), huella = sha("SHA-256", datos), u;
        try { u = subir("data:image/" + tipo + ";base64," + datos, "jlprime/propiedades/" + propiedad + "/" + huella.substring(0, 20)); }
        catch (RestClientException e) { LOG.warn("Cloudinary no guardó una foto: {}", e instanceof RestClientResponseException r ? r.getStatusCode().value() : e.getClass().getSimpleName()); throw new IllegalArgumentException("Cloudinary no aceptó la foto. Intente otra vez"); }
        jdbc.update("insert into foto(propiedad_id, orden, origen, url) values (?, (select coalesce(max(orden), -1) + 1 from foto where propiedad_id = ?), ?, ?) on conflict (propiedad_id, origen) do nothing", propiedad, propiedad, "crm:" + huella, u);
        jdbc.update("update propiedad set foto_url = ? where id = ? and foto_url is null", u, propiedad);
        return u;
    }
    private String subir(String origen, String id) {
        String cuando = String.valueOf(Instant.now().getEpochSecond()); var m = new LinkedMultiValueMap<String, String>();
        m.add("file", origen); m.add("public_id", id); m.add("timestamp", cuando); m.add("api_key", llave); m.add("signature", sha("SHA-1", "public_id=" + id + "&timestamp=" + cuando + secreto));
        String r = http.post().uri("/v1_1/{n}/image/upload", nube).contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED).body(m).retrieve().body(String.class);
        String u = new ObjectMapper().readTree(r == null ? "{}" : r).path("secure_url").asString(""); if (!u.startsWith("https://")) throw new IllegalStateException("Sin dirección"); return u;
    }
    private static String sha(String tipo, String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance(tipo).digest(s.getBytes(StandardCharsets.UTF_8))); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); } }
}
