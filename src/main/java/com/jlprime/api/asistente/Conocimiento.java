package com.jlprime.api.asistente;

import com.jlprime.api.bot.Lectura;
import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Manuales y procedimientos que Dirección aprueba y publica aquí. Solo responde lo publicado, vigente y permitido a quien pregunta. */
@Component
public class Conocimiento {
    /** Un renglón que empieza con # es el título de una sección. */
    public record Pasaje(Long id, String documento, String seccion, String categoria, int version, LocalDate fecha, String texto) { }
    public record Documento(Long id, String titulo, String categoria, String contenido, String permiso, LocalDate desde, LocalDate hasta, String fuente) { }
    static final List<String> CATEGORIAS = List.of("MANUAL", "PROCEDIMIENTO", "REGLAMENTO", "COMERCIAL", "CAPACITACION", "ADMINISTRATIVO", "OTRO");
    private final JdbcTemplate jdbc; private final Datos d; private final TransactionTemplate tx;
    public Conocimiento(JdbcTemplate jdbc, Datos d, TransactionTemplate tx) { this.jdbc = jdbc; this.d = d; this.tx = tx; }

    public List<Pasaje> buscar(String pregunta, Set<String> puede, boolean procedimientos) {
        String q = String.join(" or ", Arrays.stream(Lectura.plano(pregunta).split("[^a-z0-9ñ]+")).filter(w -> w.length() > 2).limit(20).toList()); if (q.isEmpty()) return List.of();
        boolean todo = puede.contains("admin.conocimiento"); String[] ps = puede.stream().filter(p -> p.startsWith("documentos.")).toArray(String[]::new); if (ps.length == 0 && !todo) return List.of();
        LocalDate hoy = d.reloj.mx().toLocalDate();
        return jdbc.query(c -> { var s = c.prepareStatement("select id, titulo, categoria, version, en, contenido from asistente_documento, websearch_to_tsquery('spanish', ?) q where estado = 'PUBLICADO' and (desde is null or desde <= ?) and (hasta is null or hasta >= ?) and (? or permiso = any(?)) and (not ? or categoria = 'PROCEDIMIENTO') and busca @@ q order by ts_rank(busca, q) desc, id limit 3");
                s.setString(1, q); s.setObject(2, hoy); s.setObject(3, hoy); s.setBoolean(4, todo); s.setArray(5, c.createArrayOf("text", ps)); s.setBoolean(6, procedimientos); return s; },
            (r, i) -> { String[] x = seccion(r.getString("contenido"), q); return new Pasaje(r.getLong("id"), r.getString("titulo"), x[0], r.getString("categoria"), r.getInt("version"), r.getTimestamp("en").toInstant().atZone(com.jlprime.api.reparto.Horario.ZONA).toLocalDate(), x[1]); });
    }
    /** La sección que más palabras de la pregunta menciona. */
    static String[] seccion(String contenido, String q) {
        String[] mejor = {"", ""}; int punto = -1; List<String> ws = Arrays.stream(q.split(" or ")).map(w -> w.length() > 5 ? w.substring(0, w.length() - 2) : w).toList();
        for (String s : contenido.split("(?m)^(?=#)")) {
            if (s.isBlank()) continue; boolean con = s.startsWith("#"); int fin = con && s.indexOf('\n') > 0 ? s.indexOf('\n') : con ? s.length() : 0; String titulo = con ? s.substring(0, fin).replaceAll("^#+\\s*", "").strip() : "", texto = s.substring(fin).strip(), plano = Lectura.plano(s);
            int n = (int) ws.stream().filter(w -> Pattern.compile("\\b" + w).matcher(plano).find()).count(); if (n > punto) { punto = n; mejor = new String[]{titulo, texto.isEmpty() ? titulo : Formato.corta(texto, 1800)}; }
        }
        return mejor;
    }
    public List<Map<String, Object>> todos() { return jdbc.queryForList("select id, titulo, categoria, contenido, permiso, estado, version, desde, hasta, fuente, autor, aprobo, en from asistente_documento order by estado = 'ARCHIVADO', titulo, id"); }
    public List<Map<String, Object>> versiones(Long id) { return jdbc.queryForList("select version, titulo, contenido, autor, en from asistente_documento_version where documento_id = ? order by version desc", id); }
    /** Cambiar un texto lo regresa a borrador: nada se publica sin que alguien lo apruebe otra vez. */
    public Long guardar(Long id, Documento x, Usuario u) {
        if (x.titulo() == null || x.titulo().isBlank() || x.titulo().length() > 200) throw new IllegalArgumentException("Falta el título"); if (x.contenido() == null || x.contenido().isBlank() || x.contenido().length() > 60_000) throw new IllegalArgumentException("El contenido va de 1 a 60,000 letras");
        if (!CATEGORIAS.contains(x.categoria())) throw new IllegalArgumentException("Categoría desconocida"); if (x.permiso() == null || !x.permiso().startsWith("documentos.") || !Permisos.TODOS.containsKey(x.permiso())) throw new IllegalArgumentException("Elige quién puede consultarlo");
        if (x.desde() != null && x.hasta() != null && x.hasta().isBefore(x.desde())) throw new IllegalArgumentException("La vigencia termina antes de empezar"); Timestamp ya = Timestamp.from(d.reloj.ahora());
        return tx.execute(t -> {
            Long r = id; int v = 1;
            if (id == null) r = jdbc.queryForObject("insert into asistente_documento(titulo, categoria, contenido, permiso, desde, hasta, fuente, autor, en) values (?,?,?,?,?,?,?,?,?) returning id", Long.class, x.titulo().strip(), x.categoria(), x.contenido(), x.permiso(), x.desde(), x.hasta(), x.fuente() == null ? "" : x.fuente(), u.nombre, ya);
            else v = jdbc.query("update asistente_documento set titulo=?, categoria=?, contenido=?, permiso=?, desde=?, hasta=?, fuente=?, autor=?, en=?, aprobo=null, estado='BORRADOR', version=version+1 where id=? returning version", (rs, i) -> rs.getInt(1), x.titulo().strip(), x.categoria(), x.contenido(), x.permiso(), x.desde(), x.hasta(), x.fuente() == null ? "" : x.fuente(), u.nombre, ya, id).stream().findFirst().orElseThrow();
            jdbc.update("insert into asistente_documento_version(documento_id, version, titulo, contenido, autor, en) values (?,?,?,?,?,?)", r, v, x.titulo().strip(), x.contenido(), u.nombre, ya);
            d.auditar(u, "ASISTENTE_DOCUMENTO", x.titulo().strip(), "Versión " + v + " en borrador"); return r;
        });
    }
    private static final Map<String, List<String>> PASOS = Map.of("APROBADO", List.of("BORRADOR", "PUBLICADO"), "PUBLICADO", List.of("APROBADO"), "ARCHIVADO", List.of("BORRADOR", "APROBADO", "PUBLICADO"), "BORRADOR", List.of("ARCHIVADO", "APROBADO"));
    public void estado(Long id, String a, Usuario u) {
        Map<String, Object> m = jdbc.queryForList("select titulo, estado, version from asistente_documento where id = ?", id).stream().findFirst().orElseThrow();
        if (!PASOS.getOrDefault(a, List.of()).contains(m.get("estado"))) throw new IllegalArgumentException(a.equals("PUBLICADO") ? "Primero hay que aprobarlo" : "No se puede pasar a ese estado");
        jdbc.update("update asistente_documento set estado = ?, aprobo = case when ? = 'APROBADO' then ? when ? = 'BORRADOR' then null else aprobo end where id = ?", a, a, u.nombre, a, id); d.auditar(u, "ASISTENTE_DOCUMENTO", (String) m.get("titulo"), "Versión " + m.get("version") + " " + a.toLowerCase());
    }
}
