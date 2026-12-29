package com.jlprime.api.web;

import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** El «Exportar CSV» del Pipeline de 21Online. Un cliente por teléfono o correo, su etapa y su asesor. No reparte, no avisa y no escribe a nadie. */
@Component
public class Prospectos21 {
    private static final Map<String, String> ETAPAS = Map.of("nuevo", "NUEVO", "contactado", "CONTACTADO", "calificado", "CALIFICADO", "visita", "VISITA", "propuesta", "PROPUESTA", "negociacion", "NEGOCIACION", "cerrado ganado", "GANADO", "cerrado perdido", "PERDIDO", "otro", "OTRO", "unassigned", "NUEVO");
    private static final Set<String> TIPOS = Set.of("COMPRADOR", "VENDEDOR", "ARRENDATARIO", "ARRENDADOR", "INVERSIONISTA");
    private final Repos.Clientes clientes; private final Repos.Leads leads; private final Repos.Eventos eventos; private final Datos d; private final JdbcTemplate jdbc;
    public Prospectos21(Repos.Clientes clientes, Repos.Leads leads, Repos.Eventos eventos, Datos d, JdbcTemplate jdbc) { this.clientes = clientes; this.leads = leads; this.eventos = eventos; this.d = d; this.jdbc = jdbc; }

    static boolean es(Map<String, String> f) { return f.keySet().containsAll(List.of("id", "name", "phone", "stage", "assigned user", "created at")); }

    private static final class Fila {
        Map<String, String> f; String id, nombre, tel, correo, etapa, llave, que; Asesor asesor; Instant creado, seguido; String error;
        String v(String k) { return f.getOrDefault(k, "").strip(); }
        boolean abierta() { return !etapa.equals("GANADO") && !etapa.equals("PERDIDO"); }
        Instant ultimo() { return seguido == null ? creado : seguido; }
    }

    public List<Directorio.Renglon> plan(List<Map<String, String>> fs, List<Asesor> gente, boolean guarda) {
        Map<String, List<Asesor>> nombres = gente.stream().collect(Collectors.groupingBy(a -> Directorio.llano(a.nombre)));
        List<Fila> xs = fs.stream().map(f -> leer(f, nombres)).toList();
        Map<String, String> telDe = new HashMap<>();                                 // el mismo correo con y sin teléfono es la misma persona
        for (Fila x : xs) if (x.tel != null && x.correo != null) telDe.putIfAbsent(x.correo, x.tel);
        for (Fila x : xs) x.llave = x.tel != null ? x.tel : x.correo != null ? telDe.getOrDefault(x.correo, x.correo) : x.id;
        Map<String, Fila> manda = new HashMap<>(), dueno = new HashMap<>();          // de cada cliente, el caso abierto con movimiento más reciente
        for (Fila x : xs) if (x.error == null) {
            if (x.abierta()) manda.merge(x.llave, x, (a, b) -> b.ultimo().isAfter(a.ultimo()) ? b : a);
            if (x.asesor != null) dueno.merge(x.llave, x, (a, b) -> a.abierta() != b.abierta() ? a.abierta() ? a : b : b.ultimo().isAfter(a.ultimo()) ? b : a);
        }
        manda.forEach((k, x) -> { if (x.asesor != null) dueno.put(k, x); });

        Map<String, Cliente> porTel = new HashMap<>(), porCorreo = new HashMap<>();
        for (Cliente c : clientes.findAll()) { if (c.telefono != null) porTel.put(c.telefono, c); if (c.correo != null) porCorreo.put(c.correo.toLowerCase(), c); }
        Map<String, Lead> ya = new HashMap<>(); Map<Long, Lead> abierto = new HashMap<>(); Map<String, Lead> nuevos = new HashMap<>();
        for (Lead l : leads.findAll()) { if (l.externoId != null) ya.put(l.externoId, l); if (!l.cerrado()) abierto.put(l.clienteId, l); }
        Set<Long> tocados = new HashSet<>(jdbc.queryForList("select lead_id from lead_evento where tipo <> 'IMPORTADO' union select lead_id from mensaje where lead_id is not null", Long.class));
        Instant ahora = d.reloj.ahora(); Set<String> vistos = new HashSet<>(); List<Directorio.Renglon> r = new ArrayList<>(); List<Fila> otros = new ArrayList<>();

        for (Fila x : xs.stream().sorted(Comparator.comparing((Fila x) -> x.creado, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(x -> x.id)).toList()) {
            if (x.error != null) { r.add(new Directorio.Renglon(x.que, "ERROR", x.error)); continue; }
            if (!vistos.add(x.id)) { r.add(new Directorio.Renglon(x.que, "OMITIDA", "Viene dos veces en el archivo")); continue; }
            String nota = x.asesor == null ? x.v("assigned user").isEmpty() ? "Sin asesor en 21Online" : x.v("assigned user") + " no está en el directorio" : null;
            Lead l = ya.get(x.id);
            if (l != null) {
                Long suyo = x.asesor == null ? null : x.asesor.id;
                if (l.etapa.equals(x.etapa) && Objects.equals(l.asesorId, suyo) && Objects.equals(l.seguimientoEn, x.seguido)) { r.add(new Directorio.Renglon(x.que, "IGUAL", null)); continue; }
                Lead otro = abierto.get(l.clienteId);
                if (tocados.contains(l.id) || x.abierta() && otro != null && otro != l) { r.add(new Directorio.Renglon(x.que, "IGUAL", "Ya se trabaja aquí: se respeta lo que hay")); continue; }
                if (guarda) { poner(l, x); evento(l, x, ahora); }
                if (x.abierta()) abierto.put(l.clienteId, l); else abierto.remove(l.clienteId, l);
                r.add(new Directorio.Renglon(x.que, "CAMBIA", nota)); continue;
            }
            Cliente c = x.tel != null ? porTel.get(x.tel) : null;
            if (c == null && x.correo != null) { Cliente z = porCorreo.get(x.correo); if (z != null && (x.tel == null || z.telefono == null)) c = z; }
            if (c != null && c.prueba) { r.add(new Directorio.Renglon(x.que, "OMITIDA", "Es un contacto de prueba")); continue; }
            if (x.abierta() && manda.get(x.llave) != x) { otros.add(x); r.add(new Directorio.Renglon(x.que, "OMITIDA", "Mismo cliente que otro caso abierto: queda en su historial")); continue; }
            if (x.abierta() && c != null && c.id != null && abierto.containsKey(c.id)) { r.add(new Directorio.Renglon(x.que, "OMITIDA", "Ya tiene un caso abierto aquí")); continue; }
            if (guarda) {
                if (c == null) { c = new Cliente(); c.nombre = x.nombre; c.creadoEn = x.creado; }
                if (c.telefono == null) c.telefono = x.tel;
                if (c.correo == null && x.correo != null && !porCorreo.containsKey(x.correo)) c.correo = x.correo;
                if (c.id == null) c = clientes.save(c);
                if (c.telefono != null) porTel.put(c.telefono, c); if (c.correo != null) porCorreo.put(c.correo.toLowerCase(), c);
                l = new Lead(); l.clienteId = c.id; l.externoId = x.id; l.importadoEn = ahora; l.llegoEn = x.creado; l.reparto = "ATENDIDO"; poner(l, x);
                l = leads.save(l); evento(l, x, ahora); if (x.abierta()) { abierto.put(c.id, l); nuevos.put(x.llave, l); }
            }
            r.add(new Directorio.Renglon(x.que, "NUEVA", nota));
        }
        if (guarda) {
            for (Fila x : otros) { Lead l = nuevos.get(x.llave); if (l != null) evento(l, x, ahora); }
            jdbc.batchUpdate("insert into cartera values (?, ?, ?) on conflict (telefono) do update set asesor_id = excluded.asesor_id, leido_en = excluded.leido_en",
                    dueno.values().stream().filter(x -> x.llave.equals(x.tel)).map(x -> new Object[]{x.tel, x.asesor.id, java.sql.Timestamp.from(ahora)}).toList());
        }
        return r;
    }

    public static String etapa(String de21) { return ETAPAS.get(Directorio.llano(de21)); }
    private Fila leer(Map<String, String> f, Map<String, List<Asesor>> nombres) {
        Fila x = new Fila(); x.f = f; x.id = x.v("id"); String n = x.v("name").replaceAll("\\s+", " "); x.nombre = n.isEmpty() ? "Sin nombre" : n.substring(0, Math.min(120, n.length()));
        String t = x.v("phone").replaceAll("\\D", ""); if (t.matches("520\\d{11}")) t = t.substring(4);       // 52 01 y los diez dígitos
        x.tel = t.length() > 13 ? null : Coordinador.telefono(t);                                              // más largo es un ID de Instagram o Messenger
        String c = x.v("email").toLowerCase(); x.correo = c.matches("\\S+@\\S+\\.\\S+") ? c : null;
        x.etapa = etapa(x.v("stage")); List<Asesor> son = nombres.getOrDefault(Directorio.llano(x.v("assigned user")), List.of()); x.asesor = son.size() == 1 ? son.getFirst() : null;
        x.que = x.nombre + (x.tel == null ? "" : " · …" + x.tel.substring(x.tel.length() - 4));
        try { x.creado = OffsetDateTime.parse(x.v("created at")).toInstant(); x.seguido = x.v("last follow-up").isEmpty() ? null : OffsetDateTime.parse(x.v("last follow-up")).toInstant(); } catch (RuntimeException e) { x.error = "Fecha no válida"; }
        if (x.id.isEmpty()) x.error = "Sin identificador"; else if (x.etapa == null) x.error = "Etapa desconocida: " + x.v("stage");
        return x;
    }
    private void poner(Lead l, Fila x) {
        l.etapa = x.etapa; l.asesorId = x.asesor == null ? null : x.asesor.id; l.asesorExterno = x.asesor != null || x.v("assigned user").isEmpty() ? null : x.v("assigned user"); l.seguimientoEn = x.seguido;
        l.atendidoEn = l.asesorId == null ? null : x.seguido; l.motivoCierre = x.etapa.equals("PERDIDO") ? "Cerrado en 21Online" : null;
        try { l.etapaEn = OffsetDateTime.parse(x.v("last stage moved")).toInstant(); } catch (RuntimeException e) { l.etapaEn = x.creado; }
        String tipo = x.v("lead type").toUpperCase(), temp = x.v("temperature").toLowerCase(), de = x.v("source"), s = de.toLowerCase();
        if (TIPOS.contains(tipo)) l.tipo = tipo;
        if (!temp.isEmpty()) l.temperatura = temp.matches("warm|tibio") ? "TIBIO" : temp.matches("hot|vip|caliente") ? "CALIENTE" : temp.matches("cold|fr[ií]o") ? "FRIO" : null;
        try { BigDecimal v = new BigDecimal(x.v("estimated value")); if (v.signum() > 0 && v.precision() - v.scale() <= 12) l.presupuesto = v; } catch (NumberFormatException e) { /* sin valor */ }
        l.canal = s.contains("whatsapp") ? "WHATSAPP" : s.contains("formulario") || s.contains("lead ads") ? "FORMULARIO" : s.contains("facebook") ? "FACEBOOK" : s.contains("instagram") ? "INSTAGRAM"
                : s.equals("manual") ? "MANUAL" : s.isEmpty() ? "OTRO" : "PORTAL";
        if (s.matches("mercado ?libre.*|inmuebles24|century 21|página web")) l.origen = s.startsWith("mercado") ? "Mercado Libre" : s.equals("inmuebles24") ? "Inmuebles24" : de;
    }
    private void evento(Lead l, Fila x, Instant ahora) {
        LeadEvento e = new LeadEvento(); e.leadId = l.id; e.asesorId = l.asesorId; e.tipo = "IMPORTADO"; e.autor = "21Online"; e.en = ahora;
        e.detalle = Stream.of(new String[]{"Etapa", x.v("stage")}, new String[]{"Asesor", x.v("assigned user")}, new String[]{"Origen", x.v("source")}, new String[]{"Etiquetas", x.v("client tags")}, new String[]{"Creado", dia(x.v("created at"))},
                new String[]{"Último seguimiento", dia(x.v("last follow-up"))}, new String[]{"Próximo seguimiento", dia(x.v("next follow-up"))}).filter(p -> !p[1].isEmpty()).map(p -> p[0] + ": " + p[1]).collect(Collectors.joining(" · "));
        eventos.save(e);
    }
    private static String dia(String t) { return t.length() < 10 ? "" : t.substring(0, 10); }

    /** CSV con comillas: una celda puede traer comas y saltos de línea. */
    static List<Map<String, String>> csv(String t) { return csv(t, ','); }
    static List<Map<String, String>> csv(String t, char separa) {
        List<List<String>> fs = new ArrayList<>(); List<String> f = new ArrayList<>(); StringBuilder c = new StringBuilder(); boolean entre = false;
        for (int i = 0; i < t.length(); i++) {
            char x = t.charAt(i);
            if (entre) { if (x != '"') c.append(x); else if (i + 1 < t.length() && t.charAt(i + 1) == '"') { c.append('"'); i++; } else entre = false; }
            else if (x == '"') entre = true;
            else if (x == separa) { f.add(c.toString()); c.setLength(0); }
            else if (x == '\n') { f.add(c.toString()); c.setLength(0); fs.add(f); f = new ArrayList<>(); }
            else if (x != '\r') c.append(x);
        }
        if (!c.isEmpty() || !f.isEmpty()) { f.add(c.toString()); fs.add(f); }
        if (fs.size() > 20_001) throw new IllegalArgumentException("El archivo trae más de 20,000 renglones");
        List<Map<String, String>> r = new ArrayList<>(); if (fs.isEmpty()) return r; List<String> k = fs.getFirst().stream().map(s -> s.strip().toLowerCase()).toList();
        for (List<String> v : fs.subList(1, fs.size())) if (v.size() > 1) { Map<String, String> m = new LinkedHashMap<>(); for (int i = 0; i < Math.min(k.size(), v.size()); i++) m.put(k.get(i), v.get(i)); r.add(m); }
        return r;
    }
}
