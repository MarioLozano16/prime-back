package com.jlprime.api.c21;

import com.jlprime.api.bot.Lectura;
import com.jlprime.api.reparto.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.*;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.*;

/**
 * El calendario de Google de Comercialización, en espejo con 21Online: lo que alguien anota ahí con el nombre de un asesor le ocupa la hora, y cada visita confirmada se copia una sola vez.
 * Entra con una cuenta de servicio a la que el dueño le compartió el calendario. Sin ella no hace nada. No invita a nadie ni escribe datos del cliente.
 */
@Component
public class GoogleAgenda {
    private static final Duration ADELANTE = Duration.ofDays(60), VIEJO = Duration.ofHours(1); private static final int POR_VUELTA = 40;
    private final String cuenta, calendario; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Datos d; private final RestClient http; private final ObjectMapper json = new ObjectMapper(); private String token; private Instant vence = Instant.EPOCH;
    public GoogleAgenda(@Value("${jlprime.google.cuenta:}") String cuenta, @Value("${jlprime.google.calendario:}") String calendario, @Value("${jlprime.google.url:https://www.googleapis.com/calendar/v3}") String url, JdbcTemplate jdbc, TransactionTemplate tx, Datos d) {
        this.cuenta = cuenta; this.calendario = calendario.strip(); this.jdbc = jdbc; this.tx = tx; this.d = d; var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()); f.setReadTimeout(Duration.ofSeconds(20)); this.http = RestClient.builder().requestFactory(f).baseUrl(url).build();
    }
    public boolean listo() { return !cuenta.isBlank() && !calendario.isBlank(); }
    public synchronized void vuelta() {
        if (!listo()) return; Instant ya = d.reloj.ahora();
        try { leer(ya); copiar(ya); jdbc.update("update google_estado set copiada_en = ?, error = null, desde = null", ts(ya)); }
        catch (RuntimeException e) {       // lo leído se conserva y lo que falte se copia en la siguiente vuelta
            String no = e instanceof RestClientResponseException r ? switch (r.getStatusCode().value()) { case 401 -> "Google no aceptó la cuenta de servicio"; case 403 -> "Google no dio permiso, o se llegó al límite de solicitudes"; case 404 -> "No se encontró el calendario: falta compartirlo con la cuenta de servicio"; default -> "Google respondió " + r.getStatusCode().value(); } : e instanceof ResourceAccessException ? "No hubo conexión con Google" : "No se pudo leer el calendario";
            if (e instanceof RestClientResponseException r && r.getStatusCode().value() == 401) vence = Instant.EPOCH; jdbc.update("update google_estado set error = ?, desde = coalesce(desde, ?)", no, ts(ya));
            if (Boolean.TRUE.equals(jdbc.queryForObject("select desde <= ? from google_estado", Boolean.class, ts(ya.minus(VIEJO))))) d.alertaDelDia("GOOGLE_CALENDAR", no + ". Mientras tanto las horas libres pueden no estar al día y las visitas no se copian");
        }
    }
    /** Todo o nada: con una página a medias no se borra lo que ya se sabía. */
    private void leer(Instant ya) {
        record Ocupa(long asesor, String uid, Instant inicio, Instant fin, String titulo) { } var xs = new ArrayList<Ocupa>(); var equipo = jdbc.queryForList("select id, nombre from asesor where not prueba"); int sin = 0; String pagina = null;
        do {
            var u = UriComponentsBuilder.fromPath("/calendars/{c}/events").queryParam("singleEvents", true).queryParam("maxResults", 250).queryParam("timeZone", Horario.ZONA.getId()).queryParam("timeMin", ya.minus(Duration.ofDays(1)).toString()).queryParam("timeMax", ya.plus(ADELANTE).toString()); String p = pagina;
            JsonNode r = pide(HttpMethod.GET, u.build().toUriString() + (p == null ? "" : "&pageToken={p}"), null, p == null ? new Object[]{calendario} : new Object[]{calendario, p});
            if (r == null || !r.path("items").isArray()) throw new IllegalStateException("Respuesta incompleta");
            for (JsonNode e : r.path("items")) {
                if (e.path("status").asString("").equals("cancelled") || e.path("transparency").asString("").equals("transparent") || e.path("extendedProperties").path("private").has("salvia")) continue;
                Instant a = fecha(e.path("start")), b = fecha(e.path("end")); if (a == null || b == null || !b.isAfter(a)) continue; String titulo = e.path("summary").asString("Ocupado"); var de = equipo.stream().filter(x -> nombra(titulo, (String) x.get("nombre"))).toList(); if (de.isEmpty()) sin++;
                for (var x : de) xs.add(new Ocupa(((Number) x.get("id")).longValue(), e.path("id").asString(), a, b, titulo));
            }
            pagina = r.path("nextPageToken").asString(null);
        } while (pagina != null); int van = sin;
        tx.executeWithoutResult(s -> { jdbc.update("delete from cita21 where de = 'GOOGLE'"); for (Ocupa o : xs) jdbc.update("insert into cita21(asesor_id, uid, inicio, fin, titulo, de) values (?, ?, ?, ?, ?, 'GOOGLE') on conflict do nothing", o.asesor, "g:" + o.uid, ts(o.inicio), ts(o.fin), o.titulo); jdbc.update("update google_estado set leida_en = ?, sin_asesor = ?", ts(ya), van); });
    }
    /** Con nombre y primer apellido: «Ana» sola no dice cuál Ana. */
    static boolean nombra(String titulo, String nombre) { String[] n = Lectura.plano(nombre).strip().split("\\s+"); return n.length > 1 && (" " + Lectura.plano(titulo).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ").contains(" " + n[0] + " " + n[1] + " "); }
    private static Instant fecha(JsonNode x) { String t = x.path("dateTime").asString(null), dia = x.path("date").asString(null); return t != null ? OffsetDateTime.parse(t).toInstant() : dia != null ? LocalDate.parse(dia).atStartOfDay(Horario.ZONA).toInstant() : null; }

    private void copiar(Instant ya) {
        // Las visitas de Salvia y las de 21Online; si una está en los dos lados, va una vez. Lo que alguien ya puso en Google para ese asesor a esa hora, a mano o desde 21Online, no se duplica.
        var quiere = jdbc.queryForList("select 's' || c.id llave, a.id asesor_id, a.nombre, c.inicio, c.inicio + interval '45 minutes' fin, coalesce(c.lugar, '') lugar from cita c join asesor a on a.id = c.asesor_id and not exists (select 1 from cita21 g where g.de = 'GOOGLE' and g.asesor_id = a.id and g.inicio = c.inicio) join lead l on l.id = c.lead_id join cliente k on k.id = l.cliente_id where c.estado = 'CONFIRMADA' and c.inicio > ? and not a.prueba and not k.prueba "
            + "union all select 'c' || a.id || '|' || x.uid || '|' || extract(epoch from x.inicio)::bigint, a.id, a.nombre, x.inicio, x.fin, '' from cita21 x join asesor a on a.id = x.asesor_id where x.de <> 'GOOGLE' and x.inicio > ? and x.inicio < ? and not a.prueba and not exists (select 1 from cita21 g where g.de = 'GOOGLE' and g.asesor_id = a.id and g.inicio = x.inicio) and not exists (select 1 from cita c where c.asesor_id = a.id and c.inicio = x.inicio and c.estado = 'CONFIRMADA') order by inicio", ts(ya), ts(ya), ts(ya.plus(ADELANTE)));
        var hay = new HashMap<String, String>(); jdbc.query("select llave, huella from google_cita", r -> { hay.put(r.getString(1), r.getString(2)); }); var siguen = new HashSet<String>(); int van = 0; HttpClientErrorException mal = null;
        for (var x : quiere) {
            String k = (String) x.get("llave"), titulo = (k.startsWith("s") ? "Visita · " : "Cita · ") + x.get("nombre"), huella = titulo + "|" + x.get("inicio") + "|" + x.get("fin") + "|" + x.get("lugar"); siguen.add(k); if (huella.equals(hay.get(k))) continue; if (++van > POR_VUELTA) continue;
            var e = new LinkedHashMap<String, Object>(); e.put("id", id(k)); e.put("summary", titulo); e.put("location", x.get("lugar")); e.put("status", "confirmed"); e.put("start", hora((Timestamp) x.get("inicio"))); e.put("end", hora((Timestamp) x.get("fin"))); e.put("extendedProperties", Map.of("private", Map.of("salvia", k))); e.put("reminders", Map.of("useDefault", false));
            // Si se cortó antes de anotarlo, el evento ya existe con ese mismo identificador: se corrige, no se repite.
            try { if (hay.containsKey(k)) cambia(k, e); else pide(HttpMethod.POST, "/calendars/{c}/events?sendUpdates=none", e, calendario); }
            catch (HttpClientErrorException.Conflict z) { cambia(k, e); } catch (HttpClientErrorException.NotFound z) { if (!hay.containsKey(k)) throw z; pide(HttpMethod.POST, "/calendars/{c}/events?sendUpdates=none", e, calendario); }
            catch (HttpClientErrorException.BadRequest | HttpClientErrorException.Forbidden z) { mal = z; continue; }       // una que Google no acepte no detiene a las demás
            jdbc.update("insert into google_cita values (?, ?, ?, ?, ?) on conflict (llave) do update set asesor_id = excluded.asesor_id, inicio = excluded.inicio, huella = excluded.huella, copiada_en = excluded.copiada_en", k, x.get("asesor_id"), x.get("inicio"), huella, ts(ya));
        }
        for (var x : jdbc.queryForList("select llave, inicio from google_cita")) {
            String k = (String) x.get("llave"); if (siguen.contains(k)) continue;
            // La que ya pasó se queda en el calendario como constancia; la cancelada se quita.
            if (((Timestamp) x.get("inicio")).toInstant().isAfter(ya)) try { pide(HttpMethod.DELETE, "/calendars/{c}/events/{e}?sendUpdates=none", null, calendario, id(k)); } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Gone z) { }
            jdbc.update("delete from google_cita where llave = ?", k);
        }
        if (mal != null) throw mal;
    }
    private void cambia(String k, Map<String, Object> e) { pide(HttpMethod.PUT, "/calendars/{c}/events/{e}?sendUpdates=none", e, calendario, id(k)); }
    private static Map<String, String> hora(Timestamp t) { return Map.of("dateTime", t.toInstant().atZone(Horario.ZONA).toOffsetDateTime().toString(), "timeZone", Horario.ZONA.getId()); }
    /** Google admite de la «a» a la «v» y números. */
    static String id(String llave) { try { return "salvia" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(llave.getBytes(StandardCharsets.UTF_8)), 0, 16); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); } }

    private JsonNode pide(HttpMethod m, String ruta, Object cuerpo, Object... v) {
        var r = http.method(m).uri(ruta, v).header("Authorization", "Bearer " + token()); if (cuerpo != null) r.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(cuerpo)); String s = r.retrieve().body(String.class); return s == null || s.isBlank() ? null : json.readTree(s);
    }
    private String token() {
        Instant ya = Instant.now(); if (token != null && ya.isBefore(vence)) return token;
        try {
            JsonNode k = json.readTree(cuenta); String url = k.path("token_uri").asString("https://oauth2.googleapis.com/token"); var b = Base64.getUrlEncoder().withoutPadding();
            String x = b.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "." + b.encodeToString(json.writeValueAsString(Map.of("iss", k.path("client_email").asString(), "scope", "https://www.googleapis.com/auth/calendar.events", "aud", url, "iat", ya.getEpochSecond(), "exp", ya.getEpochSecond() + 3600)).getBytes(StandardCharsets.UTF_8));
            var s = Signature.getInstance("SHA256withRSA"); s.initSign(KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(k.path("private_key").asString().replaceAll("-----[A-Z ]+-----", ""))))); s.update(x.getBytes(StandardCharsets.UTF_8));
            JsonNode r = json.readTree(http.post().uri(java.net.URI.create(url)).contentType(MediaType.APPLICATION_FORM_URLENCODED).body("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=" + x + "." + b.encodeToString(s.sign())).retrieve().body(String.class));
            token = r.path("access_token").asString(); vence = ya.plusSeconds(r.path("expires_in").asLong(3600) - 120); return token;
        } catch (GeneralSecurityException | IllegalArgumentException | tools.jackson.core.JacksonException e) { throw new IllegalStateException("La cuenta de servicio está mal copiada"); }       // sin la causa: podría traer la llave
    }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }
}
