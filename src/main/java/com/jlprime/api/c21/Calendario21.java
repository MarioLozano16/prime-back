package com.jlprime.api.c21;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Las citas de 21Online por su mecanismo oficial: el enlace de suscripción (iCalendar) que cada usuario genera en «Conectar calendario». Es de una vía, tarda en actualizarse y trae solo las citas de ese usuario.
 * Sin enlaces no lee nada.
 */
@Component
public class Calendario21 {
    public record Cita(String uid, Instant inicio, Instant fin, String titulo) { }
    private static final int TOPE = 2_000_000; private static final Duration VIEJO = Duration.ofHours(6);
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Datos d; private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    public Calendario21(JdbcTemplate jdbc, TransactionTemplate tx, Datos d) { this.jdbc = jdbc; this.tx = tx; this.d = d; }

    /** Solo acepta direcciones de 21Online: nadie puede hacer que el servidor visite otra cosa. */
    public void guardar(long asesor, String enlace, Usuario u) {
        if (enlace == null || enlace.isBlank()) { jdbc.update("delete from calendario21 where asesor_id = ?", asesor); jdbc.update("delete from cita21 where asesor_id = ? and de = 'ENLACE'", asesor); d.auditar(u, "CALENDARIO_21", "asesor " + asesor, "quitado"); return; }
        String url = enlace.strip().replaceFirst("^webcals?://", "https://"); URI x; try { x = URI.create(url); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("Ese enlace no sirve"); }
        if (!"https".equals(x.getScheme()) || x.getHost() == null || !x.getHost().matches("(?i)([a-z0-9-]+\\.)*21online\\.lat") || x.getUserInfo() != null || x.getPort() != -1) throw new IllegalArgumentException("Tiene que ser el enlace que da 21Online en «Conectar calendario»");
        if (jdbc.queryForObject("select count(*) from asesor where id = ? and not prueba", Integer.class, asesor) == 0) throw new IllegalArgumentException("Ese asesor no existe");
        jdbc.update("insert into calendario21(asesor_id, url, quien, en) values (?, ?, ?, ?) on conflict (asesor_id) do update set url = excluded.url, quien = excluded.quien, en = excluded.en, leido_en = null, error = null", asesor, url, u.nombre, ts(d.reloj.ahora())); d.auditar(u, "CALENDARIO_21", "asesor " + asesor, "enlace guardado");
    }
    public void vuelta() {
        for (var x : jdbc.queryForList("select asesor_id, url from calendario21 order by asesor_id")) {
            long a = ((Number) x.get("asesor_id")).longValue(); Instant ya = d.reloj.ahora();
            try {
                var citas = leer(bajar(URI.create((String) x.get("url"))));
                tx.executeWithoutResult(s -> { jdbc.update("delete from cita21 where asesor_id = ? and de <> 'GOOGLE'", a); for (Cita c : citas) if (c.fin.isAfter(ya.minus(Duration.ofDays(1)))) jdbc.update("insert into cita21 values (?, ?, ?, ?, ?) on conflict do nothing", a, c.uid, ts(c.inicio), ts(c.fin), c.titulo); jdbc.update("update calendario21 set leido_en = ?, error = null where asesor_id = ?", ts(ya), a); });
            } catch (IOException | RuntimeException e) { jdbc.update("update calendario21 set error = ? where asesor_id = ?", "No se pudo leer su calendario de 21Online", a); }      // conserva lo último que se leyó
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }
    public String bajar(URI u) throws IOException, InterruptedException {
        var r = http.send(HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(15)).header("Accept", "text/calendar").build(), HttpResponse.BodyHandlers.ofInputStream()); var in = r.body();
        // El plazo de arriba solo cubre hasta los encabezados: si el resto se estanca, se corta.
        var corta = java.util.concurrent.CompletableFuture.delayedExecutor(20, java.util.concurrent.TimeUnit.SECONDS); var listo = new java.util.concurrent.atomic.AtomicBoolean(); corta.execute(() -> { if (!listo.get()) try { in.close(); } catch (IOException e) { } });
        try (in) { byte[] b = in.readNBytes(TOPE + 1); listo.set(true); if (r.statusCode() != 200 || b.length > TOPE) throw new IOException("Respuesta " + r.statusCode()); return new String(b, StandardCharsets.UTF_8); }
    }

    /** shortcut: no expande citas repetidas (RRULE), 21Online no las ofrece en su formulario; agregarlo si un calendario las trae. */
    public static List<Cita> leer(String ics) {
        if (!ics.stripLeading().startsWith("BEGIN:VCALENDAR")) throw new IllegalArgumentException("No es un calendario"); var xs = new ArrayList<Cita>(); Map<String, String[]> e = null; int dentro = 0;
        for (String l : ics.replaceAll("\r?\n[ \t]", "").split("\r?\n")) {
            if (l.equals("BEGIN:VEVENT")) { e = new HashMap<>(); dentro = 0; continue; } if (e == null) continue; if (l.startsWith("BEGIN:")) { dentro++; continue; } if (l.startsWith("END:") && !l.equals("END:VEVENT")) { dentro--; continue; }
            if (l.equals("END:VEVENT")) { Cita c = cita(e); if (c != null) xs.add(c); e = null; continue; }
            int i = l.indexOf(':'); if (dentro > 0 || i < 0) continue; String[] k = l.substring(0, i).split(";", 2); e.put(k[0].toUpperCase(), new String[]{l.substring(i + 1), k.length > 1 ? k[1] : ""});
        }
        return xs;
    }
    private static Cita cita(Map<String, String[]> e) {
        if (!e.containsKey("UID") || !e.containsKey("DTSTART") || e.containsKey("STATUS") && e.get("STATUS")[0].equalsIgnoreCase("CANCELLED")) return null;
        String[] de = e.get("DTSTART"); Instant a = fecha(de), b = e.containsKey("DTEND") ? fecha(e.get("DTEND")) : e.containsKey("DURATION") ? a.plus(Duration.parse(e.get("DURATION")[0])) : a.plus(de[0].length() == 8 ? Duration.ofDays(1) : Duration.ofHours(1));
        return b.isAfter(a) ? new Cita(e.get("UID")[0], a, b, e.containsKey("SUMMARY") ? e.get("SUMMARY")[0].replaceAll("\\\\([,;\\\\])", "$1").replaceAll("\\\\[nN]", " ") : "Ocupado") : null;
    }
    private static Instant fecha(String[] x) {
        String v = x[0]; if (v.length() == 8) return LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(Horario.ZONA).toInstant(); var f = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
        if (v.endsWith("Z")) return LocalDateTime.parse(v.substring(0, v.length() - 1), f).toInstant(ZoneOffset.UTC);
        var m = java.util.regex.Pattern.compile("TZID=\"?([^;\"]+)").matcher(x[1]); return LocalDateTime.parse(v, f).atZone(m.find() ? ZoneId.of(m.group(1)) : Horario.ZONA).toInstant();
    }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }

    /** Un día del equipo: su guardia, sus descansos, lo que dice su calendario y si ahora puede recibir. Nunca devuelve el enlace. */
    public List<Map<String, Object>> disponibilidad(LocalDate dia) {
        Timestamp a = ts(dia.atStartOfDay(Horario.ZONA).toInstant()), b = ts(dia.plusDays(1).atStartOfDay(Horario.ZONA).toInstant()), ya = ts(d.reloj.ahora()); var fecha = java.sql.Date.valueOf(dia); var hoy = java.sql.Date.valueOf(d.reloj.mx().toLocalDate());
        var xs = jdbc.queryForList("select a.id, a.nombre, g.inicio, g.fin, g.origen, case when not a.recibe then 'No recibe clientes' when r.participa is false then 'No participa en el reparto' when r.ausente_desde <= ? and coalesce(r.ausente_hasta, 'infinity'::date) >= ? then 'Ausente' when exists(select 1 from asesor_pausa p where p.asesor_id = a.id and p.desde <= ? and coalesce(p.hasta, 'infinity') > ?) then 'En un descanso' end impide, k.asesor_id is not null calendario, k.leido_en, k.error, coalesce(k.leido_en < ?, false) atrasado, case when k.asesor_id is null then (select leida_en from agenda21 where dia = ?) end agenda "
            + "from asesor a left join guardia g on g.asesor_id = a.id and g.fecha = ? left join asesor_reparto r on r.asesor_id = a.id left join calendario21 k on k.asesor_id = a.id where not a.prueba and (a.recibe or g.id is not null) order by g.id is null, g.inicio, a.nombre", hoy, hoy, ya, ya, ts(d.reloj.ahora().minus(VIEJO)), fecha, fecha);
        for (var x : xs) { x.put("pausas", jdbc.queryForList("select id, desde, hasta, motivo, quien from asesor_pausa where asesor_id = ? and desde < ? and coalesce(hasta, 'infinity') > ? order by desde", x.get("id"), b, a)); x.put("citas", jdbc.queryForList("select inicio, fin, titulo from cita21 where asesor_id = ? and inicio < ? and fin > ? order by inicio", x.get("id"), b, a)); } return xs;
    }
}
