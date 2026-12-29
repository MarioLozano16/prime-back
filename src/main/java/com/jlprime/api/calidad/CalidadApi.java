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
    private static final int HOJA = 50; private static final String ABIERTAS = "estado in ('POR_REVISAR','EN_REVISION')";
    private final JdbcTemplate jdbc; private final Calidad calidad; private final Datos d;
    public CalidadApi(JdbcTemplate jdbc, Calidad calidad, Datos d) { this.jdbc = jdbc; this.calidad = calidad; this.d = d; }

    /** Lo abierto por prioridad. revision vacía: todavía no se ha revisado, que no es lo mismo que cero. */
    @GetMapping("/resumen") public Map<String, Object> resumen() {
        var m = new LinkedHashMap<>(jdbc.queryForMap("select count(*) filter (where prioridad = 'ALTA') alta, count(*) filter (where prioridad = 'MEDIA') media, count(*) filter (where prioridad = 'BAJA') baja, count(*) filter (where estado = 'EN_REVISION') en_revision from calidad_incidencia where " + ABIERTAS));
        m.put("categorias", jdbc.queryForList("select categoria, count(*) total from calidad_incidencia where " + ABIERTAS + " group by 1 order by 1")); m.put("revision", jdbc.queryForList("select en, quien, nuevas, cerradas, sin_revisar from calidad_revision order by id desc limit 1").stream().findFirst().orElse(null)); return m;
    }
    @GetMapping public Map<String, Object> ver(@RequestParam(defaultValue = "") String categoria, @RequestParam(defaultValue = "") String prioridad, @RequestParam(defaultValue = "") String regla, @RequestParam(defaultValue = "ABIERTAS") String estado, @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int pagina) {
        String donde = " from calidad_incidencia where (? = '' or categoria = ?) and (? = '' or prioridad = ?) and (? = '' or regla = ?) and (? = 'ABIERTAS' and " + ABIERTAS + " or estado = ?)"; Object[] p = {categoria, categoria, prioridad, prioridad, regla, regla, estado, estado};
        var filas = jdbc.queryForList("select id, regla, categoria, prioridad, registro, titulo, evidencia, ficha, estado, desde, revisada_por, revisada_en, resuelta_en" + donde + " order by case prioridad when 'ALTA' then 0 when 'MEDIA' then 1 else 2 end, desde desc, id limit " + HOJA + " offset " + pagina * HOJA, p);
        for (var f : filas) { Regla r = Regla.POR_ID.get(f.get("regla")); f.put("que", r == null ? "Revisión anterior" : r.titulo()); f.put("explicacion", r == null ? "" : r.explicacion()); f.put("accion", r == null ? "" : r.accion()); }
        return Map.of("total", jdbc.queryForObject("select count(*)" + donde, Long.class, p), "hoja", HOJA, "filas", filas, "reglas", jdbc.queryForList("select regla, categoria, count(*) total from calidad_incidencia where " + ABIERTAS + " group by 1, 2 order by 3 desc, 1").stream().peek(x -> x.put("que", Regla.POR_ID.containsKey(x.get("regla")) ? Regla.POR_ID.get(x.get("regla")).titulo() : "Revisión anterior")).toList());
    }
    @GetMapping("/{id:\\d+}/historia") public List<Map<String, Object>> historia(@PathVariable long id) { return jdbc.queryForList("select antes, despues, nota, quien, en from calidad_cambio where incidencia_id = ? order by id", id); }
    public record Cambio(@NotNull @Pattern(regexp = "POR_REVISAR|EN_REVISION|RESUELTA|NO_ES_PROBLEMA") String estado, @Size(max = 300) String nota) { }
    /** Solo cambia el seguimiento; el dato se corrige donde vive. Si se marca resuelta y sigue igual, la próxima revisión la abre otra vez. */
    @Transactional @PutMapping("/{id:\\d+}") public void cambiar(@PathVariable long id, @Valid @RequestBody Cambio x, @AuthenticationPrincipal Usuario u) {
        String nota = x.nota == null || x.nota.isBlank() ? null : x.nota.strip(); if (x.estado.equals("NO_ES_PROBLEMA") && nota == null) throw new IllegalArgumentException("Escribe por qué no es un problema");
        String antes = jdbc.queryForList("select estado from calidad_incidencia where id = ? for update", String.class, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Esa incidencia no existe")); if (antes.equals(x.estado)) return;
        Timestamp ya = Timestamp.from(d.reloj.ahora()); jdbc.update("update calidad_incidencia set estado = ?, revisada_por = ?, revisada_en = ?, resuelta_en = ? where id = ?", x.estado, u.nombre, ya, x.estado.equals("RESUELTA") ? ya : null, id);
        jdbc.update("insert into calidad_cambio(incidencia_id, antes, despues, nota, quien, en) values (?, ?, ?, ?, ?, ?)", id, antes, x.estado, nota, u.nombre, ya); d.auditar(u, "CALIDAD", "incidencia " + id, x.estado);
    }
    @PostMapping("/revisar") public Map<String, Object> revisar(@AuthenticationPrincipal Usuario u) { calidad.revisar(u.nombre); return resumen(); }
}
