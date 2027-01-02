package com.jlprime.api.c21;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** La «API Externa» de la 21Online nueva. Aquí se lee, y lo único que se escribe es una nota en un prospecto. Documentación: https://api.21online.lat/api/v1/external/docs */
@Component
public class Lat21 {
    private static final Logger LOG = LoggerFactory.getLogger(Lat21.class);
    private final String base, cliente, clave; private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build(); private final ObjectMapper json = new ObjectMapper();
    private volatile String estado = "Sin comprobar", permisos = ""; private final java.util.Set<String> negados = java.util.concurrent.ConcurrentHashMap.newKeySet(); private String pase; private Instant vence = Instant.EPOCH;
    public Lat21(@Value("${jlprime.c21.lat-url}") String base, @Value("${jlprime.c21.lat-client-id}") String cliente, @Value("${jlprime.c21.lat-client-secret}") String clave) { this.base = base.replaceAll("/+$", ""); this.cliente = cliente.strip(); this.clave = clave.strip(); }
    /** Cada petición se aparta del cupo antes de hacerla, también las repetidas. Vacío: sin control, solo para probar la credencial. */
    volatile Cupo21 cupo;
    public boolean configurada() { return !cliente.isEmpty() && !clave.isEmpty(); }
    /** En qué quedó la última comprobación. Nunca incluye la credencial. */
    public String estado() { return configurada() ? estado : "Falta la credencial"; }

    @EventListener(ApplicationReadyEvent.class) public void alArrancar() { if (configurada()) Thread.startVirtualThread(() -> { try { pase(); } catch (Cliente21.Error e) { LOG.warn("API Externa de 21Online: {}", estado); } }); }

    /** 21Online contestó, pero no con lo pedido. */
    static class Sin extends Cliente21.Error { final int codigo; Sin(int codigo) { super("21Online respondió " + codigo); this.codigo = codigo; } }
    public static final String RAIZ = "/api/v1/external/"; private static final int INTENTOS = 3; private static final long ESPERA_MAX_S = 30, AGOTADO_S = 6 * 3600;
    private long pausaMs = 500;      // 21Online permite 120 consultas por minuto; las pruebas la acortan
    /** Una consulta a la vez, con pausa. De un enlace solo se usa la ruta: el pase nunca sale a otro servidor. */
    public synchronized JsonNode leer(String enlace) {
        URI u = URI.create(enlace); if (u.getRawPath() == null || !u.getRawPath().startsWith(RAIZ) || u.normalize().getRawPath().length() != u.getRawPath().length()) throw new Cliente21.Error("21Online mandó un enlace que no es de su API");
        URI a = URI.create(base + u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery())); boolean renovado = false; String recurso = u.getRawPath().substring(RAIZ.length()).replaceAll("^(\\w+)(/removed)?.*", "$1$2");
        for (int i = 1; ; i++) {
            long espera = i; Cliente21.Error mal;
            try {
                Thread.sleep(pausaMs); String con = pase(); if (cupo != null) for (long ms; (ms = cupo.reserva(recurso, i > 1 || renovado)) > 0; ) Thread.sleep(ms); var x = http.send(HttpRequest.newBuilder(a).timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + con).header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString()); int c = x.statusCode();
                if (c == 200) return json.readTree(x.body()); if (cupo != null) cupo.mal(recurso);
                mal = new Sin(c); if (c == 401 && !renovado) { renovado = true; pase = null; continue; }
                if (c != 429 && c < 500) throw mal;
                boolean agotado = c == 429 && x.body().contains("quota_exceeded"); espera = Math.max(i, agotado ? AGOTADO_S : segundos(x.headers().firstValue("Retry-After").orElse("")));
                if (agotado) mal = new Cliente21.Error("21Online dice que se acabó el cupo del mes"); if (espera > ESPERA_MAX_S && cupo != null) cupo.pausa(Duration.ofSeconds(espera), mal.getMessage());
            } catch (tools.jackson.core.JacksonException e) { throw new Cliente21.Error("21Online no contestó datos");
            } catch (java.io.IOException e) { mal = new Cliente21.Error("21Online no respondió"); if (cupo != null) cupo.mal(recurso);
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
            if (i >= INTENTOS || espera > ESPERA_MAX_S) throw mal;
            try { Thread.sleep(espera * 1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
        }
    }

    /** 21Online no siempre dice qué permisos trae la credencial: sin ese dato se intenta, y un 403 lo da por negado hasta reiniciar. */
    public boolean permite(String permiso) { return configurada() && !negados.contains(permiso) && (permisos.isBlank() || List.of(permisos.split(" ")).contains(permiso)); }
    /** El prospecto más reciente de ese teléfono, leído en este momento. */
    public Optional<JsonNode> prospecto(String telefono) {
        String diez = telefono.substring(Math.max(0, telefono.length() - 10)), entro = ""; JsonNode r = null;
        for (JsonNode x : leer(RAIZ + "Lead?phone=" + diez + "&top=25").path("value")) {
            boolean suyo = false; for (JsonNode p : x.path("Phones")) { String n = p.path("number").asString("").replaceAll("\\D", ""); suyo |= n.length() >= 10 && n.length() <= 13 && n.endsWith(diez); }
            String en = x.path("OriginalEntryTimestamp").asString(""); if (suyo && !x.path("LeadKey").asString("").isEmpty() && en.compareTo(entro) >= 0) { r = x; entro = en; }
        }
        return Optional.ofNullable(r);
    }
    /** Una nota de hasta 500 letras en el historial de un prospecto. Se manda una sola vez: repetirla la duplica, y si no contesta no se sabe si quedó. */
    public synchronized void nota(String prospecto, String texto) {
        if (!prospecto.matches("[A-Za-z0-9_-]{1,64}")) throw new Cliente21.Error("Ese prospecto no es válido"); if (texto.isBlank() || texto.length() > 500) throw new Cliente21.Error("La nota debe tener de 1 a 500 letras");
        try {
            Thread.sleep(pausaMs); String con = pase(); if (cupo != null) for (long ms; (ms = cupo.reserva("LeadNotes", false)) > 0; ) Thread.sleep(ms);
            for (int i = 1; ; i++) {
            int c = http.send(HttpRequest.newBuilder(URI.create(base + RAIZ + "Lead/" + prospecto + "/notes")).timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + con).header("Accept", "application/json").header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(java.util.Map.of("text", texto)))).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            if (c == 403) negados.add("leads:notes"); if (c == 201) return; if (c != 429 || i >= INTENTOS) throw new Sin(c);
            Thread.sleep(i * 1000L); if (cupo != null) for (long ms; (ms = cupo.reserva("LeadNotes", true)) > 0; ) Thread.sleep(ms);      // con 429 no se guardó: repetir no duplica
            }
        } catch (java.io.IOException e) { throw new Cliente21.Error("21Online no contestó; no se sabe si la guardó");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
    }

    /** Segundos o una fecha: las dos formas valen. */
    static long segundos(String s) { if (s.matches("\\d{1,6}")) return Long.parseLong(s); try { return Math.clamp(Duration.between(Instant.now(), ZonedDateTime.parse(s, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)).toSeconds(), 0, 86_400); } catch (DateTimeException e) { return 0; } }

    /** El pase vigente; se renueva un minuto antes de vencer. */
    synchronized String pase() {
        if (pase != null && Instant.now().isBefore(vence)) return pase; pase = null;
        try {
            String quien = Base64.getEncoder().encodeToString((cod(cliente) + ":" + cod(clave)).getBytes(StandardCharsets.UTF_8));
            var x = http.send(HttpRequest.newBuilder(URI.create(base + "/oauth2/token")).timeout(Duration.ofSeconds(20)).header("Authorization", "Basic " + quien).header("Accept", "application/json").header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")).build(), HttpResponse.BodyHandlers.ofString());
            if (cupo != null) cupo.pase(x.statusCode() == 200); JsonNode r; try { r = json.readTree(x.body()); } catch (tools.jackson.core.JacksonException e) { r = json.createObjectNode(); }
            if (x.statusCode() != 200 || r.path("access_token").asString("").isEmpty()) { String e = r.path("error").asString(""); throw new Cliente21.Error("21Online respondió " + x.statusCode() + (e.matches("[a-z_]{3,40}") ? " (" + e + ")" : "") + " al pedir el pase"); }
            vence = Instant.now().plusSeconds(Math.max(0, r.path("expires_in").asLong(300) - 60)); pase = r.path("access_token").asString("");
            String s = r.path("scope").asString(""); permisos = s; estado = "Credencial aceptada. Permisos: " + (s.matches("[a-z0-9:_. -]{1,400}") ? s : "no los informa"); LOG.info("API Externa de 21Online: {}", estado); return pase;
        } catch (Cliente21.Error e) { estado = e.getMessage(); throw e;
        } catch (java.io.IOException e) { estado = "21Online no respondió"; throw new Cliente21.Error(estado);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
    }
    private static String cod(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
