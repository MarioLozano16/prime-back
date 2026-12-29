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
    private static final int PAGINAS_MAX = 500; private static final Duration COMPLETA = Duration.ofHours(6), TRASLAPE = Duration.ofMinutes(10);
    private final Lat21 lat; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj;
    private final Map<String, Instant> completas = new java.util.concurrent.ConcurrentHashMap<>(); private final Map<String, String> fallas = new java.util.concurrent.ConcurrentHashMap<>();
    public Espejo21(Lat21 lat, JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj) { this.lat = lat; this.jdbc = jdbc; this.tx = tx; this.reloj = reloj; }

    public void vuelta() { if (lat.configurada()) copiar(lat); }
    /** Cada tipo por separado: si uno falla o no tiene permiso, los demás siguen. */
    public synchronized void copiar(Lat21 api) {
        for (String tipo : TIPOS) try { copiar(api, tipo); fallas.remove(tipo); }
            catch (RuntimeException e) { String m = e instanceof Lat21.Sin s && s.codigo == 403 ? "Falta el permiso en 21Online" : e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); if (!m.equals(fallas.put(tipo, m))) LOG.warn("Espejo de 21Online, {}: {}", tipo, m); }
    }
    /** Solo lo que cambió en los prospectos. No hace nada antes de la primera lectura completa. */
    public synchronized void prospectos() { if (!lat.configurada() || !completas.containsKey("Lead")) return; try { copiar(lat, "Lead"); fallas.remove("Lead"); } catch (RuntimeException e) { fallas.put("Lead", e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName()); } }
    private void copiar(Lat21 api, String tipo) {
        Instant inicio = reloj.ahora(), ultima = completas.get(tipo); boolean completa = !PERSONALES.contains(tipo) || ultima == null || !inicio.isBefore(ultima.plus(COMPLETA)); String filtro = "";
        if (!completa) { Timestamp m = jdbc.queryForObject("select max(modificado) from espejo21 where tipo = ?", Timestamp.class, tipo); if (m == null) completa = true; else filtro = "&ModificationTimestamp.gt=" + URLEncoder.encode(m.toInstant().minus(TRASLAPE).toString(), StandardCharsets.UTF_8); }
        Map<String, JsonNode> son = new LinkedHashMap<>(); Set<String> vistas = new HashSet<>(); String ruta = Lat21.RAIZ + tipo + "?top=200" + filtro;
        while (ruta != null) {
            if (!vistas.add(ruta) || vistas.size() > PAGINAS_MAX) throw new Cliente21.Error("La paginación no avanza");
            jdbc.update("insert into c21_consumo(dia, lecturas) values (?, 1) on conflict (dia) do update set lecturas = c21_consumo.lecturas + 1", java.sql.Date.valueOf(reloj.mx().toLocalDate())); JsonNode r = api.leer(ruta), filas = r.isArray() ? r : r.path("value"); if (!filas.isArray()) throw new Cliente21.Error("La respuesta no trae una lista");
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
            return new int[]{antes, jdbc.update("update espejo21 set retirado_en = ?, datos = case when tipo in ('Client','Lead') then '{}'::jsonb else datos end where tipo = ? and retirado_en is null and visto_en < ?", ya, tipo, ya)};
        });
        if (completa) { completas.put(tipo, inicio); if (ultima == null) LOG.info("Espejo de 21Online, {}: {} registros en {} páginas, {} retirados", tipo, son.size(), vistas.size(), cuenta[1]); }
    }
    private static String llave(String tipo) { return tipo.equals("Property") ? "ListingKey" : tipo + "Key"; }
    private static Timestamp fecha(JsonNode x) { try { return Timestamp.from(OffsetDateTime.parse(x.path("ModificationTimestamp").asString("")).toInstant()); } catch (DateTimeException e) { return null; } }
    private int vivos(String tipo) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null", Integer.class, tipo); }

    /** Ya se leyó completo desde que arrancó y la última lectura salió bien. */
    public boolean listo(String tipo) { return completas.containsKey(tipo) && !fallas.containsKey(tipo); }
    boolean trae(String clave) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from espejo21 where tipo = 'Property' and retirado_en is null and lower(llave) = lower(?))", Boolean.class, clave.replaceAll("--\\d+$", ""))); }
    /** Para Ajustes: cuántos hay de cada cosa, cuándo se leyeron y qué falta. */
    public List<Map<String, Object>> estado() {
        if (!lat.configurada()) return List.of();
        return TIPOS.stream().map(tipo -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("tipo", tipo); m.put("total", vivos(tipo)); m.put("leido", completas.get(tipo)); m.put("falla", fallas.get(tipo)); return m; }).toList();
    }
}
