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
    /** Listas de valores sin datos personales: sirven para saber cómo nombra 21Online cada cosa. */
    private static final Map<String, List<String>> VALORES = Map.of("Member", List.of("MemberStatus", "MemberRole"), "Property", List.of("StandardStatus", "OperationType", "PropertyType", "PropertySubType", "ListPriceCurrency"), "Lead", List.of("Stage", "ContactMedium"));
    private final Lat21 lat; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj;
    private final Map<String, Instant> completas = new HashMap<>(); private final Map<String, String> fallas = new java.util.concurrent.ConcurrentHashMap<>();
    public Espejo21(Lat21 lat, JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj) { this.lat = lat; this.jdbc = jdbc; this.tx = tx; this.reloj = reloj; }

    public void vuelta() { if (lat.configurada()) copiar(lat); }
    /** Cada tipo por separado: si uno falla o no tiene permiso, los demás siguen. */
    public synchronized void copiar(Lat21 api) {
        for (String tipo : TIPOS) try { copiar(api, tipo); fallas.remove(tipo); }
            catch (RuntimeException e) { String m = e instanceof Lat21.Sin s && s.codigo == 403 ? "Falta el permiso en 21Online" : e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); if (!m.equals(fallas.put(tipo, m))) LOG.warn("Espejo de 21Online, {}: {}", tipo, m); }
        uniones();
    }
    /** Una vez por arranque: con qué se puede unir cada cosa con lo nuestro. Solo cuentas y formas, nunca valores. */
    private void uniones() {
        if (medido) return; medido = true; Map<String, Object> r = new LinkedHashMap<>();
        UNIONES.forEach((k, sql) -> { try { r.put(k, jdbc.queryForList(sql, String.class)); } catch (RuntimeException e) { r.put(k, e.getClass().getSimpleName()); } }); LOG.info("Espejo de 21Online, uniones: {}", r);
    }
    private boolean medido; private static final String P = "from espejo21 e join propiedad p on not p.prueba and p.origen_id is not null and ", FORMA = "regexp_replace(regexp_replace(%s, '[0-9]', '9', 'g'), '[a-z]', 'a', 'g')";
    private static final Map<String, String> UNIONES = new TreeMap<>(Map.of(
        "propiedad: forma de ListingKey", "select distinct " + FORMA.formatted("left(llave, 3)") + " || ' de ' || length(llave) from espejo21 where tipo = 'Property'",
        "propiedad: forma de nuestro ID", "select distinct length(origen_id)::text from propiedad where not prueba and origen_id is not null",
        "propiedad: forma de la foto", "select distinct split_part(regexp_replace(regexp_replace(datos->'Media'->0->>'MediaURL', '[0-9a-f]{8}-[0-9a-f-]{27}', 'UUID', 'g'), '[0-9]{3,}|[0-9a-f]{12,}', 'N', 'g'), '?', 1) from espejo21 where tipo = 'Property' limit 5",
        "propiedad: ID en sus fotos", "select count(distinct e.llave)::text " + P + "e.tipo = 'Property' and e.datos->>'Media' like '%' || p.origen_id || '%'",
        "propiedad: precio, operación y superficie", "select count(distinct e.llave) || ' / ' || count(*) " + P + "e.tipo = 'Property' and (e.datos->>'ListPrice')::numeric = p.precio and (e.datos->>'OperationType' = 'ForSale') = (p.operacion = 'VENTA') and p.superficie_m2 in (round((e.datos->>'LivingArea')::numeric, 2), round((e.datos->>'LotSizeArea')::numeric, 2))",
        "propiedad: captador en el espejo", "select count(*)::text from espejo21 e join espejo21 m on m.tipo = 'Member' and m.llave = e.datos->>'ListAgentKey' where e.tipo = 'Property'",
        "asesor: por teléfono, correo o nombre", "select count(distinct a.id) || ' de ' || (select count(*) from asesor where not prueba) from espejo21 e join asesor a on not a.prueba and (right(regexp_replace(e.datos->>'MemberPhone', '\\D', '', 'g'), 10) = a.telefono or lower(a.correo) in (lower(e.datos->>'MemberEmail'), lower(e.datos->>'MemberAccountEmail')) or lower(a.nombre) = lower(e.datos->>'MemberFullName')) where e.tipo = 'Member'",
        "cliente: con teléfono, con asesor, en cartera", "select count(*) filter (where jsonb_array_length(datos->'Phones') > 0) || ', ' || count(*) filter (where datos->>'PrimaryMemberKey' is not null) || ', ' || count(*) filter (where exists (select 1 from jsonb_array_elements(datos->'Phones') t join cartera c on c.telefono = right(regexp_replace(t->>'number', '\\D', '', 'g'), 10))) from espejo21 where tipo = 'Client' and retirado_en is null",
        "ajeno: propiedades", "select prueba || ' ' || estado || ' sin ID ' || count(*) from propiedad where origen_id is null group by prueba, estado",
        "ajeno: clientes", "select clase || ': ' || count(*) from (select case when c.prueba then 'demostración' when exists (select 1 from lead l where l.cliente_id = c.id and l.externo_id is not null) then 'del CSV de 21Online' else 'propio' end || case when exists (select 1 from mensaje m where m.cliente_id = c.id) then ', con mensajes' else ', sin mensajes' end clase from cliente c) x group by clase"));
    private void copiar(Lat21 api, String tipo) {
        Instant inicio = reloj.ahora(), ultima = completas.get(tipo); boolean completa = !PERSONALES.contains(tipo) || ultima == null || !inicio.isBefore(ultima.plus(COMPLETA)); String filtro = "";
        if (!completa) { Timestamp m = jdbc.queryForObject("select max(modificado) from espejo21 where tipo = ?", Timestamp.class, tipo); if (m == null) completa = true; else filtro = "&ModificationTimestamp.gt=" + URLEncoder.encode(m.toInstant().minus(TRASLAPE).toString(), StandardCharsets.UTF_8); }
        Map<String, JsonNode> son = new LinkedHashMap<>(); Set<String> vistas = new HashSet<>(); String ruta = Lat21.RAIZ + tipo + "?top=200" + filtro;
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
            return new int[]{antes, jdbc.update("update espejo21 set retirado_en = ?, datos = case when tipo in ('Client','Lead') then '{}'::jsonb else datos end where tipo = ? and retirado_en is null and visto_en < ?", ya, tipo, ya)};
        });
        if (completa) { completas.put(tipo, inicio); if (ultima == null) LOG.info("Espejo de 21Online, {}: {} registros en {} páginas, {} retirados{}", tipo, son.size(), vistas.size(), cuenta[1], forma(tipo, son.values())); }
    }
    private static String llave(String tipo) { return tipo.equals("Property") ? "ListingKey" : tipo + "Key"; }
    private static Timestamp fecha(JsonNode x) { try { return Timestamp.from(OffsetDateTime.parse(x.path("ModificationTimestamp").asString("")).toInstant()); } catch (DateTimeException e) { return null; } }
    private int vivos(String tipo) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null", Integer.class, tipo); }
    /** Cuántos traen cada campo y qué valores usa. Ningún dato de personas. */
    private String forma(String tipo, Collection<JsonNode> xs) {
        Map<String, Integer> campos = new TreeMap<>(); for (JsonNode x : xs) x.properties().forEach(p -> { if (!p.getValue().isNull() && !p.getValue().asString("x").isEmpty() && !(p.getValue().isContainer() && p.getValue().isEmpty())) campos.merge(p.getKey(), 1, Integer::sum); });
        Map<String, Object> valores = new TreeMap<>(); for (String c : VALORES.getOrDefault(tipo, List.of())) valores.put(c, xs.stream().collect(Collectors.groupingBy(x -> x.path(c).asString("-"), TreeMap::new, Collectors.counting())));
        String s = ". Campos " + campos + (valores.isEmpty() ? "" : ". Valores " + valores);
        if (tipo.equals("Property")) s += ". Con el mismo ID que las nuestras: " + jdbc.queryForObject("select count(*) from propiedad p join espejo21 e on e.tipo = 'Property' and e.llave = p.origen_id and e.retirado_en is null", Integer.class) + " de " + jdbc.queryForObject("select count(*) from propiedad where not prueba and origen_id is not null and estado = 'ACTIVA'", Integer.class) + " activas";
        if (!xs.isEmpty()) { JsonNode t = xs.iterator().next().path(tipo.equals("Member") ? "MemberPhones" : "Phones"); if (t.isArray() && !t.isEmpty()) s += ". Un teléfono trae " + t.get(0).propertyNames(); }
        return s;
    }

    /** Para Ajustes: cuántos hay de cada cosa, cuándo se leyeron y qué falta. */
    public List<Map<String, Object>> estado() {
        if (!lat.configurada()) return List.of();
        return TIPOS.stream().map(tipo -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("tipo", tipo); m.put("total", vivos(tipo)); m.put("leido", Optional.ofNullable(completas.get(tipo)).orElse(null)); m.put("falla", fallas.get(tipo)); return m; }).toList();
    }
}
