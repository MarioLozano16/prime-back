package com.jlprime.api.canal;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.Salida;
import java.time.Duration;
import java.util.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import tools.jackson.databind.JsonNode;

/** WhatsApp Cloud API de Meta: texto, botones, plantillas y documentos. */
@Component
public class Whatsapp {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Whatsapp.class);
    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();
    /** seguro=true: Meta lo rechazó y no llegó. false: no se sabe si salió, así que no se repite. */
    public static class Error extends RuntimeException {
        public final boolean seguro, reintentar, sinLlave;
        Error(String m, boolean seguro, boolean reintentar) { this(m, seguro, reintentar, false); }
        public Error(String m, boolean seguro, boolean reintentar, boolean sinLlave) { super(m); this.seguro = seguro; this.reintentar = reintentar; this.sinLlave = sinLlave; }
    }
    /** Meta ya no acepta la llave (venció o la revocaron) y cuándo vence la que hay; null si no vence o no se sabe. */
    private volatile boolean sinLlave; private volatile java.time.Instant vence;
    public boolean sinLlave() { return sinLlave; }
    public java.time.Instant vence() { return vence; }
    private void anotar(RestClientResponseException e) { if (codigo(e).contains("código 190")) sinLlave = true; }
    private final Config.Whatsapp cfg; private final RestClient http;
    private final String pin;
    @org.springframework.beans.factory.annotation.Autowired public Whatsapp(Config cfg, @org.springframework.beans.factory.annotation.Value("${jlprime.whatsapp-pin:}") String pin) { this(cfg, "https://graph.facebook.com", pin); }
    public Whatsapp(Config cfg, String url, String pin) {
        this.pin = pin == null ? "" : pin.strip();
        this.cfg = cfg.whatsapp();
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder().requestFactory(f).baseUrl(url).build();
    }
    /** Meta a veces manda su JSON como text/javascript: se lee como texto y se interpreta aquí. */
    private static JsonNode json(RestClient.ResponseSpec r) { String t = r.body(String.class); return JSON.readTree(t == null || t.isBlank() ? "{}" : t); }
    public boolean listo() { return cfg.listo(); }

    static Map<String, Object> cuerpo(Salida s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messaging_product", "whatsapp"); m.put("recipient_type", "individual");
        m.put("to", s.telefono.length() == 10 ? "52" + s.telefono : s.telefono);
        Map<String, Object> x = s.extra == null ? Map.of() : s.extra;
        switch (s.tipo) {
            case "TEXTO" -> { m.put("type", "text"); m.put("text", Map.of("body", s.cuerpo, "preview_url", false)); }
            case "DOCUMENTO" -> { m.put("type", "document"); m.put("document", Map.of(x.containsKey("media") ? "id" : "link", x.getOrDefault("media", x.getOrDefault("url", "")), "caption", s.cuerpo, "filename", x.getOrDefault("nombre", "ficha.pdf"))); }
            case "IMAGEN" -> { m.put("type", "image"); m.put("image", s.cuerpo.isBlank() ? Map.of("link", x.get("url")) : Map.of("link", x.get("url"), "caption", s.cuerpo)); }
            case "BOTONES" -> {
                m.put("type", "interactive");
                m.put("interactive", Map.of("type", "button", "body", Map.of("text", s.cuerpo), "action", Map.of("buttons",
                        botones(x).entrySet().stream().map(b -> Map.of("type", "reply", "reply", Map.of("id", b.getKey(), "title", b.getValue()))).toList())));
            }
            default -> {
                List<Object> partes = new ArrayList<>();
                List<?> par = (List<?>) x.getOrDefault("parametros", List.of());
                if (!par.isEmpty()) partes.add(Map.of("type", "body", "parameters", par.stream().map(v -> Map.of("type", "text", "text", String.valueOf(v))).toList()));
                int i = 0;
                for (String id : enOrden(x))
                    partes.add(Map.of("type", "button", "sub_type", "quick_reply", "index", String.valueOf(i++), "parameters", List.of(Map.of("type", "payload", "payload", id))));
                m.put("type", "template");
                m.put("template", Map.of("name", x.get("plantilla"), "language", Map.of("code", "es_MX"), "components", partes));
            }
        }
        return m;
    }
    /** La base no guarda el orden de las llaves: manda el de la plantilla, o «Acepto» llegaría con la orden de «No disponible». */
    private static List<String> enOrden(Map<String, Object> x) {
        List<String> orden = Plantilla.TODAS.stream().filter(p -> p.nombre().equals(x.get("plantilla"))).findFirst().map(Plantilla::botones).orElse(List.of());
        return botones(x).entrySet().stream().sorted(Comparator.comparingInt(b -> orden.contains(b.getValue()) ? orden.indexOf(b.getValue()) : 99)).map(Map.Entry::getKey).toList();
    }
    public String texto(String plantilla) { return Plantilla.TODAS.stream().filter(p -> p.nombre().equals(plantilla)).findFirst().orElseThrow().texto(); }
    @SuppressWarnings("unchecked") private static Map<String, String> botones(Map<String, Object> x) { return (Map<String, String>) x.getOrDefault("botones", Map.of()); }

    /** Baja una nota de voz. El token solo viaja a servidores de Meta. */
    public byte[] audio(String id) {
        if (!id.matches("\\d{1,40}")) throw new IllegalArgumentException("Identificador de audio no válido");
        JsonNode m = json(http.get().uri("/{v}/{id}", cfg.version(), id).header("Authorization", "Bearer " + cfg.token()).retrieve());
        java.net.URI u = java.net.URI.create(m.path("url").asString(""));
        if (!"https".equals(u.getScheme()) || u.getHost() == null || !u.getHost().matches("(.+\\.)?(facebook\\.com|fbsbx\\.com|whatsapp\\.net)")) throw new IllegalStateException("La dirección del audio no es de Meta");
        if (Long.parseLong(m.path("file_size").asString("0")) > 6_000_000) throw new IllegalStateException("La nota de voz es demasiado larga");
        return http.get().uri(u).header("Authorization", "Bearer " + cfg.token()).retrieve().body(byte[].class);
    }
    /** El código de error de Meta dice la causa (190 token vencido, 131030 destinatario no autorizado…); su texto puede traer teléfonos. */
    private static String codigo(RestClientResponseException e) {
        try { String c = JSON.readTree(e.getResponseBodyAsString()).at("/error/code").asString(""); return c.matches("\\d{1,9}") ? " (código " + c + ")" : ""; } catch (RuntimeException x) { return ""; }
    }
    /** Las dos palomitas azules y, si va a contestar la IA, «escribiendo…» (Meta lo quita al responder o a los 25 s). Es un detalle: si falla se anota y nada más. */
    public void leido(String waId, boolean escribiendo) {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("messaging_product", "whatsapp", "status", "read", "message_id", waId));
        if (escribiendo) m.put("typing_indicator", Map.of("type", "text"));
        try {
            http.post().uri("/{v}/{id}/messages", cfg.version(), cfg.phoneId()).header("Authorization", "Bearer " + cfg.token()).body(m).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) { LOG.warn("No se marcó como leído: Meta respondió {}{}", e.getStatusCode().value(), codigo(e));
        } catch (RuntimeException e) { LOG.warn("No se marcó como leído: {}", e.getClass().getSimpleName()); }
    }
    /** Al arrancar: si el token sirve y si la cuenta entrega sus mensajes a esta app; si no, la suscribe (no quita otras). */
    public void revisar() {
        if (!listo()) { LOG.warn("WhatsApp sin configurar"); return; }
        String paso = "token y número";
        try {
            JsonNode num = ver(cfg.phoneId() + "?fields=platform_type,name_status,quality_rating,display_phone_number", cfg.token()); sinLlave = false; String suyo = num.path("display_phone_number").asString("").replaceAll("\\D", ""); if (suyo.length() >= 10) numero = suyo; LOG.info("WhatsApp, {}: bien; plataforma={} nombre={} calidad={}", paso, num.path("platform_type").asString("?"), num.path("name_status").asString("?"), num.path("quality_rating").asString("?"));
            if (num.path("platform_type").asString("").equals("NOT_APPLICABLE")) activar();
            paso = "app del token"; JsonNode app = ver("app", cfg.token()); String id = app.path("id").asString(""); LOG.info("WhatsApp, {}: {} ({})", paso, app.path("name").asString("?"), id);
            paso = "webhook de esa app";       // Solo contesta si META_APP_SECRET es de la misma app que el token.
            for (JsonNode w : ver(id + "/subscriptions", id + "|" + cfg.appSecret()).path("data")) {
                List<String> campos = new java.util.ArrayList<>(); w.path("fields").forEach(f -> campos.add(f.path("name").asString("")));
                LOG.info("WhatsApp, {}: {} activo={} messages={} → {}", paso, w.path("object").asString(""), w.path("active").asBoolean(false), campos.contains("messages"), w.path("callback_url").asString(""));
            }
            paso = "permisos del token";
            JsonNode t = json(http.get().uri("/" + cfg.version() + "/debug_token?input_token={t}", cfg.token()).header("Authorization", "Bearer " + id + "|" + cfg.appSecret()).retrieve()).path("data");
            List<String> permisos = new java.util.ArrayList<>(); t.path("scopes").forEach(x -> permisos.add(x.asString(""))); long fin = t.path("expires_at").asLong(0); vence = fin == 0 ? null : java.time.Instant.ofEpochSecond(fin);
            LOG.info("WhatsApp, {}: {} {} vence={}", paso, t.path("type").asString("?"), permisos, fin == 0 ? "nunca" : vence);
            t.path("granular_scopes").forEach(g -> LOG.info("WhatsApp, permiso {} limitado a {}", g.path("scope").asString(""), g.path("target_ids")));
            if (!permisos.contains("whatsapp_business_messaging")) LOG.warn("WhatsApp: al token le falta whatsapp_business_messaging, no puede enviar ni marcar como leído");
            paso = "cuenta suscrita a la app"; boolean esta = false;
            for (JsonNode a : ver(cfg.wabaId() + "/subscribed_apps", cfg.token()).path("data")) {
                JsonNode d = a.path("whatsapp_business_api_data"); esta |= id.equals(d.path("id").asString(""));
                LOG.info("WhatsApp, {}: {} ({}){}", paso, d.path("name").asString("?"), d.path("id").asString(""), a.has("override_callback_uri") ? " con otra dirección: " + a.path("override_callback_uri").asString("") : "");
            }
            if (esta || id.isEmpty()) return;
            paso = "suscribir la cuenta a la app"; LOG.warn("WhatsApp: la cuenta no estaba suscrita a esta app, por eso no llegaban mensajes");
            boolean bien = json(http.post().uri("/" + cfg.version() + "/" + cfg.wabaId() + "/subscribed_apps").header("Authorization", "Bearer " + cfg.token()).retrieve()).path("success").asBoolean(false);
            if (bien) LOG.info("WhatsApp, {}: bien", paso); else LOG.warn("WhatsApp, {}: NO", paso);
        } catch (RestClientResponseException e) { anotar(e); LOG.warn("WhatsApp, {}: Meta respondió {}{}", paso, e.getStatusCode().value(), codigo(e));
        } catch (RuntimeException e) { LOG.warn("WhatsApp, {}: {}", paso, e.getClass().getSimpleName()); }
    }
    /** Un número recién verificado no manda ni recibe hasta activarlo. El PIN queda como su verificación en dos pasos. Solo toca el número configurado y solo si no está en ninguna plataforma. */
    private void activar() {
        if (!pin.matches("\\d{6}")) { LOG.warn("WhatsApp: el número está verificado pero sin activar. Falta WHATSAPP_PIN, de 6 dígitos"); return; }
        try {
            boolean bien = json(http.post().uri("/{v}/{id}/register", cfg.version(), cfg.phoneId()).header("Authorization", "Bearer " + cfg.token()).body(Map.of("messaging_product", "whatsapp", "pin", pin)).retrieve()).path("success").asBoolean(false);
            if (bien) LOG.info("WhatsApp: número activado"); else LOG.warn("WhatsApp: Meta no activó el número");
        } catch (RestClientResponseException e) { LOG.warn("WhatsApp: no se activó el número, Meta respondió {}{}", e.getStatusCode().value(), codigo(e)); }
    }
    /** Lo que se manda fuera de las 24 horas necesita plantilla aprobada. La cuenta configurada es la propia del bot, nunca la institucional: crea las que falten y dice cómo va cada una. */
    public void plantillas() {
        if (!listo() || Config.vacio(cfg.wabaId())) return;
        try {
            Map<String, String> hay = new TreeMap<>();
            for (JsonNode t : ver(cfg.wabaId() + "/message_templates?fields=name,status,language&limit=200", cfg.token()).path("data")) if (t.path("language").asString("").equals("es_MX")) hay.put(t.path("name").asString(""), t.path("status").asString(""));
            for (Plantilla p : Plantilla.TODAS) if (!hay.containsKey(p.nombre()))
                try {
                    hay.put(p.nombre(), json(http.post().uri("/{v}/{id}/message_templates", cfg.version(), cfg.wabaId()).header("Authorization", "Bearer " + cfg.token()).body(p.alta()).retrieve()).path("status").asString("ENVIADA"));
                } catch (RestClientResponseException e) { hay.put(p.nombre(), "Meta respondió " + e.getStatusCode().value() + codigo(e)); }
            aprobadas.putAll(hay); LOG.info("WhatsApp, plantillas: {}", hay);
        } catch (RestClientResponseException e) { LOG.warn("WhatsApp, plantillas: Meta respondió {}{}", e.getStatusCode().value(), codigo(e));
        } catch (RuntimeException e) { LOG.warn("WhatsApp, plantillas: {}", e.getClass().getSimpleName()); }
    }
    private volatile String numero; private final Map<String, String> aprobadas = new java.util.concurrent.ConcurrentHashMap<>();
    /** El número desde el que sale todo esto, según Meta; null mientras no lo confirme. */
    public String numero() { return numero; }
    public String estadoPlantilla(String nombre) { return aprobadas.getOrDefault(nombre, "SIN_DATO"); }
    public boolean aprobada(String nombre) { return estadoPlantilla(nombre).equals("APPROVED"); }
    /** Sube un PDF a Meta y devuelve su identificador: así no hace falta una liga pública. */
    public String subir(byte[] pdf, String nombre) {
        var m = new org.springframework.util.LinkedMultiValueMap<String, Object>(); m.add("messaging_product", "whatsapp"); m.add("type", "application/pdf"); var h = new org.springframework.http.HttpHeaders(); h.setContentType(org.springframework.http.MediaType.APPLICATION_PDF);
        m.add("file", new org.springframework.http.HttpEntity<>(new org.springframework.core.io.ByteArrayResource(pdf) { @Override public String getFilename() { return nombre; } }, h));
        try { String id = json(http.post().uri("/{v}/{id}/media", cfg.version(), cfg.phoneId()).header("Authorization", "Bearer " + cfg.token()).contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA).body(m).retrieve()).path("id").asString(""); if (id.isEmpty()) throw new Error("Meta no guardó el PDF", true, true); return id; }
        catch (RestClientResponseException e) { anotar(e); int c = e.getStatusCode().value(); throw new Error("Meta no aceptó el PDF, respondió " + c + codigo(e), true, c == 429 || c >= 500, codigo(e).contains("código 190")); }
        catch (ResourceAccessException e) { throw new Error("Meta no contestó al subir el PDF", true, true); }
    }
    private JsonNode ver(String ruta, String token) { return json(http.get().uri("/" + cfg.version() + "/" + ruta).header("Authorization", "Bearer " + token).retrieve()); }
    public String enviar(Salida s) {
        try {
            JsonNode r = json(http.post().uri("/{v}/{id}/messages", cfg.version(), cfg.phoneId()).header("Authorization", "Bearer " + cfg.token()).body(cuerpo(s)).retrieve());
            String id = r.at("/messages/0/id").asString("");
            if (id.isEmpty()) throw new Error("Meta no confirmó el mensaje", false, false);
            sinLlave = false;
            return id;
        } catch (RestClientResponseException e) {
            int c = e.getStatusCode().value();
            anotar(e); boolean llave = codigo(e).contains("código 190");
            throw new Error("Meta respondió " + c + codigo(e), c < 500, c == 429, llave);
        } catch (ResourceAccessException e) {
            throw new Error("Sin respuesta de Meta", false, false);
        }
    }
}
