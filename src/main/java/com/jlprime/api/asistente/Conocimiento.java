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
    public record Documento(Long id, String titulo, String categoria, String contenido, String permiso, LocalDate desde, LocalDate hasta, String fuente, Integer prioridad) { int orden() { return prioridad == null ? 0 : prioridad; } }
    static final List<String> CATEGORIAS = List.of("MANUAL", "PROCEDIMIENTO", "REGLAMENTO", "COMERCIAL", "CAPACITACION", "ADMINISTRATIVO", "OTRO");
    private final JdbcTemplate jdbc; private final Datos d; private final TransactionTemplate tx;
    public Conocimiento(JdbcTemplate jdbc, Datos d, TransactionTemplate tx) { this.jdbc = jdbc; this.d = d; this.tx = tx; }

    public List<Pasaje> buscar(String pregunta, Set<String> puede, boolean procedimientos) {
        String q = String.join(" or ", Arrays.stream(Lectura.plano(pregunta).split("[^a-z0-9ñ]+")).filter(w -> w.length() > 2).limit(20).toList()); if (q.isEmpty()) return List.of();
        boolean todo = puede.contains("admin.conocimiento"); String[] ps = puede.stream().filter(p -> p.startsWith("documentos.")).toArray(String[]::new); if (ps.length == 0 && !todo) return List.of();
        LocalDate hoy = d.reloj.mx().toLocalDate();
        return jdbc.query(c -> { var s = c.prepareStatement("select id, titulo, categoria, version, en, contenido from asistente_documento, websearch_to_tsquery('spanish', ?) q where estado = 'PUBLICADO' and (desde is null or desde <= ?) and (hasta is null or hasta >= ?) and (? or permiso = any(?)) and (not ? or categoria = 'PROCEDIMIENTO') and busca @@ q order by ts_rank(busca, q) * (1 + prioridad * 0.2) desc, en desc, id limit 3");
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
    public List<Map<String, Object>> todos() { return jdbc.queryForList("select id, titulo, categoria, contenido, permiso, estado, version, desde, hasta, fuente, prioridad, autor, aprobo, en from asistente_documento order by estado = 'ARCHIVADO', titulo, id"); }
    public List<Map<String, Object>> versiones(Long id) { return jdbc.queryForList("select version, titulo, contenido, autor, en from asistente_documento_version where documento_id = ? order by version desc", id); }
    /** Cambiar un texto lo regresa a borrador: nada se publica sin que alguien lo apruebe otra vez. */
    public Long guardar(Long id, Documento x, Usuario u) {
        if (x.titulo() == null || x.titulo().isBlank() || x.titulo().length() > 200) throw new IllegalArgumentException("Falta el título"); if (x.contenido() == null || x.contenido().isBlank() || x.contenido().length() > 60_000) throw new IllegalArgumentException("El contenido va de 1 a 60,000 letras");
        if (!CATEGORIAS.contains(x.categoria())) throw new IllegalArgumentException("Categoría desconocida"); if (x.permiso() == null || !x.permiso().startsWith("documentos.") || !Permisos.TODOS.containsKey(x.permiso())) throw new IllegalArgumentException("Elige quién puede consultarlo");
        if (x.orden() < 0 || x.orden() > 9) throw new IllegalArgumentException("La prioridad va de 0 a 9");
        if (x.desde() != null && x.hasta() != null && x.hasta().isBefore(x.desde())) throw new IllegalArgumentException("La vigencia termina antes de empezar"); Timestamp ya = Timestamp.from(d.reloj.ahora());
        return tx.execute(t -> {
            Long r = id; int v = 1;
            if (id == null) r = jdbc.queryForObject("insert into asistente_documento(titulo, categoria, contenido, permiso, desde, hasta, fuente, prioridad, autor, en) values (?,?,?,?,?,?,?,?,?,?) returning id", Long.class, x.titulo().strip(), x.categoria(), x.contenido(), x.permiso(), x.desde(), x.hasta(), x.fuente() == null ? "" : x.fuente(), x.orden(), u.nombre, ya);
            else v = jdbc.query("update asistente_documento set titulo=?, categoria=?, contenido=?, permiso=?, desde=?, hasta=?, fuente=?, prioridad=?, autor=?, en=?, aprobo=null, estado='BORRADOR', version=version+1 where id=? returning version", (rs, i) -> rs.getInt(1), x.titulo().strip(), x.categoria(), x.contenido(), x.permiso(), x.desde(), x.hasta(), x.fuente() == null ? "" : x.fuente(), x.orden(), u.nombre, ya, id).stream().findFirst().orElseThrow();
            jdbc.update("insert into asistente_documento_version(documento_id, version, titulo, contenido, autor, en) values (?,?,?,?,?,?)", r, v, x.titulo().strip(), x.contenido(), u.nombre, ya);
            d.auditar(u, "ASISTENTE_DOCUMENTO", x.titulo().strip(), "Versión " + v + " en borrador"); return r;
        });
    }
    /** El texto de un PDF, DOCX, TXT o MD. No guarda nada: regresa al formulario para revisarlo antes de crear el borrador. */
    static String leer(String nombre, byte[] b) {
        String n = nombre == null ? "" : nombre.toLowerCase(), t;
        try {
            if (n.endsWith(".pdf")) try (var pdf = org.apache.pdfbox.Loader.loadPDF(b, "", null, null, org.apache.pdfbox.io.IOUtils.createTempFileOnlyStreamCache())) { if (pdf.getNumberOfPages() > 150) throw new IllegalArgumentException("El PDF tiene más de 150 páginas: súbelo por partes"); var w = new Corto(); new org.apache.pdfbox.text.PDFTextStripper().writeText(pdf, w); t = w.toString(); }
            else if (n.endsWith(".docx")) t = docx(b); else if (n.matches(".*\\.(txt|md|markdown)")) t = new String(b, java.nio.charset.StandardCharsets.UTF_8); else throw new IllegalArgumentException("Sube un PDF, DOCX, TXT o MD");
        } catch (java.io.IOException | org.xml.sax.SAXException | javax.xml.parsers.ParserConfigurationException e) { throw new IllegalArgumentException("No se pudo leer ese archivo: puede estar dañado o protegido"); }
        t = t.replace("\u0000", "").replace("\uFEFF", "").replace("\r", "").replaceAll("[ \\t]+\n", "\n").replaceAll("\n{3,}", "\n\n").strip(); if (t.isEmpty()) throw new IllegalArgumentException("Ese archivo no tiene texto: si es un escaneo, hay que escribirlo"); if (t.length() > 60_000) throw new IllegalArgumentException("Tiene " + t.length() + " letras y el máximo son 60,000: súbelo por partes"); return t;
    }
    /** El servidor tiene poca memoria: un archivo chico puede abrirse en uno enorme, así que se corta al leer y no al final. */
    private static final int TOPE = 120_000; private static final String LARGO = "Ese documento tiene demasiado texto: súbelo por partes";
    private static class Corto extends java.io.StringWriter {
        @Override public void write(String s) { super.write(s); tope(); }
        @Override public void write(String s, int i, int n) { super.write(s, i, n); tope(); }
        @Override public void write(char[] c, int i, int n) { super.write(c, i, n); tope(); }
        private void tope() { if (getBuffer().length() > TOPE) throw new IllegalArgumentException(LARGO); }
    }
    /** Un DOCX es un zip: solo se abre el documento, con tope de tamaño y sin permitir referencias externas. */
    private static String docx(byte[] b) throws java.io.IOException, org.xml.sax.SAXException, javax.xml.parsers.ParserConfigurationException {
        byte[] x = null; try (var z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(b))) { for (var e = z.getNextEntry(); e != null && x == null; e = z.getNextEntry()) if (e.getName().equals("word/document.xml")) x = z.readNBytes(3_000_001); }
        if (x == null) throw new java.io.IOException("sin documento"); if (x.length > 3_000_000) throw new IllegalArgumentException("Ese documento es demasiado grande");
        var f = javax.xml.parsers.SAXParserFactory.newInstance(); f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); StringBuilder t = new StringBuilder();
        f.newSAXParser().parse(new java.io.ByteArrayInputStream(x), new org.xml.sax.helpers.DefaultHandler() {
            private boolean texto; private int desde;
            @Override public void startElement(String u, String l, String q, org.xml.sax.Attributes a) { switch (q) { case "w:p" -> desde = t.length(); case "w:t" -> texto = true; case "w:tab" -> t.append(' '); case "w:br" -> t.append('\n'); case "w:pStyle" -> { if (Objects.toString(a.getValue("w:val"), "").matches("(?i)(heading|t[ií]tulo|title).*")) t.insert(desde, "# "); } default -> { } } }
            @Override public void endElement(String u, String l, String q) { if (q.equals("w:t")) texto = false; if (q.equals("w:p")) t.append('\n'); }
            @Override public void characters(char[] c, int i, int n) { if (texto) t.append(c, i, n); if (t.length() > TOPE) throw new IllegalArgumentException(LARGO); }
        }); return t.toString();
    }
    private static final Map<String, List<String>> PASOS = Map.of("APROBADO", List.of("BORRADOR", "PUBLICADO"), "PUBLICADO", List.of("APROBADO"), "ARCHIVADO", List.of("BORRADOR", "APROBADO", "PUBLICADO"), "BORRADOR", List.of("ARCHIVADO", "APROBADO"));
    public void estado(Long id, String a, Usuario u) {
        Map<String, Object> m = jdbc.queryForList("select titulo, estado, version from asistente_documento where id = ?", id).stream().findFirst().orElseThrow();
        if (!PASOS.getOrDefault(a, List.of()).contains(m.get("estado"))) throw new IllegalArgumentException(a.equals("PUBLICADO") ? "Primero hay que aprobarlo" : "No se puede pasar a ese estado");
        jdbc.update("update asistente_documento set estado = ?, aprobo = case when ? = 'APROBADO' then ? when ? = 'BORRADOR' then null else aprobo end where id = ?", a, a, u.nombre, a, id); d.auditar(u, "ASISTENTE_DOCUMENTO", (String) m.get("titulo"), "Versión " + m.get("version") + " " + a.toLowerCase());
    }
}
