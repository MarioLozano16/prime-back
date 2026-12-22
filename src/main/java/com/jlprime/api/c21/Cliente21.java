package com.jlprime.api.c21;

import com.jlprime.api.Config;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** La única puerta a la API de 21Online. Solo lee: no existe forma de escribir desde aquí. Por confirmar con su documentación: cómo se manda la credencial. */
@Component
public class Cliente21 {
    public static class Error extends RuntimeException { public Error(String m) { super(m); } }
    private static final int INTENTOS = 3; private static final long PAUSA_MS = 300, ESPERA_MAX_S = 30;
    private final Config.C21 cfg; private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build(); private final ObjectMapper json = new ObjectMapper();
    public Cliente21(Config cfg) { this.cfg = cfg.c21(); }

    /** Una llamada a la vez y con pausa entre ellas, para no pasar de los límites. */
    public synchronized JsonNode leer(String ruta, Map<String, String> parametros) {
        String q = parametros.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        HttpRequest r = HttpRequest.newBuilder(URI.create(cfg.baseUrl().replaceAll("/+$", "") + ruta + (q.isEmpty() ? "" : "?" + q))).timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + cfg.apiKey()).header("Accept", "application/json").GET().build();
        for (int i = 1; ; i++) {
            long espera = i; String mal;
            try {
                Thread.sleep(PAUSA_MS); HttpResponse<String> x = http.send(r, HttpResponse.BodyHandlers.ofString()); int c = x.statusCode();
                if (c == 200) return json.readTree(x.body());
                mal = "21Online respondió " + c;
                if (c == 401 || c == 403) throw new Error(mal + ": revise la credencial y sus permisos");
                if (c != 429 && c < 500) throw new Error(mal);
                String s = x.headers().firstValue("Retry-After").orElse(""); if (s.matches("\\d{1,6}")) espera = Long.parseLong(s);
            } catch (java.io.IOException e) { mal = "21Online no respondió";
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Error("Consulta interrumpida"); }
            if (i == INTENTOS || espera > ESPERA_MAX_S) throw new Error(mal);        // la siguiente vuelta lo intenta de nuevo
            try { Thread.sleep(espera * 1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Error("Consulta interrumpida"); }
        }
    }
}
