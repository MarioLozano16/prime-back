package com.jlprime.api.bot;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** Reporte a dirección a las 9:00 y 20:30. Las cifras las calcula la base; la IA solo las explica. */
@Component
public class Reportes {
    private static final LocalTime MANANA = LocalTime.of(9, 0), NOCHE = LocalTime.of(20, 30);
    private final Repos.Reportes reportes; private final OpenAi ia; private final Datos d; private final JdbcTemplate jdbc; private final ObjectMapper json;
    public Reportes(Repos.Reportes reportes, OpenAi ia, Datos d, JdbcTemplate jdbc, ObjectMapper json) { this.reportes = reportes; this.ia = ia; this.d = d; this.jdbc = jdbc; this.json = json; }

    /** Si la app estaba dormida a la hora, lo hace al despertar. */
    public void vuelta() {
        ZonedDateTime t = d.reloj.mx(); LocalDate hoy = t.toLocalDate();
        if (Horario.cerrado(hoy)) return;
        if (!t.toLocalTime().isBefore(MANANA) && !reportes.existsByTipoAndDia("MANANA", hoy)) hacer("MANANA", hoy.minusDays(1).atTime(NOCHE), hoy.atTime(MANANA));
        if (!t.toLocalTime().isBefore(NOCHE) && !reportes.existsByTipoAndDia("NOCHE", hoy)) hacer("NOCHE", hoy.atTime(MANANA), hoy.atTime(NOCHE));
    }
    public Reporte ahora() { ZonedDateTime t = d.reloj.mx(); return hacer("MANUAL", t.toLocalDate().atStartOfDay(), t.toLocalDateTime()); }

    private Reporte hacer(String tipo, LocalDateTime de, LocalDateTime a) {
        Reporte r = new Reporte();
        r.tipo = tipo; r.dia = d.reloj.mx().toLocalDate(); r.desde = de.atZone(Horario.ZONA).toInstant(); r.hasta = a.atZone(Horario.ZONA).toInstant(); r.en = d.reloj.ahora(); r.cifras = cifras(r.desde, r.hasta);
        String t = redactar(r.cifras); r.conIa = t != null; r.texto = t != null ? t : llano(r.cifras);
        try { return reportes.save(r); } catch (DataIntegrityViolationException e) { return r; }     // otra copia de la app ya lo hizo
    }
    private Map<String, Object> cifras(Instant de, Instant a) {
        var x = java.sql.Timestamp.from(de); var y = java.sql.Timestamp.from(a);
        String real = " l join cliente c on c.id = l.cliente_id and not c.prueba ", ev = "select count(*) from lead_evento e join lead l on l.id = e.lead_id join cliente c on c.id = l.cliente_id and not c.prueba where e.en >= ? and e.en < ? and e.tipo = ";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Clientes que llegaron", n("select count(*) from lead" + real + "where llego_en >= ? and llego_en < ?", x, y));
        m.put("Atendidos por su asesor", n("select count(*) from lead" + real + "where atendido_en >= ? and atendido_en < ?", x, y));
        m.put("Minutos promedio del aviso al primer mensaje", n("select coalesce(round(avg(extract(epoch from atendido_en - coalesce(aviso_en, asignado_en)) / 60)), 0)::bigint from lead" + real + "where atendido_en >= ? and atendido_en < ? and atendido_en >= coalesce(aviso_en, asignado_en)", x, y));
        m.put("Pasaron a otro asesor", n(ev + "'PASA'", x, y));
        m.put("Pasaron a Calificado", n(ev + "'CALIFICADO'", x, y));
        m.put("Pidieron visita", n(ev + "'PIDE_VISITA'", x, y));
        m.put("Faltas de asesores", n("select count(*) from falta f join asesor s on s.id = f.asesor_id and not s.prueba where f.cuenta and not f.quitada and f.en >= ? and f.en < ?", x, y));
        m.put("Esperan atención ahora", n("select count(*) from lead" + real + "where reparto <> 'ATENDIDO' and etapa not in ('GANADO','PERDIDO')"));
        m.put("Interés alto sin cerrar", n("select count(*) from lead" + real + "where temperatura = 'CALIENTE' and etapa not in ('GANADO','PERDIDO')"));
        m.put("Alertas urgentes abiertas", n("select count(*) from alerta z join lead l on l.id = z.lead_id join cliente c on c.id = l.cliente_id and not c.prueba where z.urgente and not z.resuelta"));
        return m;
    }
    private long n(String q, Object... p) { return jdbc.queryForObject(q, Long.class, p); }
    static String llano(Map<String, Object> c) { StringBuilder s = new StringBuilder(); c.forEach((k, v) -> s.append(k).append(": ").append(v).append(".\n")); return s.toString().strip(); }

    private String redactar(Map<String, Object> cifras) {
        if (!ia.disponible() || cifras.values().stream().allMatch(v -> v.equals(0L))) return null;
        try {
            var r = ia.responder(ia.modelo(), "Escribes un reporte breve para la dirección de una inmobiliaria: de tres a cinco frases claras en español de México, sin Markdown. Di primero lo que requiere atención. Usa solo las cifras que recibes, con dígitos; no calcules otras ni supongas causas.",
                    List.of(Map.of("role", "user", "content", json.writeValueAsString(cifras))), List.of(), false, null, "reporte");
            StringBuilder t = new StringBuilder();
            for (JsonNode x : r.salida()) for (JsonNode y : x.path("content")) if (y.path("type").asString("").equals("output_text")) t.append(y.path("text").asString(""));
            Set<String> van = new HashSet<>(); cifras.values().forEach(v -> van.add(v.toString()));
            for (Matcher m = Pattern.compile("\\d+").matcher(t); m.find(); ) if (!van.contains(m.group())) return null;    // una cifra inventada: mejor las de la base
            return !r.completa() || t.toString().isBlank() ? null : t.toString().strip();
        } catch (OpenAi.Error e) { return null; }
    }
}
