package com.jlprime.api.web;

import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.io.IOException;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.*;

/** Directorio y guardias de la oficina desde un archivo: Excel, CSV, o los .json que guardaba el sistema anterior. Primero muestra qué cambiaría. Nadie nuevo queda recibiendo clientes: entra apagado y dirección lo prende. */
@RestController
@RequestMapping("/api/v1/directorio/importacion")
@PreAuthorize(Api.DIRIGE)
public class Directorio {
    public record Renglon(String nombre, String accion, String motivo) { }
    public record Plan(String que, int total, Map<String, Long> cuenta, String huella, List<Renglon> filas) { }
    private final Repos.Asesores asesores; private final Repos.Guardias guardias; private final Datos d; private final ObjectMapper json; private final org.springframework.jdbc.core.JdbcTemplate jdbc; private final Prospectos21 prospectos;
    public Directorio(Repos.Asesores asesores, Repos.Guardias guardias, Datos d, ObjectMapper json, org.springframework.jdbc.core.JdbcTemplate jdbc, Prospectos21 prospectos) { this.prospectos = prospectos; this.jdbc = jdbc; this.asesores = asesores; this.guardias = guardias; this.d = d; this.json = json; }

    @Transactional(readOnly = true) @PostMapping public Plan revisar(@RequestParam MultipartFile archivo) { return plan(leer(archivo), false); }
    @Transactional @PostMapping("/aplicar") public Plan aplicar(@RequestParam MultipartFile archivo, @RequestParam String huella, @AuthenticationPrincipal Usuario u) {
        d.cerrojo(); List<Map<String, String>> fs = leer(archivo);
        if (!plan(fs, false).huella.equals(huella)) throw new IllegalStateException("El directorio cambió desde la vista previa. Revísela de nuevo.");
        Plan p = plan(fs, true); d.auditar(u, "DIRECTORIO", p.que, p.cuenta.toString()); return p;
    }

    private Plan plan(List<Map<String, String>> fs, boolean guarda) {
        if (fs.isEmpty()) throw new IllegalArgumentException("El archivo no trae personas ni guardias");
        if (Prospectos21.es(fs.getFirst())) return plan("PROSPECTOS", fs, prospectos.plan(fs, asesores.findAll().stream().filter(a -> !a.prueba).toList(), guarda));
        boolean esGuardias = fs.getFirst().containsKey("fecha") && fs.getFirst().containsKey("asesor");
        boolean esCartera = !esGuardias && fs.getFirst().containsKey("asesor") && (fs.getFirst().containsKey("teléfono") || fs.getFirst().containsKey("telefono"));
        if (!esGuardias && !esCartera && !fs.getFirst().containsKey("nombre")) throw new IllegalArgumentException("Faltan columnas. Directorio: nombre, teléfono, correo, puesto, recibe. Guardias: fecha, asesor, inicio, fin. Clientes de 21Online: teléfono, asesor.");
        List<Asesor> gente = new ArrayList<>(asesores.findAll().stream().filter(a -> !a.prueba).toList()); List<Renglon> r = new ArrayList<>(); Set<String> vistos = new HashSet<>();
        for (Map<String, String> f : fs) r.add(esGuardias ? guardia(f, gente, vistos, guarda) : esCartera ? cartera(f, gente, vistos, guarda) : persona(f, gente, vistos, guarda));
        return plan(esGuardias ? "GUARDIAS" : esCartera ? "CARTERA" : "DIRECTORIO", fs, r);
    }
    private static Plan plan(String que, List<Map<String, String>> fs, List<Renglon> r) {
        Map<String, Long> cuenta = new LinkedHashMap<>(); for (String a : List.of("NUEVA", "CAMBIA", "IGUAL", "OMITIDA", "ERROR")) cuenta.put(a, r.stream().filter(x -> x.accion.equals(a)).count());
        return new Plan(que, fs.size(), cuenta, Integer.toHexString((r.toString() + fs).hashCode()), r);
    }
    /** La misma persona se reconoce por teléfono o correo; por nombre solo si es idéntico y sus datos no se contradicen. */
    private Renglon persona(Map<String, String> f, List<Asesor> gente, Set<String> vistos, boolean guarda) {
        String nombre = v(f, "nombre"), crudo = v(f, "teléfono"), tel = crudo.isEmpty() ? null : Coordinador.telefono(crudo), correo = v(f, "correo").toLowerCase(), puesto = v(f, "puesto");
        if (nombre.isEmpty() || nombre.length() > 120) return new Renglon(nombre, "ERROR", "Sin nombre");
        if (!crudo.isEmpty() && tel == null) return new Renglon(nombre, "ERROR", "El teléfono no es válido");
        if (!vistos.add(llano(nombre)) || tel != null && !vistos.add(tel)) return new Renglon(nombre, "ERROR", "Se repite en el archivo");
        Set<Asesor> son = gente.stream().filter(a -> tel != null && tel.equals(a.telefono) || !correo.isEmpty() && correo.equalsIgnoreCase(a.correo)).collect(Collectors.toCollection(LinkedHashSet::new));
        if (son.isEmpty()) for (Asesor a : gente) if (llano(a.nombre).equals(llano(nombre))) {
            if (tel != null && a.telefono != null) return new Renglon(nombre, "ERROR", "Ya hay alguien con ese nombre y otro teléfono: revísenlo a mano");
            son.add(a);
        }
        if (son.size() > 1) return new Renglon(nombre, "ERROR", "Coincide con dos personas distintas");
        boolean recibe = v(f, "recibe").toLowerCase().matches("s[ií]|true|1|x"); String nota = !recibe ? "No recibe clientes" : tel == null ? "Sin teléfono: no le llegarían avisos" : null;
        Asesor a = son.isEmpty() ? new Asesor() : son.iterator().next(); boolean nuevo = a.id == null;
        boolean cambia = nuevo || tel != null && !tel.equals(a.telefono) || !correo.isEmpty() && !correo.equalsIgnoreCase(a.correo) || !puesto.isEmpty() && !puesto.equals(a.puesto) || recibe != a.recibe;
        if (guarda) {
            if (nuevo) { a.nombre = nombre; a.estado = "APAGADO"; }
            if (tel != null) a.telefono = tel; if (!correo.isEmpty()) a.correo = correo; if (!puesto.isEmpty()) a.puesto = puesto; a.recibe = recibe; a.leidoEn = d.reloj.ahora(); asesores.saveAndFlush(a);
        }
        return new Renglon(nombre, nuevo ? "NUEVA" : cambia ? "CAMBIA" : "IGUAL", nuevo ? (nota == null ? "" : nota + ". ") + "Entra apagado" : nota);
    }
    /** Quién atiende a cada cliente en 21Online. Solo se guarda el teléfono y su asesor: no crea clientes ni manda nada. */
    private Renglon cartera(Map<String, String> f, List<Asesor> gente, Set<String> vistos, boolean guarda) {
        String tel = Coordinador.telefono(v(f, "teléfono")), nombre = v(f, "asesor"), que = (tel == null ? "Sin teléfono válido" : "…" + tel.substring(tel.length() - 4)) + " · " + nombre;
        if (nombre.isEmpty()) return new Renglon(que, "OMITIDA", "Sin asesor en 21Online");
        if (tel == null) return new Renglon(que, "ERROR", "El teléfono no es válido");
        List<Asesor> son = gente.stream().filter(a -> llano(a.nombre).equals(llano(nombre))).toList();
        if (son.size() != 1) return new Renglon(que, "ERROR", son.isEmpty() ? "Ese asesor no está dado de alta" : "Hay dos personas con ese nombre");
        if (!vistos.add(tel)) return new Renglon(que, "ERROR", "Ese teléfono se repite en el archivo");
        Long antes = d.cartera(tel).orElse(null), id = son.getFirst().id;
        if (guarda && !id.equals(antes)) jdbc.update("insert into cartera values (?, ?, ?) on conflict (telefono) do update set asesor_id = excluded.asesor_id, leido_en = excluded.leido_en", tel, id, java.sql.Timestamp.from(d.reloj.ahora()));
        return new Renglon(que, antes == null ? "NUEVA" : antes.equals(id) ? "IGUAL" : "CAMBIA", son.getFirst().recibe ? null : "Ese asesor no recibe clientes: lo asigna la oficina");
    }
    private Renglon guardia(Map<String, String> f, List<Asesor> gente, Set<String> vistos, boolean guarda) {
        String nombre = v(f, "asesor"), dia = v(f, "fecha"), que = dia + " · " + nombre; String[] dma = dia.split("/"); LocalDate fecha; LocalTime ini, fin;
        try { fecha = dia.matches("\\d{5}(\\.0)?") ? LocalDate.of(1899, 12, 30).plusDays((long) Double.parseDouble(dia)) : dma.length == 3 ? LocalDate.of(Integer.parseInt(dma[2]), Integer.parseInt(dma[1]), Integer.parseInt(dma[0])) : LocalDate.parse(dia); ini = hora(v(f, "inicio"), LocalTime.of(9, 0)); fin = hora(v(f, "fin"), LocalTime.of(17, 45)); }
        catch (RuntimeException e) { return new Renglon(que, "ERROR", "Fecha u hora no válida (use 2026-12-31 y 09:00)"); }
        que = fecha + " · " + nombre;                            // como se entendió, no como venía escrita
        if (fecha.isBefore(d.reloj.mx().toLocalDate())) return new Renglon(que, "OMITIDA", "Ya pasó");
        if (Horario.cerrado(fecha)) return new Renglon(que, "OMITIDA", "La oficina está cerrada");
        if (!v(f, "estado").isEmpty() && !v(f, "estado").equalsIgnoreCase("activo")) return new Renglon(que, "OMITIDA", "No está activa");
        List<Asesor> son = gente.stream().filter(a -> llano(a.nombre).equals(llano(nombre))).toList();
        if (son.size() != 1) return new Renglon(que, "ERROR", son.isEmpty() ? "Esa persona no está dada de alta" : "Hay dos personas con ese nombre");
        if (!son.getFirst().haceGuardia) return new Renglon(que, "OMITIDA", "No hace guardias");
        if (!fin.isAfter(ini)) return new Renglon(que, "ERROR", "Termina antes de empezar"); String suyo = son.getFirst().id + "|" + fecha + "|";       // dos turnos el mismo día sí, encimados no
        if (vistos.stream().filter(v -> v.startsWith(suyo)).map(v -> v.substring(suyo.length()).split("\\|")).anyMatch(v -> ini.isBefore(LocalTime.parse(v[1])) && LocalTime.parse(v[0]).isBefore(fin))) return new Renglon(que, "ERROR", "Se repite en el archivo"); vistos.add(suyo + ini + "|" + fin); if (!Horario.cuenta(fecha, ini, fin)) return new Renglon(que, "ERROR", "Queda fuera del horario de guardia, 9:00 a " + Horario.finGuardia(fecha));
        String nota = ini.isBefore(Horario.ABRE) || fin.isAfter(Horario.finGuardia(fecha)) ? "Solo cuenta de 9:00 a " + Horario.finGuardia(fecha) : null;
        Guardia g = guardias.findByFechaOrderByInicioAscIdAsc(fecha).stream().filter(x -> x.asesorId.equals(son.getFirst().id) && x.inicio.isBefore(fin) && ini.isBefore(x.fin)).findFirst().orElseGet(Guardia::new);
        String accion = g.id == null ? "NUEVA" : g.inicio.equals(ini) && g.fin.equals(fin) ? "IGUAL" : "CAMBIA";
        if (guarda && !accion.equals("IGUAL")) { g.asesorId = son.getFirst().id; g.fecha = fecha; g.inicio = ini; g.fin = fin; guardias.saveAndFlush(g); }
        return new Renglon(que, accion, son.getFirst().recibe ? nota : nota == null ? "No recibe clientes" : nota + ". No recibe clientes");
    }

    private List<Map<String, String>> leer(MultipartFile archivo) {
        byte[] b; try { b = archivo.getBytes(); } catch (IOException e) { throw new IllegalArgumentException("No se pudo leer el archivo"); }
        if (b.length < 2 || b[0] == 'P') return Excel.leer(b);
        String t = texto(b).replaceFirst("^\uFEFF", ""); if (t.regionMatches(true, 0, "id,", 0, 3) || t.regionMatches(true, 0, "\"id\",", 0, 5)) return Prospectos21.csv(t);
        if (!t.strip().matches("(?s)[{\\[].*")) { String k = t.lines().findFirst().orElse(""); return Prospectos21.csv(t, k.indexOf(';') >= 0 && k.indexOf(',') < 0 ? ';' : ','); }
        JsonNode j; try { j = json.readTree(b); } catch (RuntimeException e) { throw new IllegalArgumentException("El archivo no es un Excel ni un .json válido"); }
        List<Map<String, String>> r = new ArrayList<>();
        if (j.has("personas")) j.path("personas").properties().forEach(p -> { JsonNode x = p.getValue(); r.add(Map.of("nombre", p.getKey(), "teléfono", x.path("telefono_21online").asString(""), "correo", x.path("correo").asString(""), "puesto", x.path("puesto").asString(""),
                "recibe", x.path("recibe_por_guardia_o_menos_leads").asBoolean(false) && !x.path("marketing").asBoolean(false) && !x.path("baja_21online").asBoolean(false) ? "sí" : "no")); });
        else j.properties().forEach(p -> { if (p.getKey().matches("\\d{4}-\\d{2}-\\d{2}")) p.getValue().forEach(x -> r.add(Map.of("fecha", p.getKey(), "asesor", x.path("asesor").asString(""), "inicio", x.path("inicio").asString(""), "fin", madrugada(x.path("inicio").asString(""), x.path("fin").asString("")), "estado", x.path("estado").asString("")))); });
        return r;
    }
    /** Excel en español guarda los CSV en Windows-1252. */
    private static String texto(byte[] b) { try { return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString(); } catch (java.nio.charset.CharacterCodingException e) { return new String(b, java.nio.charset.Charset.forName("windows-1252")); } }
    /** El sistema anterior anotaba «9:00 a 01:00» cuando la guardia terminaba de madrugada. */
    private static String madrugada(String ini, String fin) { try { return ini.isEmpty() || fin.isEmpty() || hora(fin, null).isAfter(hora(ini, null)) ? fin : "23:59"; } catch (RuntimeException e) { return fin; } }
    private static String v(Map<String, String> f, String k) { return f.getOrDefault(k, f.getOrDefault(k.replace("é", "e"), "")).strip(); }
    private static LocalTime hora(String t, LocalTime si) { return t.isEmpty() ? si : t.matches("0?\\.\\d+") ? LocalTime.ofSecondOfDay(Math.round(Double.parseDouble(t) * 1440) * 60) : LocalTime.parse(t.length() == 4 ? "0" + t : t.substring(0, 5)); }
    static String llano(String t) { return Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase().replaceAll("\\s+", " ").strip(); }
}
