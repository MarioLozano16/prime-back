package com.jlprime.api.bot;

import com.jlprime.api.Config;
import com.jlprime.api.reparto.Datos;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.*;
import tools.jackson.databind.JsonNode;

/** La única puerta a OpenAI: llama, apunta cada consumo y respeta el tope de gasto del día. */
@Component
public class OpenAi {
    /** reintentar=false: repetir no serviría (llave, saldo o petición inválida). */
    public static class Error extends RuntimeException {
        public final boolean reintentar;
        public Error(String m, boolean reintentar) { super(m); this.reintentar = reintentar; }
    }
    public record Respuesta(JsonNode salida, boolean completa, long entrada, long generados, BigDecimal costo) { }
    /** Dólares por millón de tokens (entrada, salida). Un modelo desconocido se cobra como el más caro. */
    private static final Map<String, double[]> PRECIOS = Map.of("gpt-6-luna", new double[]{0.10, 0.50}, "gpt-6.1-terra", new double[]{1, 5}, "gpt-6.2-sol", new double[]{2, 10}, "gpt-6.3-astra", new double[]{8, 40});
    private static final double VOZ_MINUTO = 0.0045;

    private final Config.Openai cfg; private final String sal; private final RestClient http; private final JdbcTemplate jdbc; private final Datos d;
    public OpenAi(Config cfg, JdbcTemplate jdbc, Datos d) {
        this.cfg = cfg.openai(); this.sal = cfg.jwtSecret(); this.jdbc = jdbc; this.d = d;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(40));
        this.http = RestClient.builder().requestFactory(f).baseUrl("https://api.openai.com/v1").build();
    }
    public boolean listo() { return cfg.listo(); }
    public String modelo() { return cfg.modelo(); }
    public BigDecimal gastoHoy() { return jdbc.queryForObject("select coalesce(sum(costo_usd), 0) from consumo where en >= ?", BigDecimal.class, Timestamp.from(d.reloj.hoy())); }
    public boolean disponible() { return listo() && gastoHoy().compareTo(BigDecimal.valueOf(d.numero("ia_tope_dia_usd"))) < 0; }
    /** Lo ficticio gasta como mucho la cuarta parte del tope: las pruebas no dejan sin IA a los clientes. */
    public boolean disponible(boolean prueba) {
        if (!disponible() || !prueba) return disponible();
        BigDecimal g = jdbc.queryForObject("select coalesce(sum(costo_usd), 0) from consumo where uso = 'prueba' and en >= ?", BigDecimal.class, Timestamp.from(d.reloj.hoy()));
        return g.multiply(BigDecimal.valueOf(4)).compareTo(BigDecimal.valueOf(d.numero("ia_tope_dia_usd"))) < 0;
    }

    public Respuesta responder(String instrucciones, List<Object> entrada, List<?> herramientas, boolean puedeUsarlas, Long persona, String uso) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("model", cfg.modelo()); q.put("instructions", instrucciones); q.put("input", entrada);
        if (!herramientas.isEmpty()) { q.put("tools", herramientas); q.put("tool_choice", puedeUsarlas ? "auto" : "none"); q.put("parallel_tool_calls", true); }
        q.put("store", false); q.put("include", List.of("reasoning.encrypted_content")); q.put("max_output_tokens", 3000);
        if (!Config.vacio(cfg.esfuerzo())) q.put("reasoning", Map.of("effort", cfg.esfuerzo()));
        if (persona != null) q.put("safety_identifier", anonimo(persona));
        JsonNode r = llamar(() -> http.post().uri("/responses").header("Authorization", "Bearer " + cfg.apiKey()).body(q).retrieve().body(JsonNode.class));
        long in = r.at("/usage/input_tokens").asLong(0), cache = r.at("/usage/input_tokens_details/cached_tokens").asLong(0), out = r.at("/usage/output_tokens").asLong(0);
        double[] p = PRECIOS.getOrDefault(cfg.modelo(), new double[]{8, 40});
        BigDecimal costo = BigDecimal.valueOf((in * p[0] + out * p[1]) / 1e6).setScale(6, RoundingMode.UP);       // sin descontar la caché: nunca se queda corto
        apuntar(uso, cfg.modelo(), in, cache, out, costo);
        return new Respuesta(r.path("output"), r.path("status").asString("").equals("completed"), in, out, costo);
    }
    public String transcribir(byte[] audio) {
        var cuerpo = new LinkedMultiValueMap<String, Object>();
        cuerpo.add("model", cfg.modeloVoz()); cuerpo.add("languages[]", "es");
        cuerpo.add("file", new ByteArrayResource(audio) { @Override public String getFilename() { return "nota.ogg"; } });
        JsonNode r = llamar(() -> http.post().uri("/audio/transcriptions").header("Authorization", "Bearer " + cfg.apiKey()).contentType(MediaType.MULTIPART_FORM_DATA).body(cuerpo).retrieve().body(JsonNode.class));
        apuntar("voz", cfg.modeloVoz(), 0, 0, 0, BigDecimal.valueOf(Math.ceil(audio.length / 100_000.0) * VOZ_MINUTO));    // duración estimada por el tamaño
        return r.path("text").asString("").strip();
    }
    private JsonNode llamar(java.util.function.Supplier<JsonNode> x) {
        try {
            JsonNode r = x.get();
            if (r == null) throw new Error("OpenAI respondió vacío", true);
            return r;
        } catch (RestClientResponseException e) {
            int c = e.getStatusCode().value(); String cuerpo = e.getResponseBodyAsString();
            boolean saldo = cuerpo.contains("insufficient_quota") || cuerpo.contains("billing");
            throw new Error(saldo ? "OpenAI no tiene saldo" : c == 401 ? "OpenAI rechazó la llave" : "OpenAI respondió " + c, !saldo && (c == 429 || c >= 500));
        } catch (RestClientException e) { throw new Error("Sin respuesta de OpenAI", true); }
    }
    private void apuntar(String uso, String modelo, long in, long cache, long out, BigDecimal costo) {
        jdbc.update("insert into consumo(uso, modelo, tokens_entrada, tokens_cache, tokens_salida, costo_usd, en) values (?,?,?,?,?,?,?)", uso, modelo, in, cache, out, costo, Timestamp.from(d.reloj.ahora()));
    }
    private String anonimo(Long id) {
        try {
            Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(sal.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(m.doFinal(("cliente:" + id).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
