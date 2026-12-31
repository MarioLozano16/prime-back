package com.jlprime.api.piloto;

import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/**
 * Lo que la API oficial de 21Online no permite, por su página y con el permiso escrito: el navegador vive en otro servicio (carpeta robot/) y aquí solo se le pide.
 * Lo que la API sí da se sigue leyendo por la API. En la página las personas se reconocen por su nombre: uno repetido o desconocido no vale.
 */
@Component
public class Robot21 implements Destino21 {
    static final String APAGADO = "Falta encender el servicio del robot"; private static final Duration ESTADO = Duration.ofSeconds(20), LECTURA = Duration.ofSeconds(45), ESPERA = Duration.ofSeconds(300);
    private record Guardado(JsonNode r, Instant hasta) { }
    private final Enlace21 enlace; private final JdbcTemplate jdbc; private final Lat21 lat; private final Repos.Asesores asesores; private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Guardado> leido = new ConcurrentHashMap<>(); private volatile JsonNode estado; private volatile String falta = APAGADO; private volatile Instant hasta = Instant.EPOCH;
    public Robot21(Enlace21 enlace, JdbcTemplate jdbc, Lat21 lat, Repos.Asesores asesores) { this.enlace = enlace; this.jdbc = jdbc; this.lat = lat; this.asesores = asesores; }

    // ---- El servicio
    @Override public String falta() {
        if (!enlace.configurado()) return APAGADO; if (Instant.now().isBefore(hasta)) return falta;
        synchronized (this) {
            if (Instant.now().isBefore(hasta)) return falta;
            try { estado = manda("/estado", null, Duration.ofSeconds(8)); falta = estado.path("falta").asString(null); } catch (Error e) { estado = null; falta = e.getMessage(); } hasta = Instant.now().plus(ESTADO); return falta;
        }
    }
    @SuppressWarnings("unchecked") @Override public Map<String, Object> estado() { String f = falta(); var m = new LinkedHashMap<String, Object>(); m.put("falta", f); m.put("configurado", enlace.configurado()); m.put("conectado", enlace.conectado()); m.put("ultimaConexion", enlace.visto()); if (estado != null) m.putAll(json.convertValue(estado, Map.class)); return m; }
    @Override public void sesion(String archivo, String clave) { if (!enlace.configurado()) throw new Error(APAGADO, false, true); try { manda("/sesion", Map.of("archivo", archivo, "clave", clave), ESPERA); } finally { hasta = Instant.EPOCH; leido.clear(); } }
    private JsonNode manda(String ruta, Object cuerpo, Duration plazo) {
        var r = enlace.manda(ruta, cuerpo == null ? null : json.writeValueAsString(cuerpo), plazo); JsonNode x; try { x = json.readTree(r.cuerpo() == null ? "" : r.cuerpo()); } catch (tools.jackson.core.JacksonException e) { x = json.createObjectNode(); } int c = r.codigo(); if (c == 200) return x;
        if (c != 409) throw new Error("El servicio del robot respondió " + c, true); if (x.path("tipo").asString("").equals("SESION")) hasta = Instant.EPOCH;
        boolean otraVez = x.path("reintentar").asBoolean(false) || List.of("SESION", "PARO", "LIMITE").contains(x.path("tipo").asString("")); throw new Error(x.path("error").asString("El robot no pudo"), otraVez, !x.path("pedido").asBoolean(true));
    }
    private JsonNode haz(String tipo, Object... kv) {
        if (falta() != null) throw new Error(falta, true, true); var m = new LinkedHashMap<String, Object>(); m.put("tipo", tipo); m.put("vence", Instant.now().plus(ESPERA).minusSeconds(20).toEpochMilli()); for (int i = 0; i < kv.length; i += 2) if (kv[i + 1] != null) m.put((String) kv[i], kv[i + 1]); return manda("/op", m, ESPERA);
    }
    /** Mirar antes y después de cada orden no debe abrir la misma página tres veces. Cualquier cambio borra lo leído. */
    private JsonNode lee(String tipo, Object... kv) {
        String k = tipo + Arrays.toString(kv); Instant ya = Instant.now(); leido.values().removeIf(g -> !g.hasta.isAfter(ya)); Guardado g = leido.get(k); if (g != null) return g.r; JsonNode r = haz(tipo, kv); leido.put(k, new Guardado(r, Instant.now().plus(LECTURA))); return r;
    }
    private void escribe(String tipo, Object... kv) { try { haz(tipo, kv); } finally { leido.clear(); } }

    // ---- Nombres y llaves
    private static String norma(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase().replaceAll("\\s+", " ").strip(); }
    private static final String MIEMBROS = "select llave, datos->>'MemberFullName' from espejo21 where tipo = 'Member' and retirado_en is null and datos->>'MemberFullName' is not null";
    private String nombre(String llave) { return jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ? and retirado_en is null", String.class, llave).stream().filter(Objects::nonNull).findFirst().orElseThrow(() -> new Error("Ese asesor ya no está en 21Online", false, true)); }
    private Map<String, String> llaves() { var m = new HashMap<String, String>(); jdbc.query(MIEMBROS, r -> { m.merge(norma(r.getString(2)), r.getString(1), (a, b) -> ""); }); return m; }
    /** Alguien que no se reconoce no es «nadie»: se devuelve marcado para que se respete. */
    private static String llave(Map<String, String> ks, String nombre) { if (nombre == null || nombre.isBlank()) return null; String k = ks.get(norma(nombre)); return k == null || k.isEmpty() ? "?" + nombre : k; }

    // ---- Asesor del prospecto y su conversación
    /** Por la API oficial. Uno que ya salió de «Nuevo» ya lo trabaja alguien. */
    @Override public List<Expediente> buscar(String telefono) {
        String diez = telefono == null ? "" : telefono.substring(Math.max(0, telefono.length() - 10)); if (!diez.matches("\\d{10}")) throw new Error("Ese prospecto no tiene teléfono", false, true); JsonNode r; try { r = lat.leer(Lat21.RAIZ + "Lead?phone=" + diez + "&top=25"); } catch (Cliente21.Error e) { throw new Error(e.getMessage(), true, true); }
        var gente = asesores.findAll().stream().filter(a -> !a.prueba && a.externoId != null).toList(); var xs = new ArrayList<Expediente>();
        for (JsonNode x : r.path("value")) {
            boolean suyo = false; for (JsonNode p : x.path("Phones")) { String n = p.path("number").asString("").replaceAll("\\D", ""); suyo |= n.length() >= 10 && n.length() <= 13 && n.endsWith(diez); } String id = x.path("LeadKey").asString(""), quien = x.path("AssignedMemberKey").asString(""), etapa = x.path("Stage").asString(""); if (!suyo || id.isEmpty() || etapa.startsWith("Cerrado")) continue;
            Asesor a = gente.stream().filter(y -> quien.equals(y.externoId)).findFirst().orElse(null); xs.add(new Expediente(id, "52" + diez, a == null ? null : a.id, a != null ? a.nombre : quien.isEmpty() ? null : "otra persona", !etapa.isEmpty() && !etapa.matches("(?i)nuevo|unassigned"), List.of()));
        } return xs;
    }
    @Override public String responsable(String prospecto) { return llave(llaves(), lee("RESPONSABLE", "lead", prospecto).path("responsable").asString(null)); }
    /** Si en la página ya lo tiene alguien más que «de», el robot no toca nada. */
    @Override public void reasignar(String prospecto, String de, String a) { escribe("ASIGNAR", "lead", prospecto, "de", de == null ? "" : de.startsWith("?") ? de.substring(1) : nombre(de), "a", nombre(a)); }
    @Override public void asignar(String expediente, Asesor asesor) { if (asesor.externoId == null) throw new Error(asesor.nombre + " no tiene cuenta en 21Online", false, true); reasignar(expediente, responsable(expediente), asesor.externoId); }
    @Override public String conversacion(String prospecto) { return llave(llaves(), lee("CONVERSACION", "lead", prospecto).path("atiende").asString(null)); }
    @Override public void transferir(String prospecto, String miembro) { String de = conversacion(prospecto); escribe("TRANSFERIR", "lead", prospecto, "de", de == null ? null : de.startsWith("?") ? de.substring(1) : nombre(de), "a", nombre(miembro)); }
    @Override public void anotar(String expediente, String nota) { try { lat.nota(expediente, nota); } catch (Cliente21.Error e) { throw new Error(e.getMessage(), false); } }
    @Override public void recordar(String expediente, Asesor asesor, String texto) { throw new Error("21Online no tiene recordatorios para el asesor: salen por el número interno", false, true); }
    @Override public Aviso aviso(String expediente, Asesor asesor) { return Aviso.SIN_DATO; }

    // ---- Guardias y citas
    @Override public List<Turno> turnos(LocalDate desde, LocalDate hasta) { var ks = llaves(); var xs = new ArrayList<Turno>(); for (JsonNode t : lee("TURNOS", "desde", desde.toString(), "hasta", hasta.toString()).path("turnos")) xs.add(new Turno(llave(ks, t.path("nombre").asString("")), LocalDate.parse(t.path("fecha").asString("")), LocalTime.parse(t.path("inicio").asString("")), LocalTime.parse(t.path("fin").asString("")), t.path("activo").asBoolean(false))); return xs; }
    @Override public void turno(Turno t) { escribe("TURNO", "nombre", nombre(t.miembro()), "fecha", t.fecha().toString(), "inicio", t.inicio().toString(), "fin", t.fin().toString()); }
    @Override public Map<String, List<CitaAlla>> agenda(LocalDate dia) {
        var ks = llaves(); var m = new LinkedHashMap<String, List<CitaAlla>>();
        for (JsonNode a : lee("AGENDA", "fecha", dia.toString()).path("asesores")) { String k = llave(ks, a.path("nombre").asString("")); if (k == null) continue; var xs = new ArrayList<CitaAlla>(); for (JsonNode c : a.path("citas")) { String p = prospecto(c.path("titulo").asString("")); Instant i = hora(dia, c.path("inicio").asString("")), f = hora(dia, c.path("fin").asString("")); xs.add(new CitaAlla(p == null ? "ajena|" + i : p + "|" + dia, k, p, i, f.isAfter(i) ? f : i.plusSeconds(1800), false)); } m.put(k, xs); } return m;
    }
    @Override public List<CitaAlla> citas(String miembro, LocalDate dia) { var xs = agenda(dia).get(miembro); if (xs == null) throw new Error("Ese asesor no aparece en la agenda de 21Online", false, true); return xs; }
    /** El título lleva el final de la llave del prospecto: es lo único que dice de quién es la cita. */
    private String prospecto(String titulo) { var m = java.util.regex.Pattern.compile("SALVIA ([\\w-]{12})").matcher(titulo); return !m.find() ? null : jdbc.queryForList("select llave from espejo21 where tipo = 'Lead' and right(llave, 12) = ? limit 1", String.class, m.group(1)).stream().findFirst().orElse(null); }
    private static Instant hora(LocalDate d, String h) { return d.atTime(LocalTime.parse(h)).atZone(Horario.ZONA).toInstant(); }
    @Override public void agendar(CitaAlla c) {
        var a = c.inicio().atZone(Horario.ZONA); var b = c.fin().atZone(Horario.ZONA); String lead = c.id() == null ? c.prospecto() : c.id().split("\\|")[0]; if (c.id() != null && !c.id().endsWith("|" + a.toLocalDate())) throw new Error("El robot todavía no pasa una cita a otro día: cancélenla y creen otra", false, true);
        escribe(c.id() == null ? "CITA_CREAR" : "CITA_MOVER", "nombre", nombre(c.miembro()), "lead", lead, "fecha", a.toLocalDate().toString(), "inicio", a.toLocalTime().toString(), "fin", b.toLocalTime().toString());
    }
    @Override public void cancelar(String cita, String miembro) { String[] x = cita.split("\\|"); if (x.length != 2 || x[0].equals("ajena")) throw new Error("Esa cita no la creó Salvia: no se toca", false, true); escribe("CITA_CANCELAR", "nombre", nombre(miembro), "lead", x[0], "fecha", x[1]); }
}
