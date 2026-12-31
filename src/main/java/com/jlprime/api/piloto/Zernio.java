package com.jlprime.api.piloto;

import java.net.URI;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.*;
import tools.jackson.databind.*;

/** La API oficial de Zernio, versión 2. No marca leído y no toca webhooks. Solo lista conversaciones cuando el asistente atiende a todos. */
@Component
public class Zernio {
    public static class Error extends RuntimeException {
        public final int codigo; public final boolean reintentar;
        public Error(String m, int codigo, boolean reintentar) { super(m); this.codigo = codigo; this.reintentar = reintentar; }
        /** No se sabe si el mensaje salió. La guía de Zernio pide revisar la conversación, no repetirlo. */
        public boolean dudoso() { return codigo == 0 || codigo >= 500 || codigo == 409 && getMessage().contains("idempotency_conflict"); }
    }
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Zernio.class);
    private final RestClient http, archivos; private final String llave; private final int porMinuto; private final ArrayDeque<Long> hechas = new ArrayDeque<>(); private final java.util.concurrent.locks.ReentrantLock fila = new java.util.concurrent.locks.ReentrantLock(true); private final ObjectMapper json = new ObjectMapper();
    public Zernio(@Value("${jlprime.zernio.api-key:}") String llave, @Value("${jlprime.zernio.url:https://api.zernio.com/v2}") String url, @Value("${jlprime.zernio.por-minuto:50}") int porMinuto) {
        this.llave = llave.strip(); this.porMinuto = porMinuto;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(30));
        http = RestClient.builder().requestFactory(f).baseUrl(url).build(); archivos = RestClient.builder().requestFactory(f).build();
    }
    public JsonNode cuenta(String id) { return leer("/accounts/{a}?include=metadata", id); }
    /** Las cuentas de WhatsApp que alcanza la llave, para saber cuál poner en la configuración. */
    public JsonNode cuentas() { return leer("/accounts?platform=whatsapp&limit=20"); }
    /** Todas las que alcanza la llave, de cualquier canal. */
    public JsonNode redes() { return leer("/accounts?limit=100"); }
    /** Las respuestas de los formularios de Meta desde ese momento. Aquí Zernio pide la fecha en segundos, no escrita. */
    public JsonNode formularios(String desde, String cursor) { long d = java.time.Instant.parse(desde).getEpochSecond(); return cursor == null ? leer("/leads?platform=meta&since={d}&limit=100", d) : leer("/leads?platform=meta&since={d}&limit=100&cursor={c}", d, cursor); }
    public JsonNode conversacion(String id, String cuenta) { return leer("/conversations/{c}?accountId={a}", id, cuenta); }
    /** Las conversaciones de quien tiene ese número completo; de nadie más. */
    public JsonNode buscar(String numero, String cuenta) { return leer("/conversations/search?participant={p}&accountId={a}&limit=10", numero, cuenta); }
    /** Las conversaciones que cambiaron desde ese momento, de la más vieja a la más nueva. */
    public JsonNode cambios(String cuenta, String desde, String cursor) { return cursor == null ? leer("/conversations?accountId={a}&updatedSince={d}&include=referral&limit=100", cuenta, desde) : leer("/conversations?accountId={a}&updatedSince={d}&include=referral&limit=100&cursor={c}", cuenta, desde, cursor); }
    /** Los más nuevos primero. Leerlos no los marca como leídos. */
    public JsonNode mensajes(String conversacion, String cuenta) { return leer("/conversations/{c}/messages?accountId={a}&sort=sent-desc&include=metadata&limit=50", conversacion, cuenta); }
    public List<String> texto(String conversacion, String cuenta, String texto, String clave) { return enviar(Map.of("conversationId", conversacion, "accountId", cuenta, "message", texto), MediaType.APPLICATION_JSON, clave); }
    public List<String> imagen(String conversacion, String cuenta, String url, String pie, String clave) {
        var m = new LinkedHashMap<String, Object>(Map.of("conversationId", conversacion, "accountId", cuenta, "attachmentUrl", url, "attachmentType", "image")); if (!pie.isBlank()) m.put("message", pie);
        return enviar(m, MediaType.APPLICATION_JSON, clave);
    }
    public List<String> pdf(String conversacion, String cuenta, byte[] datos, String nombre, String pie, String clave) {
        var m = new LinkedMultiValueMap<String, Object>(); m.add("conversationId", conversacion); m.add("accountId", cuenta); m.add("message", pie);
        var h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_PDF); m.add("attachment", new HttpEntity<>(new ByteArrayResource(datos) { @Override public String getFilename() { return nombre; } }, h));
        return enviar(m, MediaType.MULTIPART_FORM_DATA, clave);
    }
    /** Baja una nota de voz. La llave solo viaja a Zernio. */
    public byte[] audio(String url) {
        URI u = URI.create(url); String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
        if (!"https".equals(u.getScheme()) || u.getUserInfo() != null || !h.matches("(.+\\.)?(zernio\\.com|fbsbx\\.com|whatsapp\\.net)")) throw new IllegalArgumentException("La dirección del audio no es de Zernio ni de WhatsApp");
        var q = archivos.get().uri(u); if (h.equals("api.zernio.com")) q.header("Authorization", "Bearer " + llave);
        byte[] b = q.retrieve().body(byte[].class); if (b == null || b.length > 6_000_000) throw new IllegalArgumentException("La nota de voz no se puede leer"); return b;
    }
    private JsonNode leer(String ruta, Object... v) { return hacer(() -> http.get().uri(ruta, v).header("Authorization", "Bearer " + llave).retrieve().body(String.class)); }
    /** Con la misma clave, Zernio devuelve el primer resultado en vez de enviar otra vez. */
    private List<String> enviar(Object cuerpo, MediaType tipo, String clave) {
        JsonNode r = hacer(() -> http.post().uri("/messages").header("Authorization", "Bearer " + llave).header("Idempotency-Key", clave).contentType(tipo).body(cuerpo).retrieve().body(String.class));
        for (String k : List.of("warnings", "partialFailure")) if (!r.path(k).isMissingNode() && !r.path(k).isNull() && !(r.path(k).isArray() && r.path(k).isEmpty()) && !(r.path(k).isBoolean() && !r.path(k).asBoolean())) LOG.warn("Zernio aceptó un mensaje con reparos: {} {}", k, r.path(k).isArray() ? r.path(k).valueStream().map(x -> x.path("code").asString("?").replaceAll("[^a-z_]", "")).toList() : "");
        var ids = new LinkedHashSet<String>(); r.path("messageIds").forEach(x -> ids.add(x.asString(""))); ids.add(r.path("messageId").asString("")); ids.remove(""); return List.copyOf(ids);
    }
    /** El límite es de todo el espacio de Zernio, 60 por minuto con una o dos cuentas: quien llega de más espera su turno. */
    private void turno() {
        fila.lock();
        try {
            for (long ya = System.nanoTime(); ; ya = System.nanoTime()) {
                while (!hechas.isEmpty() && ya - hechas.peek() >= 60_000_000_000L) hechas.poll(); if (hechas.size() < porMinuto) { hechas.add(ya); return; }
                Thread.sleep(Duration.ofNanos(60_000_000_000L - (ya - hechas.peek())).plusMillis(5));
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Error("Se interrumpió la espera de Zernio", 429, true); } finally { fila.unlock(); }
    }
    private JsonNode hacer(java.util.function.Supplier<String> x) {
        turno();
        try { String r = x.get(); return json.readTree(r == null || r.isBlank() ? "{}" : r); }
        catch (RestClientResponseException e) {
            int c = e.getStatusCode().value(); String cual = "";
            try { cual = json.readTree(e.getResponseBodyAsString()).at("/error/code").asString(""); } catch (RuntimeException z) { }        // su texto puede traer datos: solo se guarda el código
            throw new Error("Zernio respondió " + c + (cual.matches("[a-z_]{3,60}") ? " (" + cual + ")" : ""), c, c == 429 || c >= 500);
        } catch (RestClientException e) { throw new Error("Sin respuesta de Zernio", 0, true); }
    }
}
