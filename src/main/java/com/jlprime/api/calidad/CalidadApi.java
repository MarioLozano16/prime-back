package com.jlprime.api.calidad;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Calidad de datos, para Dirección y Oficina. Nunca la ve la cuenta de demostración. */
@RestController @RequestMapping("/api/v1/calidad") @PreAuthorize("hasAnyRole('ADMIN','DIRECCION','OFICINA') and !principal.prueba")
public class CalidadApi {
    private static final int HOJA = 50; private static final String ABIERTAS = "estado in ('POR_REVISAR','EN_REVISION')", FUENTE = "case when registro like 'S%' and categoria = 'PROSPECTO' or categoria = 'ASESOR' and regla <> 'ASESOR_BAJA_CON_PROSPECTOS' then 'SALVIA' else '21ONLINE' end";
    private final JdbcTemplate jdbc; private final Calidad calidad; private final Datos d;
    public CalidadApi(JdbcTemplate jdbc, Calidad calidad, Datos d) { this.jdbc = jdbc; this.calidad = calidad; this.d = d; }

    /** Lo abierto por prioridad. revision vacía: todavía no se ha revisado, que no es lo mismo que cero. */
    @GetMapping("/resumen") public Map<String, Object> resumen() {
        var m = new LinkedHashMap<>(jdbc.queryForMap("select count(*) filter (where prioridad = 'ALTA') alta, count(*) filter (where prioridad = 'MEDIA') media, count(*) filter (where prioridad = 'BAJA') baja, count(*) filter (where estado = 'EN_REVISION') en_revision from calidad_incidencia where " + ABIERTAS));
        m.put("categorias", jdbc.queryForList("select categoria, count(*) total from calidad_incidencia where " + ABIERTAS + " group by 1 order by 1")); m.put("registros", jdbc.queryForObject("select count(distinct (categoria, registro)) from calidad_incidencia where " + ABIERTAS, Long.class));
        var tipos = new TreeMap<String, Long>(); var origenes = new TreeMap<String, Long>(); jdbc.query("select causa, count(*) from calidad_incidencia where " + ABIERTAS + " group by 1", r -> { Causa c = Causa.POR_ID.get(Objects.toString(r.getString(1), "")); tipos.merge(c == null ? "DESCONOCIDO" : c.tipo(), r.getLong(2), Long::sum); origenes.merge(c == null ? "SIN_CLASIFICAR" : c.origen(), r.getLong(2), Long::sum); }); m.put("tipos", tipos); m.put("origenes", origenes);
        m.put("revision", jdbc.queryForList("select en, quien, nuevas, cerradas, sin_revisar from calidad_revision order by id desc limit 1").stream().findFirst().orElse(null)); return m;
    }
    @GetMapping public Map<String, Object> ver(@RequestParam(defaultValue = "") String categoria, @RequestParam(defaultValue = "") String prioridad, @RequestParam(defaultValue = "") String regla, @RequestParam(defaultValue = "ABIERTAS") String estado, @RequestParam(defaultValue = "") String origen, @RequestParam(defaultValue = "") String certeza, @RequestParam(defaultValue = "") String etiqueta, @RequestParam(defaultValue = "") String quien, @RequestParam(defaultValue = "") String fuente, @RequestParam(defaultValue = "") String asesora, @RequestParam(required = false) java.time.LocalDate desde, @RequestParam(required = false) java.time.LocalDate hasta, @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int pagina) {
        String donde = " from calidad_incidencia where (? = '' or categoria = ?) and (? = '' or prioridad = ?) and (? = '' or regla = ?) and (? = 'ABIERTAS' and " + ABIERTAS + " or estado = ?) and (? or causa = any(string_to_array(?, ','))) and (? = '' or ? = " + FUENTE + ") and (? = '' or asesora = ?) and (?::date is null or (desde at time zone 'America/Mexico_City')::date >= ?::date) and (?::date is null or (desde at time zone 'America/Mexico_City')::date <= ?::date)";
        String causas = Causa.TODAS.stream().filter(c -> (origen.isEmpty() || c.origen().equals(origen)) && (certeza.isEmpty() || c.certeza().equals(certeza)) && (etiqueta.isEmpty() || c.etiqueta().equals(etiqueta)) && (quien.isEmpty() || c.quien().equals(quien))).map(Causa::id).collect(java.util.stream.Collectors.joining(","));
        Object[] p = {categoria, categoria, prioridad, prioridad, regla, regla, estado, estado, (origen + certeza + etiqueta + quien).isEmpty(), causas, fuente, fuente, asesora, asesora, desde, desde, hasta, hasta};
        var filas = jdbc.queryForList("select id, regla, categoria, prioridad, registro, titulo, evidencia, ficha, estado, desde, revisada_por, revisada_en, resuelta_en, causa, comprobada_en, " + FUENTE + " fuente" + donde + " order by case prioridad when 'ALTA' then 0 when 'MEDIA' then 1 else 2 end, desde desc, id limit " + HOJA + " offset " + pagina * HOJA, p);
        for (var f : filas) { Regla r = Regla.POR_ID.get(f.get("regla")); f.put("que", r == null ? "Revisión anterior" : r.titulo()); f.put("explicacion", r == null ? "" : r.explicacion()); f.put("accion", r == null ? "" : r.accion()); Causa c = Causa.POR_ID.get(Objects.toString(f.get("causa"), "")); if (c != null) { f.put("origen", c.origen()); f.put("certeza", c.certeza()); f.put("etiqueta", c.etiqueta()); f.put("quien", c.quien()); f.put("porque", c.porque()); f.put("legitimo", c.legitimo()); f.put("donde", c.donde()); } }
        return Map.of("asesoras", jdbc.queryForList("select c.asesora llave, coalesce(max(m.datos->>'MemberFullName'), 'Alguien que ya no aparece') nombre, count(*) total from calidad_incidencia c left join espejo21 m on m.tipo = 'Member' and m.llave = c.asesora where c." + ABIERTAS + " and c.asesora is not null group by 1 order by 2"), "total", jdbc.queryForObject("select count(*)" + donde, Long.class, p), "hoja", HOJA, "filas", filas, "reglas", jdbc.queryForList("select regla, categoria, count(*) total from calidad_incidencia where " + ABIERTAS + " group by 1, 2 order by 3 desc, 1").stream().peek(x -> x.put("que", Regla.POR_ID.containsKey(x.get("regla")) ? Regla.POR_ID.get(x.get("regla")).titulo() : "Revisión anterior")).toList());
    }
    /** Lo que dice 21Online junto a lo que guarda Salvia, dato por dato. igual vacío: solo existe en un lado. */
    @GetMapping("/{id:\\d+}/comparar") public Map<String, Object> comparar(@PathVariable long id) {
        var i = jdbc.queryForList("select categoria, registro, ficha from calidad_incidencia where id = ?", id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Esa incidencia no existe")); String tipo = switch ((String) i.get("categoria")) { case "CLIENTE" -> "Client"; case "PROSPECTO" -> "Lead"; case "PROPIEDAD" -> "Property"; default -> "Member"; };
        String persona = "(select m.datos->>'MemberFullName' from espejo21 m where m.tipo = 'Member' and m.llave = e.datos->>'%s')";
        String allaSql = switch (tipo) { case "Client" -> persona.formatted("PrimaryMemberKey") + " \"Asesora\", (select string_agg(coalesce(m.datos->>'MemberFullName', 'Alguien que ya no aparece') || case when m.datos->>'MemberStatus' = 'Active' then '' else ' (ya no está)' end, ', ' order by k.v) from jsonb_array_elements_text(case when jsonb_typeof(e.datos->'AssignedMemberKeys') = 'array' then e.datos->'AssignedMemberKeys' else '[]' end) k(v) left join espejo21 m on m.tipo = 'Member' and m.llave = k.v) \"Todas sus asesoras\"";
            case "Lead" -> persona.formatted("AssignedMemberKey") + " \"Asesora\", e.datos->>'InterestListingKey' \"Propiedad\", e.datos->>'ContactMedium' \"Medio\", e.datos->>'Stage' \"Etapa en 21Online\"";
            case "Property" -> "to_char((e.datos->>'ListPrice')::numeric, 'FM999,999,999,990') \"Precio\", e.datos->>'ListPriceCurrency' \"Moneda\", case when e.datos->>'StandardStatus' = 'Active' then 'Disponible' else 'No disponible' end \"Estado\", e.datos->>'ListAgentFullName' \"Captadora\"";
            default -> "e.datos->>'MemberFullName' \"Nombre\", case when e.datos->>'MemberStatus' = 'Active' then 'Sí' else 'No' end \"Activa\""; };
        String aquiSql = switch (tipo) { case "Lead" -> "a.nombre \"Asesora\", regexp_replace(p.clave, '--\\d+$', '') \"Propiedad\", l.etapa \"Etapa en Salvia\" from lead l left join asesor a on a.id = l.asesor_id left join propiedad p on p.id = l.propiedad_id where l.id = ?";
            case "Property" -> "to_char(p.precio, 'FM999,999,999,990') \"Precio\", p.moneda \"Moneda\", case when p.estado = 'ACTIVA' then 'Disponible' else 'No disponible' end \"Estado\", a.nombre \"Captadora\" from propiedad p left join asesor a on a.id = p.captador_id where p.id = ?";
            case "Member" -> "a.nombre \"Nombre\", case r.participa when true then 'Sí' when false then 'No' else 'Sin decidir' end \"Participa en el reparto\" from asesor a left join asesor_reparto r on r.asesor_id = a.id where a.id = ?"; default -> null; };
        Object llave = tipo.equals("Member") && i.get("ficha") != null ? jdbc.queryForList("select externo_id from asesor where id = ?", String.class, i.get("ficha")).stream().findFirst().orElse(null) : ((String) i.get("registro")).replaceAll("--\\d+$", "");
        var alla = jdbc.queryForList("select " + allaSql + " from espejo21 e where e.tipo = ? and e.llave = ?", tipo, llave).stream().findFirst().orElse(Map.of()); var aqui = aquiSql == null || i.get("ficha") == null ? Map.<String, Object>of() : jdbc.queryForList("select " + aquiSql, i.get("ficha")).stream().findFirst().orElse(Map.of());
        var datos = new LinkedHashSet<>(alla.keySet()); datos.addAll(aqui.keySet()); var filas = new ArrayList<Map<String, Object>>();
        for (String k : datos) { Object x = alla.get(k), y = aqui.get(k); var f = new LinkedHashMap<String, Object>(); f.put("dato", k); f.put("alla", x); f.put("aqui", y); f.put("igual", !alla.containsKey(k) || !aqui.containsKey(k) ? null : Objects.toString(x, "").equalsIgnoreCase(Objects.toString(y, ""))); filas.add(f); }
        var m = new LinkedHashMap<String, Object>(); m.put("filas", filas); m.put("leido", jdbc.queryForList("select bien_en from espejo21_estado where tipo = ?", tipo).stream().findFirst().map(x -> x.get("bien_en")).orElse(null)); return m;
    }
    @GetMapping("/{id:\\d+}/historia") public List<Map<String, Object>> historia(@PathVariable long id) { return jdbc.queryForList("select antes, despues, nota, quien, en from calidad_cambio where incidencia_id = ? order by id", id); }
    public record Cambio(@NotNull @Pattern(regexp = "POR_REVISAR|EN_REVISION|RESUELTA|NO_ES_PROBLEMA") String estado, @Size(max = 300) String nota) { }
    /** Solo cambia el seguimiento; el dato se corrige donde vive. Si se marca resuelta y sigue igual, la próxima revisión la abre otra vez. */
    @Transactional @PutMapping("/{id:\\d+}") public void cambiar(@PathVariable long id, @Valid @RequestBody Cambio x, @AuthenticationPrincipal Usuario u) {
        String nota = x.nota == null || x.nota.isBlank() ? null : x.nota.strip(); if (x.estado.equals("NO_ES_PROBLEMA") && nota == null) throw new IllegalArgumentException("Escribe por qué no es un problema");
        String antes = jdbc.queryForList("select estado from calidad_incidencia where id = ? for update", String.class, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Esa incidencia no existe")); if (antes.equals(x.estado)) return;
        Timestamp ya = Timestamp.from(d.reloj.ahora()); precio(id, x.estado, u, ya); jdbc.update("update calidad_incidencia set estado = ?, revisada_por = ?, revisada_en = ?, resuelta_en = ? where id = ?", x.estado, u.nombre, ya, x.estado.equals("RESUELTA") ? ya : null, id);
        jdbc.update("insert into calidad_cambio(incidencia_id, antes, despues, nota, quien, en) values (?, ?, ?, ?, ?, ?)", id, antes, x.estado, nota, u.nombre, ya); d.auditar(u, "CALIDAD", "incidencia " + id, x.estado);
    }
    /** Decir que un precio arriba del tope «no es problema» es confirmarlo: entra al inventario en la siguiente lectura, con ese precio y ningún otro. Quitarlo retira la confirmación. */
    private void precio(long id, String estado, Usuario u, Timestamp ya) {
        String llave = jdbc.queryForList("select registro from calidad_incidencia where id = ? and causa = 'PRECIO_SOBRE_EL_TOPE'", String.class, id).stream().findFirst().orElse(null); if (llave == null) return;
        boolean si = estado.equals("NO_ES_PROBLEMA"); if (si && !List.of("ADMIN", "DIRECCION").contains(u.rol)) throw new IllegalArgumentException("Este precio lo confirma Dirección");
        jdbc.update("delete from precio_confirmado where llave = ?", llave);
        if (si && jdbc.update("insert into precio_confirmado(llave, precio, quien, en) select llave, (datos->>'ListPrice')::numeric, ?, ? from espejo21 where tipo = 'Property' and llave = ? and retirado_en is null and jsonb_typeof(datos->'ListPrice') = 'number'", u.nombre, ya, llave) == 0) throw new IllegalArgumentException("Esa propiedad ya no está en 21Online");
    }
    @PostMapping("/revisar") public Map<String, Object> revisar(@AuthenticationPrincipal Usuario u) { calidad.revisar(u.nombre); return resumen(); }
}
