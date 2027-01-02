package com.jlprime.api.bot;

import com.jlprime.api.Config;
import com.jlprime.api.reparto.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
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
import tools.jackson.databind.*;

/** La única puerta a OpenAI: llama, apunta cada consumo y respeta el tope de gasto del día. */
@Component
public class OpenAi {
    /** reintentar=false: repetir no serviría (llave, saldo o petición inválida). */
    public static class Error extends RuntimeException {
        public final boolean reintentar;
        public Error(String m, boolean reintentar) { super(m); this.reintentar = reintentar; }
    }
    private static class SinRespuesta extends Error { SinRespuesta() { super("Sin respuesta de OpenAI", true); } }
    public record Respuesta(JsonNode salida, boolean completa, long entrada, long generados, BigDecimal costo) { }
    /** Dólares por millón de tokens (entrada a precio de guardar en caché, el más alto; salida). Un modelo desconocido se cobra como el más caro. */
    private static final Map<String, double[]> PRECIOS = Map.of("gpt-6-luna", new double[]{0.125, 0.50}, "gpt-6.1-terra", new double[]{1.25, 5}, "gpt-6.2-sol", new double[]{2.5, 10}, "gpt-6.3-astra", new double[]{8, 40});
    private static final double VOZ_MINUTO = 0.0045;
    private static final int SALIDA_MAX = 3000;
    /** Presupuesto autorizado: en Ajustes se puede bajar, nunca subir. */
    private static final BigDecimal MES_MAX = BigDecimal.valueOf(20);
    /** Lo que podrían costar las llamadas en curso: así varias a la vez tampoco se pasan del tope. */
    private BigDecimal enCurso = BigDecimal.ZERO;

    private final Config.Openai cfg; private final String sal; private final RestClient http; private final JdbcTemplate jdbc; private final Datos d; private final ObjectMapper json = new ObjectMapper();
    public OpenAi(Config cfg, JdbcTemplate jdbc, Datos d) {
        this.cfg = cfg.openai(); this.sal = cfg.jwtSecret(); this.jdbc = jdbc; this.d = d;
        var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(40));
        this.http = RestClient.builder().requestFactory(f).baseUrl(this.cfg.url()).build();
    }
    public boolean listo() { return cfg.listo(); }
    public String modelo() { return cfg.modelo(); }
    public String avanzado() { return Config.vacio(cfg.modeloAvanzado()) ? cfg.modelo() : cfg.modeloAvanzado(); }
    private BigDecimal gasto(Instant desde, String uso) { return jdbc.queryForObject("select coalesce(sum(costo_usd), 0) from consumo where en >= ? and (cast(? as text) is null or uso = ?)", BigDecimal.class, Timestamp.from(desde), uso, uso); }
    private Instant mes() { return d.reloj.mx().toLocalDate().withDayOfMonth(1).atStartOfDay(Horario.ZONA).toInstant(); }
    public BigDecimal gastoHoy() { return gasto(d.reloj.hoy(), null); }
    public BigDecimal gastoMes() { return gasto(mes(), null); }
    public BigDecimal topeDia() { return BigDecimal.valueOf(d.numero("ia_tope_dia_usd")); }
    public BigDecimal topeMes() { return BigDecimal.valueOf(d.numero("ia_tope_mes_usd")).min(MES_MAX); }
    /** Con el 80 % gastado, del día o del mes, ya no se usa el modelo avanzado. */
    public boolean ahorro() { BigDecimal p = new BigDecimal("0.8"); return gastoHoy().compareTo(topeDia().multiply(p)) >= 0 || gastoMes().compareTo(topeMes().multiply(p)) >= 0; }
    /** Por qué no se puede usar la IA ahora; null si se puede. Lo ficticio gasta como mucho la cuarta parte del día: las pruebas no dejan sin IA a los clientes. */
    public String motivo(boolean prueba) { return !listo() ? "OpenAI no está configurado" : excede(prueba, new BigDecimal("0.000001")); }
    private String excede(boolean prueba, BigDecimal mas) {
        if (gastoMes().add(mas).compareTo(topeMes()) > 0) return "Se alcanzó el gasto máximo del mes";
        if (gastoHoy().add(mas).compareTo(topeDia()) > 0) return "Se alcanzó el gasto máximo del día";
        return prueba && gasto(d.reloj.hoy(), "prueba").add(mas).multiply(BigDecimal.valueOf(4)).compareTo(topeDia()) > 0 ? "Se alcanzó el gasto máximo del día para pruebas" : null;
    }
    public boolean disponible() { return disponible(false); }
    public boolean disponible(boolean prueba) { return motivo(prueba) == null; }
    private synchronized void apartar(String uso, BigDecimal max) {
        String no = excede(uso.equals("prueba"), enCurso.add(max));
        if (no != null) throw new Error(no, false);
        enCurso = enCurso.add(max);
    }
    private synchronized void soltar(BigDecimal max) { enCurso = enCurso.subtract(max); }

    public Respuesta responder(String modelo, String instrucciones, List<Object> entrada, List<?> herramientas, boolean puedeUsarlas, Long persona, String uso) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("model", modelo); q.put("instructions", instrucciones); q.put("input", entrada);
        if (!herramientas.isEmpty()) { q.put("tools", herramientas); q.put("tool_choice", puedeUsarlas ? "auto" : "none"); q.put("parallel_tool_calls", true); }
        q.put("store", false); q.put("include", List.of("reasoning.encrypted_content")); q.put("max_output_tokens", SALIDA_MAX);
        if (!Config.vacio(cfg.esfuerzo())) q.put("reasoning", Map.of("effort", cfg.esfuerzo()));
        if (persona != null) q.put("safety_identifier", anonimo(persona));
        double[] p = PRECIOS.getOrDefault(modelo, new double[]{8, 40});
        BigDecimal max = costo(json.writeValueAsString(q).length() / 2, SALIDA_MAX, p);        // peor caso: dos letras por token
        apartar(uso, max);
        try {
            JsonNode r = llamar(() -> http.post().uri("/responses").header("Authorization", "Bearer " + cfg.apiKey()).body(q).retrieve().body(JsonNode.class), !modelo.equals(cfg.modelo()));
            long in = r.at("/usage/input_tokens").asLong(0), cache = r.at("/usage/input_tokens_details/cached_tokens").asLong(0), out = r.at("/usage/output_tokens").asLong(0);
            BigDecimal costo = costo(in, out, p);       // sin descontar la caché: nunca se queda corto
            apuntar(uso, modelo, in, cache, out, costo);
            return new Respuesta(r.path("output"), r.path("status").asString("").equals("completed"), in, out, costo);
        } catch (SinRespuesta e) { apuntar(uso, modelo, 0, 0, 0, max); throw e;        // pudo cobrarse aunque no llegara: se cuenta el máximo
        } finally { soltar(max); }
    }
    private static BigDecimal costo(long in, long out, double[] p) { return BigDecimal.valueOf((in * p[0] + out * p[1]) / 1e6).setScale(6, RoundingMode.UP); }
    public String transcribir(byte[] audio) { return transcribir(audio, "voz"); }
    public String transcribir(byte[] audio, String uso) {
        var cuerpo = new LinkedMultiValueMap<String, Object>();
        cuerpo.add("model", cfg.modeloVoz()); cuerpo.add("languages[]", "es");
        cuerpo.add("file", new ByteArrayResource(audio) { @Override public String getFilename() { return "nota.ogg"; } });
        BigDecimal costo = BigDecimal.valueOf(Math.ceil(audio.length / 100_000.0) * VOZ_MINUTO);        // duración estimada por el tamaño
        apartar(uso, costo);
        try {
            JsonNode r = llamar(() -> http.post().uri("/audio/transcriptions").header("Authorization", "Bearer " + cfg.apiKey()).contentType(MediaType.MULTIPART_FORM_DATA).body(cuerpo).retrieve().body(JsonNode.class), false);
            apuntar(uso, cfg.modeloVoz(), 0, 0, 0, costo);
            return r.path("text").asString("").strip();
        } catch (SinRespuesta e) { apuntar(uso, cfg.modeloVoz(), 0, 0, 0, costo); throw e; } finally { soltar(costo); }
    }
    private JsonNode llamar(java.util.function.Supplier<JsonNode> x, boolean hayOtro) {
        try {
            JsonNode r = x.get();
            if (r == null) throw new Error("OpenAI respondió vacío", true);
            return r;
        } catch (RestClientResponseException e) {
            int c = e.getStatusCode().value(); String cuerpo = e.getResponseBodyAsString();
            boolean saldo = cuerpo.contains("insufficient_quota") || cuerpo.contains("billing");
            throw new Error(saldo ? "OpenAI no tiene saldo" : c == 401 ? "OpenAI rechazó la llave" : "OpenAI respondió " + c, !saldo && (c == 429 || c >= 500 || hayOtro && (c == 400 || c == 403 || c == 404)));
        } catch (RestClientException e) { throw new SinRespuesta(); }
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
