package com.jlprime.api.c21;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.Base64;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** La «API Externa» de la 21Online nueva. Aquí solo se lee: no existe forma de escribir. Documentación: https://api.21online.lat/api/v1/external/docs */
@Component
public class Lat21 {
    private static final Logger LOG = LoggerFactory.getLogger(Lat21.class);
    private final String base, cliente, clave; private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build(); private final ObjectMapper json = new ObjectMapper();
    private volatile String estado = "Sin comprobar"; private String pase; private Instant vence = Instant.EPOCH;
    public Lat21(@Value("${jlprime.c21.lat-url}") String base, @Value("${jlprime.c21.lat-client-id}") String cliente, @Value("${jlprime.c21.lat-client-secret}") String clave) { this.base = base.replaceAll("/+$", ""); this.cliente = cliente.strip(); this.clave = clave.strip(); }
    /** Cada petición gasta del cupo del mes, también las repetidas. */
    volatile Runnable cuenta = () -> { };
    public boolean configurada() { return !cliente.isEmpty() && !clave.isEmpty(); }
    /** En qué quedó la última comprobación. Nunca incluye la credencial. */
    public String estado() { return configurada() ? estado : "Falta la credencial"; }

    @EventListener(ApplicationReadyEvent.class) public void alArrancar() { if (configurada()) Thread.startVirtualThread(() -> { try { pase(); } catch (Cliente21.Error e) { LOG.warn("API Externa de 21Online: {}", estado); } }); }

    /** 21Online contestó, pero no con lo pedido. */
    static class Sin extends Cliente21.Error { final int codigo; Sin(int codigo) { super("21Online respondió " + codigo); this.codigo = codigo; } }
    static final String RAIZ = "/api/v1/external/"; private static final int INTENTOS = 3; private static final long PAUSA_MS = 500, ESPERA_MAX_S = 30;      // 21Online permite 120 consultas por minuto
    /** Una consulta a la vez, con pausa. De un enlace solo se usa la ruta: el pase nunca sale a otro servidor. */
    public synchronized JsonNode leer(String enlace) {
        URI u = URI.create(enlace); if (u.getRawPath() == null || !u.getRawPath().startsWith(RAIZ) || u.normalize().getRawPath().length() != u.getRawPath().length()) throw new Cliente21.Error("21Online mandó un enlace que no es de su API");
        URI a = URI.create(base + u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery())); boolean renovado = false;
        for (int i = 1; ; i++) {
            long espera = i; Cliente21.Error mal;
            try {
                Thread.sleep(PAUSA_MS); String con = pase(); cuenta.run(); var x = http.send(HttpRequest.newBuilder(a).timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + con).header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString()); int c = x.statusCode();
                if (c == 200) return json.readTree(x.body());
                mal = new Sin(c); if (c == 401 && !renovado) { renovado = true; pase = null; continue; }
                if (c != 429 && c < 500) throw mal;
                String s = x.headers().firstValue("Retry-After").orElse(""); if (s.matches("\\d{1,6}")) espera = Long.parseLong(s);
            } catch (tools.jackson.core.JacksonException e) { throw new Cliente21.Error("21Online no contestó datos");
            } catch (java.io.IOException e) { mal = new Cliente21.Error("21Online no respondió");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
            if (i >= INTENTOS || espera > ESPERA_MAX_S) throw mal;
            try { Thread.sleep(espera * 1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
        }
    }

    /** El pase vigente; se renueva un minuto antes de vencer. */
    synchronized String pase() {
        if (pase != null && Instant.now().isBefore(vence)) return pase; pase = null;
        try {
            String quien = Base64.getEncoder().encodeToString((cod(cliente) + ":" + cod(clave)).getBytes(StandardCharsets.UTF_8));
            var x = http.send(HttpRequest.newBuilder(URI.create(base + "/oauth2/token")).timeout(Duration.ofSeconds(20)).header("Authorization", "Basic " + quien).header("Accept", "application/json").header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")).build(), HttpResponse.BodyHandlers.ofString());
            JsonNode r; try { r = json.readTree(x.body()); } catch (tools.jackson.core.JacksonException e) { r = json.createObjectNode(); }
            if (x.statusCode() != 200 || r.path("access_token").asString("").isEmpty()) { String e = r.path("error").asString(""); throw new Cliente21.Error("21Online respondió " + x.statusCode() + (e.matches("[a-z_]{3,40}") ? " (" + e + ")" : "") + " al pedir el pase"); }
            vence = Instant.now().plusSeconds(Math.max(0, r.path("expires_in").asLong(300) - 60)); pase = r.path("access_token").asString("");
            String s = r.path("scope").asString(""); estado = "Credencial aceptada. Permisos: " + (s.matches("[a-z0-9:_. -]{1,400}") ? s : "no los informa"); LOG.info("API Externa de 21Online: {}", estado); return pase;
        } catch (Cliente21.Error e) { estado = e.getMessage(); throw e;
        } catch (java.io.IOException e) { estado = "21Online no respondió"; throw new Cliente21.Error(estado);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Cliente21.Error("Consulta interrumpida"); }
    }
    private static String cod(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
