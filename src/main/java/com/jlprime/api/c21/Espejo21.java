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
    private static final int PAGINAS_MAX = 500; private static final Duration COMPLETA = Duration.ofHours(6), TRASLAPE = Duration.ofMinutes(10); private static final int FALTAN_MIN = 5;
    private final Lat21 lat; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj;
    private final Map<String, Instant> completas = new java.util.concurrent.ConcurrentHashMap<>(); private final Map<String, String> fallas = new java.util.concurrent.ConcurrentHashMap<>();
    public Espejo21(Lat21 lat, JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj) { this.lat = lat; this.jdbc = jdbc; this.tx = tx; this.reloj = reloj; }

    public void vuelta() { if (lat.configurada()) copiar(lat); }
    /** Cuánto del cupo del mes se ha usado, en centésimas. */
    private int usado() { return jdbc.queryForObject("select coalesce(sum(lecturas), 0) * 100 / (select valor::int from asignacion_control where clave = 'api_mes') from c21_consumo where dia >= ?", Integer.class, java.sql.Date.valueOf(reloj.mx().toLocalDate().withDayOfMonth(1))); }
    /** Con el cupo casi agotado se cuida lo que más importa: prospectos, equipo y propiedades, una vez por hora. Al agotarse no se lee nada. */
    private boolean espera(String tipo) {
        int van = usado(); if (van >= 100) throw new Cliente21.Error("Se acabó el cupo de consultas del mes: se reanuda el día 1"); if (van < 90) return false;
        if (Set.of("Office", "Client").contains(tipo)) return completas.containsKey(tipo); Instant bien = instante("bien_en", tipo); return completas.containsKey(tipo) && bien != null && reloj.ahora().isBefore(bien.plus(Duration.ofMinutes(55)));
    }
    private Instant instante(String campo, String tipo) { return jdbc.query("select " + campo + " from espejo21_estado where tipo = ?", (r, i) -> Optional.ofNullable(r.getTimestamp(1)), tipo).stream().findFirst().flatMap(x -> x).map(Timestamp::toInstant).orElse(null); }
    /** Cada tipo por separado: si uno falla o no tiene permiso, los demás siguen. */
    public synchronized void copiar(Lat21 api) {
        for (String tipo : TIPOS) uno(api, tipo, false);
    }
    private void uno(Lat21 api, String tipo, boolean soloNuevo) {
        try { if (espera(tipo)) return; copiar(api, tipo, soloNuevo); if (fallas.remove(tipo) != null) suceso(tipo, "RECUPERADA", "Se volvió a leer bien"); }
        catch (RuntimeException e) {
            String m = e instanceof Lat21.Sin s && s.codigo == 403 ? "Falta el permiso en 21Online" : e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); Timestamp ya = Timestamp.from(reloj.ahora());
            jdbc.update("insert into espejo21_estado(tipo, intento_en, falla, falla_en, fallas_seguidas) values (?, ?, ?, ?, 1) on conflict (tipo) do update set intento_en = excluded.intento_en, falla = excluded.falla, falla_en = excluded.falla_en, fallas_seguidas = espejo21_estado.fallas_seguidas + 1", tipo, ya, m, ya);
            if (!m.equals(fallas.put(tipo, m))) { LOG.warn("Espejo de 21Online, {}: {}", tipo, m); suceso(tipo, "FALLA", m); }
        }
    }
    private void suceso(String tipo, String que, String detalle) { jdbc.update("insert into espejo21_suceso(tipo, que, detalle, en) values (?, ?, ?, ?)", tipo, que, detalle, Timestamp.from(reloj.ahora())); }
    /** Solo lo que cambió en los prospectos. No hace nada antes de la primera lectura completa. */
    public synchronized void prospectos() { if (!lat.configurada() || !completas.containsKey("Lead")) return; uno(lat, "Lead", true); }
    private void copiar(Lat21 api, String tipo, boolean soloNuevo) {
        Instant inicio = reloj.ahora(), ultima = completas.get(tipo); api.cuenta = this::anota; boolean completa = !PERSONALES.contains(tipo) || ultima == null || !soloNuevo && !inicio.isBefore(ultima.plus(COMPLETA)); String filtro = "";
        if (!completa) { Timestamp m = jdbc.queryForObject("select max(modificado) from espejo21 where tipo = ?", Timestamp.class, tipo); if (m == null) completa = true; else filtro = "&ModificationTimestamp.gt=" + URLEncoder.encode(m.toInstant().minus(TRASLAPE).toString(), StandardCharsets.UTF_8); }
        Instant empezo = Instant.now(); Map<String, JsonNode> son = new LinkedHashMap<>(); Set<String> vistas = new HashSet<>(); String ruta = Lat21.RAIZ + tipo + "?top=200" + filtro;
        while (ruta != null) {
            if (!vistas.add(ruta) || vistas.size() > PAGINAS_MAX) throw new Cliente21.Error("La paginación no avanza");
            JsonNode r = api.leer(ruta), filas = r.isArray() ? r : r.path("value"); if (!filas.isArray()) throw new Cliente21.Error("La respuesta no trae una lista");
            for (JsonNode x : filas) { String k = x.path(llave(tipo)).asString(""); if (k.isEmpty()) throw new Cliente21.Error("Un registro no trae " + llave(tipo)); son.put(k, x); }
            ruta = r.path("nextLink").asString(""); if (ruta.isEmpty()) ruta = null;
        }
        boolean todo = completa; Timestamp ya = Timestamp.from(inicio);
        int[] cuenta = tx.execute(t -> {       // o se guarda todo o nada
            int antes = vivos(tipo);
            jdbc.batchUpdate("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos, modificado = excluded.modificado, visto_en = excluded.visto_en, retirado_en = null",
                    son.entrySet().stream().map(e -> new Object[]{tipo, e.getKey(), e.getValue().toString().replace("\\u0000", ""), fecha(e.getValue()), ya}).toList());
            if (!todo) return new int[]{antes, 0};
            if (son.size() * 2 < antes) throw new Cliente21.Error("Llegaron " + son.size() + " y había " + antes + ": no se retira nada hasta revisarlo");
            int faltan = faltan(tipo, inicio); if (faltan >= FALTAN_MIN && faltan * 10 >= antes && !confirmada(api, tipo, inicio, faltan, antes)) return null;
            return new int[]{antes, jdbc.update("update espejo21 set retirado_en = ?, datos = case when tipo in ('Client','Lead') then '{}'::jsonb else datos end where tipo = ? and retirado_en is null and visto_en < ?", ya, tipo, ya)};
        });
        long tardo = Duration.between(empezo, Instant.now()).toMillis();
        jdbc.update("insert into espejo21_estado(tipo, intento_en, bien_en, completa_en, parcial_en, registros, duracion_ms) values (?, ?, ?, ?, ?, ?, ?) on conflict (tipo) do update set intento_en = excluded.intento_en, bien_en = excluded.bien_en, completa_en = coalesce(excluded.completa_en, espejo21_estado.completa_en), parcial_en = coalesce(excluded.parcial_en, espejo21_estado.parcial_en), registros = excluded.registros, duracion_ms = excluded.duracion_ms, falla = null, fallas_seguidas = 0",
            tipo, ya, ya, todo && cuenta != null ? ya : null, todo ? null : ya, son.size(), (int) tardo);
        if (cuenta == null) return;      // se guardó lo que llegó; lo que falta sigue vigente hasta comprobarlo
        if (completa) { int hubo = jdbc.update("update espejo21_estado set sospecha_en = null, sospecha_faltan = null where tipo = ? and sospecha_en is not null", tipo); if (hubo > 0 && cuenta[1] == 0) suceso(tipo, "DESCARTADA", "La segunda lectura trajo lo que faltaba"); if (cuenta[1] > 0) suceso(tipo, "BAJAS", cuenta[1] + " ya no están en 21Online, de " + cuenta[0]); completas.put(tipo, inicio); if (ultima == null) LOG.info("Espejo de 21Online, {}: {} registros en {} páginas, {} retirados", tipo, son.size(), vistas.size(), cuenta[1]); }
    }
    private void anota() { jdbc.update("insert into c21_consumo(dia, lecturas) values (?, 1) on conflict (dia) do update set lecturas = c21_consumo.lecturas + 1", java.sql.Date.valueOf(reloj.mx().toLocalDate())); }
    private int faltan(String tipo, Instant desde) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null and visto_en < ?", Integer.class, tipo, Timestamp.from(desde)); }
    /** Faltan muchos de golpe. Se cree si 21Online los da por retirados o si, al menos diez minutos después, una segunda lectura completa echa de menos a los mismos. */
    private boolean confirmada(Lat21 api, String tipo, Instant inicio, int faltan, int antes) {
        Instant sospecha = instante("sospecha_en", tipo); if (sospecha != null && !inicio.isBefore(sospecha.plus(TRASLAPE)) && faltan(tipo, sospecha) == faltan) return true;
        Instant ultima = instante("completa_en", tipo); if (ultima != null && Set.of("Property", "Client").contains(tipo)) {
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

    /** Ya se leyó completo desde que arrancó y la última lectura salió bien. */
    public boolean listo(String tipo) { return completas.containsKey(tipo) && !fallas.containsKey(tipo); }
    boolean trae(String clave) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from espejo21 where tipo = 'Property' and retirado_en is null and lower(llave) = lower(?))", Boolean.class, clave.replaceAll("--\\d+$", ""))); }
    /** Para Ajustes: cuántos hay de cada cosa, cuándo se leyeron y qué falta. */
    public List<Map<String, Object>> estado() {
        if (!lat.configurada()) return List.of();
        return TIPOS.stream().map(tipo -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("tipo", tipo); m.put("total", vivos(tipo)); m.put("leido", completas.get(tipo)); m.put("falla", fallas.get(tipo));
            jdbc.query("select intento_en, bien_en, completa_en, parcial_en, aplicada_en, duracion_ms, fallas_seguidas, sospecha_en, sospecha_faltan from espejo21_estado where tipo = ?", r -> {
                int i = 1; for (String k : List.of("intento", "bien", "completa", "parcial", "aplicada")) { Timestamp t = r.getTimestamp(i++); m.put(k, t == null ? null : t.toInstant()); } m.put("duracionMs", r.getObject(6)); m.put("fallasSeguidas", r.getInt(7)); m.put("sospecha", r.getTimestamp(8) == null ? null : r.getInt(9)); }, tipo);
            if (m.get("leido") == null) m.put("leido", m.get("completa")); return m; }).toList();
    }
}
