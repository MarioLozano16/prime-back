package com.jlprime.api.tv;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import com.jlprime.api.seguridad.Acceso;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Las televisiones vinculadas. Una televisión no es un usuario: su llave solo la entiende PantallaApi y nunca entra a la seguridad del CRM.
 * Se vincula como en RFC 8628: el código que se ve sirve para autorizar, pero la llave solo se entrega al navegador que guarda el secreto de esa solicitud.
 * La llave se comprueba aquí en cada consulta: desvincular o suspender vale desde la siguiente.
 */
@Component
public class Televisores {
    static final Duration SOLICITUD = Duration.ofMinutes(5), INACTIVA = Duration.ofDays(90), ROTA = Duration.ofDays(1), LATIDO = Duration.ofSeconds(55), CONECTADA = Duration.ofSeconds(150), ORDEN = Duration.ofMinutes(10);
    private static final Duration A_LA_VEZ = Duration.ofMinutes(1), SE_PERDIO = Duration.ofMinutes(2), CASTIGO = Duration.ofMinutes(10);
    private static final int SOLICITUDES = 40, INTENTOS = 10; private static final String LETRAS = "BCDFGHJKLMNPQRSTVWXZ23456789"; private static final SecureRandom AZAR = new SecureRandom();

    public record Nueva(String codigo, String secreto, long segundos) { }
    /** llave: solo cuando estado es LISTA. */
    public record Avance(String estado, long segundos, String llave) { }
    public record Latido(String pantalla, Boolean sonido, Boolean completa, String version, String recibida) { }
    public record Orden(UUID id, String que) { }
    /** llave nueva: hay que guardarla en el navegador. */
    public record Ingreso(UUID id, boolean suspendida, Orden orden, String llave) { }

    private final JdbcTemplate jdbc; private final Datos d;
    // shortcut: se cuenta en memoria, por copia del servidor; pasarlo a la base si algún día hay varias.
    private final Map<Long, List<Instant>> fallidos = new ConcurrentHashMap<>();
    public Televisores(JdbcTemplate jdbc, Datos d) { this.jdbc = jdbc; this.d = d; }

    // ---- Lo que hace la televisión

    /** Pide un código. El anterior de ese mismo navegador deja de servir. */
    @Transactional public Nueva solicitar(String secretoAnterior, String agente) {
        Instant ya = d.reloj.ahora(); limpiar(ya); if (secretoAnterior != null) jdbc.update("update televisor_solicitud set estado = 'CANCELADA' where secreto = ? and estado = 'PENDIENTE'", Acceso.huella(secretoAnterior));
        if (jdbc.queryForObject("select count(*) from televisor_solicitud where creada_en > ?", Long.class, ts(ya.minus(SOLICITUD))) >= SOLICITUDES) throw new IllegalStateException("Hay demasiadas solicitudes. Esperen unos minutos.");
        StringBuilder c = new StringBuilder(); for (int i = 0; i < 8; i++) c.append(LETRAS.charAt(AZAR.nextInt(LETRAS.length()))); String secreto = azar();
        jdbc.update("insert into televisor_solicitud(id, codigo, secreto, navegador, creada_en, vence_en) values (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), Acceso.huella(c.toString()), Acceso.huella(secreto), navegador(agente), ts(ya), ts(ya.plus(SOLICITUD)));
        return new Nueva(c.insert(4, '-').toString(), secreto, SOLICITUD.toSeconds());
    }
    /** Cómo va su solicitud. Si la respuesta con la llave se perdió en el camino, se le da otra mientras no la haya usado. */
    @Transactional public Avance avance(String secreto) {
        Instant ya = d.reloj.ahora(); var s = secreto == null ? null : uno("select * from televisor_solicitud where secreto = ? for update", Acceso.huella(secreto));
        if (s == null || !i(s, "vence_en").isAfter(ya)) return new Avance("VENCIDA", 0, null);
        if (s.get("estado").equals("PENDIENTE")) return new Avance("PENDIENTE", Duration.between(ya, i(s, "vence_en")).toSeconds(), null);
        if (!s.get("estado").equals("APROBADA")) return new Avance(s.get("estado").equals("RECHAZADA") ? "RECHAZADA" : "VENCIDA", 0, null);
        UUID id = (UUID) s.get("televisor_id"); String nueva = azar();
        if (jdbc.update("update televisor set huella = ?, rotada_en = ? where id = ? and estado = 'ACTIVA' and vista_en is null", Acceso.huella(nueva), ts(ya), id) == 0) return new Avance("VENCIDA", 0, null);
        return new Avance("LISTA", 0, id + "." + nueva);
    }
    /**
     * Reconoce a la televisión y anota su latido. Vacío: no está vinculada.
     * La llave cambia cada día. Si vuelve la anterior cuando la nueva ya llevaba rato en uso, alguien copió una de las dos: se desvincula.
     * Si la nueva nunca llegó a usarse (corte de luz, internet), se le da otra.
     */
    @Transactional public Optional<Ingreso> entra(String llave, Latido l) {
        String[] p = llave == null ? new String[0] : llave.split("\\.", 2); if (p.length != 2 || !p[0].matches("[0-9a-f-]{36}")) return Optional.empty();
        UUID id = UUID.fromString(p[0]); var t = uno("select * from televisor where id = ?", id); if (t == null || t.get("huella") == null || t.get("estado").equals("REVOCADA")) return Optional.empty();
        Instant ya = d.reloj.ahora(), rotada = i(t, "rotada_en"), vista = i(t, "vista_en"); String h = Acceso.huella(p[1]), actual = (String) t.get("huella"), nueva = null; boolean esActual = igual(h, actual);
        if (!esActual && !igual(h, (String) t.get("huella_antes"))) return Optional.empty();
        if (vista != null && vista.plus(INACTIVA).isBefore(ya)) { revocar(null, id, "TV_CADUCADA", "90 días sin usarse"); return Optional.empty(); }
        if (!esActual && rotada.plus(A_LA_VEZ).isBefore(ya) && vista != null && !vista.isBefore(rotada.plus(SE_PERDIO))) { revocar(null, id, "TV_LLAVE_REUSADA", "Se usó una llave ya cambiada"); return Optional.empty(); }
        if (rotada.plus(esActual ? ROTA : A_LA_VEZ).isBefore(ya)) {
            nueva = azar(); if (jdbc.update("update televisor set huella = ?, huella_antes = ?, rotada_en = ?, vista_en = ? where id = ? and huella = ?", Acceso.huella(nueva), h, ts(ya), ts(ya), id, actual) == 0) nueva = null;
        }
        if (vista == null) d.auditar(null, "TV_CONECTADA", objeto(id), (String) t.get("nombre"));
        if (vista == null || vista.plus(LATIDO).isBefore(ya) || !Objects.equals(l.pantalla, t.get("pantalla")) || !Objects.equals(l.sonido, t.get("sonido")) || !Objects.equals(l.completa, t.get("completa")) || !Objects.equals(l.version, t.get("version")))
            jdbc.update("update televisor set vista_en = ?, pantalla = ?, sonido = ?, completa = ?, version = ? where id = ?", ts(ya), l.pantalla, l.sonido, l.completa, l.version, id);
        Orden o = null;
        if (t.get("orden") != null && t.get("orden_hecha_en") == null) {
            if (t.get("orden_id").toString().equals(l.recibida)) jdbc.update("update televisor set orden_hecha_en = ? where id = ? and orden_id = ?", ts(ya), id, t.get("orden_id"));
            else if (i(t, "orden_en").plus(ORDEN).isAfter(ya)) o = new Orden((UUID) t.get("orden_id"), (String) t.get("orden"));
        }
        return Optional.of(new Ingreso(id, t.get("estado").equals("SUSPENDIDA"), o, nueva == null ? null : id + "." + nueva));
    }
    public void mostro(UUID id, Instant datos) { if (datos != null) jdbc.update("update televisor set datos_en = ? where id = ? and datos_en is distinct from ?", ts(datos), id, ts(datos)); }

    // ---- Lo que hace Dirección

    public List<Map<String, Object>> todas() {
        Instant ya = d.reloj.ahora();
        return jdbc.queryForList("select id, nombre, ubicacion, estado, autorizada_por, autorizada_en, revocada_en, vista_en, datos_en, navegador, pantalla, sonido, completa, version, orden, orden_en, orden_hecha_en, coalesce(vista_en > ?, false) conectada from televisor order by estado = 'REVOCADA', lower(nombre), autorizada_en", ts(ya.minus(CONECTADA)));
    }
    public Map<String, Object> buscar(Usuario u, String codigo) { return pendiente(u, codigo); }
    @Transactional public UUID autorizar(Usuario u, String codigo, String nombre, String ubicacion) {
        var s = pendiente(u, codigo); UUID id = UUID.randomUUID(); Instant ya = d.reloj.ahora();
        jdbc.update("insert into televisor(id, nombre, ubicacion, navegador, autorizada_por, autorizada_en) values (?, ?, ?, ?, ?, ?)", id, nombre.strip(), texto(ubicacion), s.get("navegador"), u.nombre, ts(ya));
        // Dos personas a la vez: solo una la autoriza; la otra deshace lo suyo.
        if (jdbc.update("update televisor_solicitud set estado = 'APROBADA', televisor_id = ?, vence_en = ? where id = ? and estado = 'PENDIENTE'", id, ts(ya.plus(SOLICITUD)), s.get("id")) == 0) throw new IllegalStateException("Ese código ya se usó");
        d.auditar(u, "TV_AUTORIZADA", objeto(id), nombre.strip() + " · " + s.get("navegador")); return id;
    }
    @Transactional public void rechazar(Usuario u, String codigo) {
        var s = pendiente(u, codigo); if (jdbc.update("update televisor_solicitud set estado = 'RECHAZADA' where id = ? and estado = 'PENDIENTE'", s.get("id")) == 1) d.auditar(u, "TV_RECHAZADA", "televisión", (String) s.get("navegador"));
    }
    @Transactional public void cambiar(Usuario u, UUID id, String nombre, String ubicacion) {
        var t = viva(id); jdbc.update("update televisor set nombre = ?, ubicacion = ? where id = ?", nombre.strip(), texto(ubicacion), id);
        d.auditar(u, "TV_CAMBIO", objeto(id), t.get("nombre") + " → " + nombre.strip() + (texto(ubicacion).isEmpty() ? "" : " · " + texto(ubicacion)));
    }
    @Transactional public void hacer(Usuario u, UUID id, String accion) {
        var t = viva(id); String nombre = (String) t.get("nombre"); boolean activa = t.get("estado").equals("ACTIVA");
        switch (accion) {
            case "suspender" -> { if (activa) { jdbc.update("update televisor set estado = 'SUSPENDIDA', orden = null where id = ?", id); d.auditar(u, "TV_SUSPENDIDA", objeto(id), nombre); } }
            case "reactivar" -> { if (!activa) { jdbc.update("update televisor set estado = 'ACTIVA' where id = ?", id); d.auditar(u, "TV_REACTIVADA", objeto(id), nombre); } }
            case "desvincular" -> revocar(u, id, "TV_DESVINCULADA", nombre);
            case "actualizar", "recargar" -> {
                if (!activa) throw new IllegalStateException("Está suspendida: primero hay que reactivarla");
                jdbc.update("update televisor set orden = ?, orden_id = ?, orden_en = ?, orden_hecha_en = null where id = ?", accion.toUpperCase(Locale.ROOT), UUID.randomUUID(), ts(d.reloj.ahora()), id); d.auditar(u, accion.equals("recargar") ? "TV_RECARGA" : "TV_ACTUALIZA", objeto(id), nombre);
            }
            default -> throw new IllegalArgumentException("Esa orden no existe");
        }
    }
    public List<Map<String, Object>> historial(UUID id) { return jdbc.queryForList("select accion, detalle, quien, en from auditoria where objeto = ? order by id desc limit 50", objeto(id)); }

    private Map<String, Object> pendiente(Usuario u, String codigo) {
        Instant ya = d.reloj.ahora(); List<Instant> f = fallidos.computeIfAbsent(u.id == null ? 0 : u.id, k -> Collections.synchronizedList(new ArrayList<>())); f.removeIf(x -> x.plus(CASTIGO).isBefore(ya));
        if (f.size() >= INTENTOS) throw new IllegalStateException("Demasiados códigos equivocados. Esperen diez minutos.");
        var s = uno("select id, navegador, creada_en, vence_en from televisor_solicitud where codigo = ? and estado = 'PENDIENTE' and vence_en > ?", Acceso.huella(codigo.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "")), ts(ya));
        if (s == null) { f.add(ya); throw new IllegalArgumentException("Ese código no existe, ya se usó o venció. Revisen el que está en la televisión."); }
        return s;
    }
    private void revocar(Usuario u, UUID id, String accion, String detalle) { jdbc.update("update televisor set estado = 'REVOCADA', huella = null, huella_antes = null, orden = null, revocada_en = ? where id = ?", ts(d.reloj.ahora()), id); d.auditar(u, accion, objeto(id), detalle); }
    private Map<String, Object> viva(UUID id) { var t = uno("select nombre, estado from televisor where id = ? and estado <> 'REVOCADA' for update", id); if (t == null) throw new IllegalArgumentException("Esa televisión ya no está vinculada"); return t; }
    /** Aprovecha cada solicitud nueva para quitar lo viejo: así no hace falta otra tarea. */
    private void limpiar(Instant ya) {
        jdbc.update("delete from televisor_solicitud where creada_en < ?", ts(ya.minus(Duration.ofDays(1)))); jdbc.update("delete from televisor where vista_en is null and autorizada_en < ? or revocada_en < ?", ts(ya.minus(Duration.ofDays(1))), ts(ya.minus(INACTIVA)));
    }

    /** Qué navegador es, en palabras; la ficha técnica completa no se guarda. */
    static String navegador(String a) {
        if (a == null) return "Navegador sin identificar"; String x = a.toLowerCase(Locale.ROOT);
        String en = x.contains("tizen") ? "TV Samsung" : x.contains("web0s") || x.contains("webos") ? "TV LG" : x.contains("aft") && x.contains("android") ? "Fire TV" : x.contains("android") && (x.contains("tv") || x.contains("bravia")) ? "Android TV" : x.contains("cros") ? "Chromebook" : x.contains("android") ? "Android" : x.contains("iphone") || x.contains("ipad") ? "iPhone o iPad" : x.contains("windows") ? "computadora Windows" : x.contains("mac os") ? "Mac" : x.contains("linux") ? "Linux" : "equipo sin identificar";
        String con = x.contains("samsungbrowser") ? "Samsung Internet" : x.contains("edg") ? "Edge" : x.contains("firefox") ? "Firefox" : x.contains("silk") ? "Silk" : x.contains("chrome") ? "Chrome" : x.contains("safari") ? "Safari" : "Navegador";
        return con + " en " + en;
    }
    private static String objeto(UUID id) { return "televisión " + id; }
    private static String texto(String t) { return t == null ? "" : t.strip(); }
    private static String azar() { byte[] b = new byte[32]; AZAR.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static boolean igual(String a, String b) { return a != null && b != null && MessageDigest.isEqual(a.getBytes(), b.getBytes()); }
    private static Timestamp ts(Instant i) { return Timestamp.from(i); }
    private static Instant i(Map<String, Object> m, String c) { return m.get(c) == null ? null : ((Timestamp) m.get(c)).toInstant(); }
    private Map<String, Object> uno(String sql, Object... p) { return jdbc.queryForList(sql, p).stream().findFirst().orElse(null); }
}
