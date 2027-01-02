package com.jlprime.api.c21;

import com.jlprime.api.reparto.Reloj;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Espejo de la API Externa de 21Online: oficinas, asesores, propiedades, clientes y prospectos. Solo lee allá y solo escribe en espejo21. */
@Component
public class Espejo21 {
    private static final Logger LOG = LoggerFactory.getLogger(Espejo21.class);
    static final List<String> TIPOS = List.of("Office", "Member", "Property", "Client", "Lead"); private static final Set<String> PERSONALES = Set.of("Client", "Lead");
    private static final int PAGINAS_MAX = 500; private static final Duration TRASLAPE = Duration.ofMinutes(10), APARTADO = Duration.ofMinutes(15), VIEJA = Duration.ofHours(24); private static final int FALTAN_MIN = 5, POR_PAGINA = 200;
    private final Lat21 lat; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj; private final Cupo21 cupo;
    public Espejo21(Lat21 lat, JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj, Cupo21 cupo) { this.lat = lat; this.jdbc = jdbc; this.tx = tx; this.reloj = reloj; this.cupo = cupo; }

    public void vuelta() { if (lat.configurada()) copiar(lat); }
    /** Lo que quedó escrito de cada tipo: con esto se decide si toca leer, así que reiniciar no repite nada. */
    /** fallo: la última falla, no el último intento: la televisión aparta su turno en intento_en y con eso nunca se cumplía la espera. */
    private record Marca(Instant fallo, Instant bien, Instant completa, Instant sospecha, int fallas, String falla) { }
    private Marca marca(String tipo) {
        return jdbc.query("select falla_en, bien_en, completa_en, sospecha_en, fallas_seguidas, falla from espejo21_estado where tipo = ?", (r, i) -> new Marca(en(r.getTimestamp(1)), en(r.getTimestamp(2)), en(r.getTimestamp(3)), en(r.getTimestamp(4)), r.getInt(5), r.getString(6)), tipo).stream().findFirst().orElse(new Marca(null, null, null, null, 0, null));
    }
    private static Instant en(Timestamp t) { return t == null ? null : t.toInstant(); }
    /** Cada cuánto se lee. Al apretar el cupo se sacrifica primero lo que menos cambia; prospectos y propiedades, al final. */
    Duration cada(String tipo, Cupo21.Nivel n) {
        int m = switch (tipo) {
            case "Office" -> 1440; case "Member" -> n.desde(Cupo21.Nivel.ESENCIAL) ? 1440 : n.desde(Cupo21.Nivel.RESERVA) ? 720 : n.desde(Cupo21.Nivel.PRIORIZAR) ? 240 : n.desde(Cupo21.Nivel.REDUCIR) ? 120 : 30;
            case "Client" -> n.desde(Cupo21.Nivel.RESERVA) ? 720 : n.desde(Cupo21.Nivel.PRIORIZAR) ? 180 : n.desde(Cupo21.Nivel.REDUCIR) ? 60 : 15;
            case "Property" -> n.desde(Cupo21.Nivel.ESENCIAL) ? 180 : n.desde(Cupo21.Nivel.RESERVA) ? 60 : n.desde(Cupo21.Nivel.PRIORIZAR) ? 30 : 15; default -> n.desde(Cupo21.Nivel.ESENCIAL) ? 60 : n.desde(Cupo21.Nivel.RESERVA) ? 30 : 15; };
        // las propiedades siempre se leen completas (la API no documenta otro filtro): con más de cinco páginas se espacian para no pasar de 480 consultas al día
        return Duration.ofMinutes(tipo.equals("Property") ? m * (long) Math.max(1, Math.ceilDiv(vivos(tipo), POR_PAGINA * 5)) : m);
    }
    private static Duration completa(Cupo21.Nivel n) { return Duration.ofHours(n.desde(Cupo21.Nivel.ESENCIAL) ? 72 : n.desde(Cupo21.Nivel.REDUCIR) ? 24 : 12); }
    /** Los clientes y prospectos se releen completos dos veces al día: es la única forma de saber cuáles salieron. */
    private boolean tocaCompleta(String tipo, Marca m, Cupo21.Nivel n) { Instant ya = reloj.ahora(); return !PERSONALES.contains(tipo) || m.completa == null || !ya.isBefore(m.completa.plus(completa(n))) && (m.sospecha == null || !ya.isBefore(m.sospecha.plus(TRASLAPE))); }
    private boolean toca(String tipo, boolean soloNuevo, Marca m, Cupo21.Nivel n) {
        Instant ya = reloj.ahora(); if (m.fallas > 0 && m.fallo != null && ya.isBefore(m.fallo.plus(Duration.ofMinutes(Math.min(120, 15L << Math.min(4, m.fallas - 1)))))) return false;      // lo que falla se insiste cada vez menos
        if (m.bien == null) return true; if (soloNuevo) return !ya.isBefore(m.bien.plusSeconds(60)); if (m.completa == null) return !ya.isBefore(m.bien.plus(TRASLAPE));      // lo que se acaba de leer se reutiliza
        return !ya.isBefore(m.bien.plus(cada(tipo, n))) || PERSONALES.contains(tipo) && tocaCompleta(tipo, m, n);
    }
    /** Solo una copia de Salvia lee cada tipo. Si se cae a la mitad, el lugar se libera solo. */
    private boolean aparta(String tipo) {
        Timestamp ya = Timestamp.from(reloj.ahora()); return jdbc.update("insert into espejo21_estado as e (tipo, ocupado_hasta) values (?, ?) on conflict (tipo) do update set ocupado_hasta = excluded.ocupado_hasta where e.ocupado_hasta is null or e.ocupado_hasta <= ?", tipo, Timestamp.from(reloj.ahora().plus(APARTADO)), ya) == 1;
    }
    /** Cada tipo por separado: si uno falla o no tiene permiso, los demás siguen. Solo lee lo que ya toca. */
    public synchronized void copiar(Lat21 api) { for (String tipo : TIPOS) uno(api, tipo, false); }
    private void uno(Lat21 api, String tipo, boolean soloNuevo) {
        if (!aparta(tipo)) return; Marca m = marca(tipo);
        try {
            Cupo21.Nivel n = cupo.uso().nivel(); if (!toca(tipo, soloNuevo, m, n)) return;
            if (n == Cupo21.Nivel.SUSPENDIDO) throw new Cliente21.Error("Se acabó el cupo de consultas del mes: se reanuda el día 1");
            copiar(api, tipo, !soloNuevo && tocaCompleta(tipo, m, n), m); if (m.falla != null) suceso(tipo, "RECUPERADA", "Se volvió a leer bien");
        } catch (RuntimeException e) {
            String x = e instanceof Lat21.Sin s && s.codigo == 403 ? "Falta el permiso en 21Online" : e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); Timestamp ya = Timestamp.from(reloj.ahora());
            jdbc.update("update espejo21_estado set intento_en = ?, falla = ?, falla_en = ?, fallas_seguidas = fallas_seguidas + 1 where tipo = ?", ya, x, ya, tipo);
            if (!x.equals(m.falla)) { LOG.warn("Espejo de 21Online, {}: {}", tipo, x); suceso(tipo, "FALLA", x); }
        } finally { jdbc.update("update espejo21_estado set ocupado_hasta = null where tipo = ?", tipo); }
    }
    private void suceso(String tipo, String que, String detalle) { jdbc.update("insert into espejo21_suceso(tipo, que, detalle, en) values (?, ?, ?, ?)", tipo, que, detalle, Timestamp.from(reloj.ahora())); }
    /** Solo lo que cambió en los prospectos. No hace nada antes de la primera lectura completa. */
    public synchronized void prospectos() { if (lat.configurada() && marca("Lead").completa != null) uno(lat, "Lead", true); }
    private void copiar(Lat21 api, String tipo, boolean completa, Marca m) {
        Instant inicio = reloj.ahora(); api.cupo = cupo; String filtro = "";
        if (!completa) { Timestamp u = jdbc.queryForObject("select max(modificado) from espejo21 where tipo = ?", Timestamp.class, tipo); if (u == null) completa = true; else filtro = "&ModificationTimestamp.gt=" + URLEncoder.encode(u.toInstant().minus(TRASLAPE).toString(), StandardCharsets.UTF_8); }
        Instant empezo = Instant.now(); Map<String, JsonNode> son = new LinkedHashMap<>(); Set<String> vistas = new HashSet<>(); String ruta = Lat21.RAIZ + tipo + "?top=" + POR_PAGINA + filtro;
        while (ruta != null) {
            if (!vistas.add(ruta) || vistas.size() > PAGINAS_MAX) throw new Cliente21.Error("La paginación no avanza");
            JsonNode r = api.leer(ruta), filas = r.isArray() ? r : r.path("value"); if (!filas.isArray()) throw new Cliente21.Error("La respuesta no trae una lista");
            for (JsonNode x : filas) { String k = x.path(llave(tipo)).asString(""); if (k.isEmpty()) throw new Cliente21.Error("Un registro no trae " + llave(tipo)); son.put(k, x); }
            ruta = r.path("nextLink").asString(""); if (ruta.isEmpty()) ruta = null;
        }
        boolean todo = completa; Timestamp ya = Timestamp.from(inicio);
        int[] trajo = new int[2];
        int[] cuenta = tx.execute(t -> {       // o se guarda todo o nada
            int antes = vivos(tipo); Map<String, String> era = huellas(tipo, son.keySet());
            jdbc.batchUpdate("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos, modificado = excluded.modificado, visto_en = excluded.visto_en, retirado_en = null",
                    son.entrySet().stream().map(e -> new Object[]{tipo, e.getKey(), e.getValue().toString().replace("\\u0000", ""), fecha(e.getValue()), ya}).toList());
            huellas(tipo, son.keySet()).forEach((k, h) -> { if (!era.containsKey(k)) trajo[0]++; else if (!h.equals(era.get(k))) trajo[1]++; });
            if (!todo) return new int[]{antes, 0};
            if (son.size() * 2 < antes) throw new Cliente21.Error("Llegaron " + son.size() + " y había " + antes + ": no se retira nada hasta revisarlo");
            int faltan = faltan(tipo, inicio); if ((tipo.equals("Member") ? faltan > 0 : faltan >= FALTAN_MIN && faltan * 10 >= antes) && !confirmada(api, tipo, inicio, faltan, antes)) return null;
            return new int[]{antes, jdbc.update("update espejo21 set retirado_en = ?, datos = case when tipo in ('Client','Lead') then '{}'::jsonb else datos end where tipo = ? and retirado_en is null and visto_en < ?", ya, tipo, ya)};
        });
        long tardo = Duration.between(empezo, Instant.now()).toMillis();
        jdbc.update("insert into espejo21_estado(tipo, intento_en, bien_en, completa_en, parcial_en, registros, duracion_ms, nuevos, cambiados, iguales, retirados) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (tipo) do update set intento_en = excluded.intento_en, bien_en = excluded.bien_en, completa_en = coalesce(excluded.completa_en, espejo21_estado.completa_en), parcial_en = coalesce(excluded.parcial_en, espejo21_estado.parcial_en), registros = excluded.registros, duracion_ms = excluded.duracion_ms, nuevos = excluded.nuevos, cambiados = excluded.cambiados, iguales = excluded.iguales, retirados = excluded.retirados, falla = null, fallas_seguidas = 0, aplicada_en = case when excluded.parcial_en is not null and excluded.nuevos + excluded.cambiados = 0 and espejo21_estado.aplicada_en >= espejo21_estado.bien_en then excluded.bien_en else espejo21_estado.aplicada_en end",       // si una lectura parcial no trae nada nuevo no se vuelve a pasar todo a Salvia: con miles de prospectos eso costaba cada cinco minutos
            tipo, ya, ya, todo && cuenta != null ? ya : null, todo ? null : ya, son.size(), (int) tardo, trajo[0], trajo[1], son.size() - trajo[0] - trajo[1], cuenta == null ? 0 : cuenta[1]);
        if (cuenta == null) return;      // se guardó lo que llegó; lo que falta sigue vigente hasta comprobarlo
        if (completa) { int hubo = jdbc.update("update espejo21_estado set sospecha_en = null, sospecha_faltan = null where tipo = ? and sospecha_en is not null", tipo); if (hubo > 0 && cuenta[1] == 0) suceso(tipo, "DESCARTADA", "La segunda lectura trajo lo que faltaba"); if (cuenta[1] > 0) suceso(tipo, "BAJAS", cuenta[1] + " ya no están en 21Online, de " + cuenta[0]); if (m.completa == null) LOG.info("Espejo de 21Online, {}: {} registros en {} páginas, {} retirados", tipo, son.size(), vistas.size(), cuenta[1]); }
    }
    private Map<String, String> huellas(String tipo, Set<String> llaves) { Map<String, String> h = new HashMap<>(); jdbc.query("select llave, md5(datos::text) from espejo21 where tipo = ? and retirado_en is null and llave = any(?)", ps -> { ps.setString(1, tipo); ps.setArray(2, ps.getConnection().createArrayOf("text", llaves.toArray())); }, r -> { h.put(r.getString(1), r.getString(2)); }); return h; }
    private int faltan(String tipo, Instant desde) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null and visto_en < ?", Integer.class, tipo, Timestamp.from(desde)); }
    /** Faltan muchos de golpe. Se cree si 21Online los da por retirados o si, al menos diez minutos después, una segunda lectura completa echa de menos a los mismos. */
    private boolean confirmada(Lat21 api, String tipo, Instant inicio, int faltan, int antes) {
        Marca m = marca(tipo); Instant sospecha = m.sospecha, ultima = m.completa; if (sospecha != null && !inicio.isBefore(sospecha.plus(TRASLAPE)) && faltan(tipo, sospecha) == faltan) return true;
        if (ultima != null && Set.of("Property", "Client").contains(tipo)) {
            Set<String> fuera = retirados(api, tipo, ultima); List<String> son = jdbc.queryForList("select llave from espejo21 where tipo = ? and retirado_en is null and visto_en < ?", String.class, tipo, Timestamp.from(inicio)); if (fuera.containsAll(son)) return true;
        }
        if (sospecha == null || faltan(tipo, sospecha) != faltan) {
            jdbc.update("insert into espejo21_estado(tipo, sospecha_en, sospecha_faltan) values (?, ?, ?) on conflict (tipo) do update set sospecha_en = excluded.sospecha_en, sospecha_faltan = excluded.sospecha_faltan", tipo, Timestamp.from(inicio), faltan);
            suceso(tipo, "SOSPECHA", "Faltaron " + faltan + " de " + antes + " en una lectura. Siguen vigentes hasta comprobarlo con otra"); LOG.warn("Espejo de 21Online, {}: faltan {} de {}; no se retira nada hasta otra lectura", tipo, faltan, antes);
        }
        return false;
    }
    /** La lista oficial de lo que salió. Si no se puede leer, decide la segunda lectura. */
    private Set<String> retirados(Lat21 api, String tipo, Instant desde) {
        Set<String> son = new HashSet<>(), vistas = new HashSet<>(); String ruta = Lat21.RAIZ + tipo + "/removed?since=" + URLEncoder.encode(desde.minus(TRASLAPE).toString(), StandardCharsets.UTF_8);
        try { while (ruta != null && vistas.add(ruta) && vistas.size() <= 20) { JsonNode r = api.leer(ruta); for (JsonNode x : r.isArray() ? r : r.path("value")) son.add(x.path(llave(tipo)).asString("")); ruta = r.path("nextLink").asString(""); if (ruta.isEmpty()) ruta = null; } } catch (Cliente21.Error e) { return Set.of(); }
        return son;
    }
    /** Salvia ya usa lo leído: no basta con haberlo copiado. */
    public void aplicada(String tipo) { jdbc.update("update espejo21_estado set aplicada_en = ? where tipo = ?", Timestamp.from(reloj.ahora()), tipo); }
    private static String llave(String tipo) { return tipo.equals("Property") ? "ListingKey" : tipo + "Key"; }
    private static Timestamp fecha(JsonNode x) { try { return Timestamp.from(OffsetDateTime.parse(x.path("ModificationTimestamp").asString("")).toInstant()); } catch (DateTimeException e) { return null; } }
    private int vivos(String tipo) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null", Integer.class, tipo); }

    /** Se leyó completo alguna vez, la última lectura salió bien y es de hoy. Lo leído antes de reiniciar sigue valiendo. */
    public boolean listo(String tipo) { Marca m = marca(tipo); return m.completa != null && m.falla == null && m.bien.isAfter(reloj.ahora().minus(VIEJA)); }
    /** Trajo algo que Salvia todavía no usa. */
    public boolean pendiente() { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from espejo21_estado where tipo <> 'Office' and bien_en is not null and (aplicada_en is null or aplicada_en < bien_en))", Boolean.class)); }
    void rechazados(String tipo, long n) { jdbc.update("update espejo21_estado set rechazados = ? where tipo = ?", n, tipo); }
    /** De cuándo es lo que se enseña. vieja: ya pasó tanto que hay que decirlo. */
    public record Frescura(String tipo, Instant bien, boolean vieja) { }
    public List<Frescura> frescura() { return !lat.configurada() ? List.of() : TIPOS.stream().filter(t -> !t.equals("Office")).map(t -> { Instant b = marca(t).bien; return new Frescura(t, b, b == null || vieja(t, b)); }).toList(); }
    public boolean vieja(String tipo, Instant bien) { return bien.isBefore(reloj.ahora().minus(cada(tipo, cupo.uso().nivel())).minus(Duration.ofHours(2))); }
    boolean trae(String clave) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from espejo21 where tipo = 'Property' and retirado_en is null and lower(llave) = lower(?))", Boolean.class, clave.replaceAll("--\\d+$", ""))); }
    /** Para Ajustes: cuántos hay de cada cosa, cuándo se leyeron y qué falta. */
    public List<Map<String, Object>> estado() {
        if (!lat.configurada()) return List.of();
        return TIPOS.stream().map(tipo -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("tipo", tipo); m.put("total", vivos(tipo)); m.put("leido", null); m.put("falla", null);
            jdbc.query("select intento_en, bien_en, completa_en, parcial_en, aplicada_en, duracion_ms, fallas_seguidas, sospecha_en, sospecha_faltan, falla, registros, nuevos, cambiados, iguales, retirados, rechazados from espejo21_estado where tipo = ?", r -> {
                int i = 1; for (String k : List.of("intento", "bien", "completa", "parcial", "aplicada")) { Timestamp t = r.getTimestamp(i++); m.put(k, t == null ? null : t.toInstant()); } m.put("duracionMs", r.getObject(6)); m.put("fallasSeguidas", r.getInt(7)); m.put("sospecha", r.getTimestamp(8) == null ? null : r.getInt(9)); m.put("falla", r.getString(10)); m.put("leido", m.get("completa"));
                i = 11; for (String k : List.of("recibidos", "nuevos", "cambiados", "iguales", "retirados", "rechazados")) m.put(k, r.getObject(i++)); }, tipo); return m; }).toList();
    }
}
