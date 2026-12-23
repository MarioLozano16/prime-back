package com.jlprime.api.canal;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.Salida;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import tools.jackson.databind.*;

/** Página de Facebook e Instagram de la oficina: mensajes directos y formularios de anuncios. Apagada hasta conectar la página; y aun conectada, solo registra hasta que se permita contestar. */
@Component
public class Redes {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final boolean activa, responde; private final String token, pagina, instagram, version; private final RestClient http;
    @Autowired public Redes(Config cfg, @Value("${jlprime.redes.enabled:false}") boolean activa, @Value("${jlprime.redes.responde:false}") boolean responde, @Value("${jlprime.redes.token:}") String token,
                            @Value("${jlprime.redes.pagina:}") String pagina, @Value("${jlprime.redes.instagram:}") String instagram) { this(activa, responde, token, pagina, instagram, cfg.whatsapp().version(), "https://graph.facebook.com"); }
    public Redes(boolean activa, boolean responde, String token, String pagina, String instagram, String version, String url) {
        this.activa = activa; this.responde = responde; this.token = token; this.pagina = pagina; this.instagram = instagram; this.version = version;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder().requestFactory(f).baseUrl(url).build();
    }
    public List<String> faltan() {
        List<String> f = new ArrayList<>(); if (!activa) f.add("REDES_ENABLED"); if (Config.vacio(token)) f.add("META_PAGINA_TOKEN"); if (Config.vacio(pagina)) f.add("META_PAGINA_ID"); if (Config.vacio(version)) f.add("META_GRAPH_API_VERSION");
        return f;
    }
    public boolean listo() { return faltan().isEmpty(); }
    /** Si el bot puede contestar por aquí. Apagado, el cliente se registra y se reparte igual: así nunca contestan dos bots. */
    public boolean responde() { return listo() && responde; }
    /** De qué red es este evento, o null si es de otra página. */
    String canal(String objeto, String id) { return !listo() || Config.vacio(id) ? null : objeto.equals("page") && id.equals(pagina) ? "FACEBOOK" : objeto.equals("instagram") && id.equals(instagram) ? "INSTAGRAM" : null; }
    boolean propia(String id) { return id.equals(pagina) || id.equals(instagram); }

    private JsonNode ver(String id, String campos) {
        if (!id.matches("\\d{1,40}")) throw new IllegalArgumentException("Identificador no válido");
        String t = http.get().uri("/{v}/{id}?fields={c}", version, id, campos).header("Authorization", "Bearer " + token).retrieve().body(String.class); return JSON.readTree(t == null || t.isBlank() ? "{}" : t);
    }
    /** El nombre es un detalle: si Meta no lo da, el cliente entra sin él. */
    public String nombre(String canal, String id) {
        try { JsonNode n = ver(id, canal.equals("INSTAGRAM") ? "name,username" : "first_name,last_name"); return (n.path("name").asString(n.path("username").asString("")) + n.path("first_name").asString("") + " " + n.path("last_name").asString("")).strip(); }
        catch (RuntimeException e) { return ""; }
    }
    /** Las respuestas de un formulario de anuncio. Si falla se lanza el error para volver a intentar: es un cliente. */
    public JsonNode formulario(String id) { return ver(id, "field_data,ad_name,campaign_name"); }

    public String enviar(Salida s) {
        Map<String, Object> x = s.extra == null ? Map.of() : s.extra; List<Map<String, Object>> van = new ArrayList<>();
        if (x.get("url") != null) van.add(Map.of("attachment", Map.of("type", s.tipo.equals("DOCUMENTO") && s.canal.equals("FACEBOOK") ? "file" : "image", "payload", Map.of("url", x.get("url")))));
        for (String t : partes(s.cuerpo, s.canal.equals("INSTAGRAM") ? 900 : 1900)) van.add(new LinkedHashMap<>(Map.of("text", t)));
        if (s.tipo.equals("BOTONES") && x.get("botones") instanceof Map<?, ?> b) van.getLast().put("quick_replies", b.entrySet().stream().map(e -> Map.of("content_type", "text", "title", e.getValue(), "payload", e.getKey())).toList());
        String id = null;
        for (Map<String, Object> m : van) try {
            String t = http.post().uri("/{v}/{p}/messages", version, pagina).header("Authorization", "Bearer " + token).body(Map.of("recipient", Map.of("id", s.telefono), "messaging_type", "RESPONSE", "message", m)).retrieve().body(String.class);
            id = JSON.readTree(t == null || t.isBlank() ? "{}" : t).path("message_id").asString("");
            if (id.isEmpty()) throw new Whatsapp.Error("Meta no confirmó el mensaje", false, false, false);
        } catch (RestClientResponseException e) {
            int c = e.getStatusCode().value(), k = 0; try { k = JSON.readTree(e.getResponseBodyAsString()).at("/error/code").asInt(0); } catch (RuntimeException z) { }
            boolean nada = id == null;                           // si ya salió una parte, no se repite
            throw new Whatsapp.Error("Meta respondió " + c + (k == 0 ? "" : " (código " + k + ")"), nada && c < 500, nada && c == 429, nada && k == 190);
        } catch (ResourceAccessException e) { throw new Whatsapp.Error("Sin respuesta de Meta", false, false, false); }
        return id;
    }
    /** Corta por párrafos o espacios; Instagram acepta mensajes cortos. */
    static List<String> partes(String t, int max) {
        List<String> r = new ArrayList<>(); String q = t.strip();
        while (q.length() > max) { int i = q.lastIndexOf("\n\n", max); if (i < max / 3) i = q.lastIndexOf(' ', max); if (i < max / 3) i = max; r.add(q.substring(0, i).strip()); q = q.substring(i).strip(); }
        if (!q.isEmpty()) r.add(q); return r;
    }
}
