package com.jlprime.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.jlprime.api.asistente.*;
import com.jlprime.api.asistente.Origen.Casa;
import com.jlprime.api.coincidencia.Coincidencias;
import com.jlprime.api.modelo.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** El inventario con lo que se sabe de cada ficha, y a quién podría servirle. */
@RestController
@RequestMapping("/api/v1")
public class Propiedades {
    private final OrigenSalvia origen; private final Coincidencias coincidencias; private final Api api; private final JdbcTemplate jdbc;
    public Propiedades(OrigenSalvia origen, Coincidencias coincidencias, Api api, JdbcTemplate jdbc) { this.origen = origen; this.coincidencias = coincidencias; this.api = api; this.jdbc = jdbc; }

    /** Vacío: la ficha no lo dice. */
    public record Vista(@JsonUnwrapped Propiedad p, BigDecimal construccion, BigDecimal terreno, Integer estacionamientos, Boolean alberca, Boolean jardin) { }
    public record Precio(BigDecimal antes, BigDecimal despues, Instant en) { }
    public record Parecida(long id, String clave, String titulo, String zona, BigDecimal precio, String moneda, String operacion, String fotoUrl, List<String> razones) { }
    /** de21: viene de 21Online; si no, se capturó en Salvia. leida: la última vez que se vio allá. registroDesde: antes de esa fecha no se conocen cambios. */
    public record Detalle(List<Precio> precios, Instant registroDesde, boolean de21, Instant leida, List<Parecida> parecidas) { }
    public record Publico(@NotNull Boolean publico) { }
    /** Si el precio se le puede decir a un cliente. 21Online ya no lo informa: lo confirma una persona. */
    @PreAuthorize(Api.MANDA) @PutMapping("/propiedades/{id}/precio") public void precio(@PathVariable Long id, @Valid @RequestBody Publico x, @AuthenticationPrincipal Usuario u) {
        if (jdbc.update("update propiedad set precio_oculto = ?, precio_oculto_de = 'PERSONA' where id = ? and prueba = ?", !x.publico, id, u.prueba) == 0) throw new IllegalArgumentException("Esa propiedad no existe"); jdbc.update("insert into auditoria(quien, accion, objeto, detalle, en) values (?, 'PRECIO_PUBLICO', ?, ?, now())", u.nombre, "propiedad " + id, x.publico ? "se puede decir" : "no se publica");
    }
    public record Revision(@NotNull @Pattern(regexp = "POR_REVISAR|REVISADA|DESCARTADA") String estado) { }

    @GetMapping("/propiedades") public List<Vista> todas(@AuthenticationPrincipal Usuario u) {
        return origen.casas(u.prueba).stream().sorted(Comparator.comparing(c -> c.p().clave)).map(c -> new Vista(c.p(), c.construccion(), c.terreno(), c.cajones(), si(c, "alberca"), si(c, "jardín"))).toList();
    }
    private static Boolean si(Casa c, String que) { return switch (Buscador.rasgo(c, que)) { case SI -> true; case NO -> false; case SIN_DATO -> null; }; }

    @GetMapping("/propiedades/{id}/detalle") public Detalle detalle(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        List<Casa> casas = origen.casas(u.prueba); Casa c = casas.stream().filter(x -> x.p().id.equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe")); Propiedad p = c.p();
        List<Precio> ps = jdbc.query("select antes, despues, en from propiedad_historia where propiedad_id = ? and clave = ? and que = 'PRECIO' order by id desc limit 20", (r, i) -> new Precio(r.getBigDecimal(1), r.getBigDecimal(2), r.getTimestamp(3).toInstant()), id, p.clave);
        Timestamp desde = u.prueba ? null : jdbc.queryForObject("select max(installed_on) from flyway_schema_history where version = '24'", Timestamp.class), leida = p.origenId == null ? null : jdbc.queryForObject("select max(visto_en) from espejo21 where tipo = 'Property' and lower(llave) = lower(regexp_replace(?, '--\\d+$', ''))", Timestamp.class, p.clave);
        return new Detalle(ps, desde == null ? null : desde.toInstant(), p.origenId != null, leida == null ? null : leida.toInstant(), Buscador.similares(casas, c, false).stream().limit(4).map(h -> { Propiedad x = h.casa().p(); return new Parecida(x.id, x.clave, x.titulo, x.zona, x.precio, x.moneda, x.operacion, x.fotoUrl, h.razones()); }).toList());
    }

    @PreAuthorize(Api.OPERA) @GetMapping("/propiedades/{id}/coincidencias") public Coincidencias.DeLaPropiedad deLaPropiedad(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { return coincidencias.deLaPropiedad(id, u.prueba, suyos(u)); }
    @PreAuthorize(Api.OPERA) @GetMapping("/leads/{id}/coincidencias") public Coincidencias.DelCliente delCliente(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { api.mio(id, u); return coincidencias.delCliente(id, u.prueba); }
    /** Para el tablero: cuántas sugerencias nadie ha revisado. */
    @PreAuthorize(Api.OPERA) @GetMapping("/coincidencias/pendientes") public Coincidencias.Pendientes pendientes(@AuthenticationPrincipal Usuario u) { return coincidencias.pendientes(u.prueba, suyos(u)); }
    @PreAuthorize(Api.OPERA) @PostMapping("/leads/{id}/coincidencias/{propiedad}") public void revisar(@PathVariable Long id, @PathVariable Long propiedad, @Valid @RequestBody Revision x, @AuthenticationPrincipal Usuario u) { api.mio(id, u); coincidencias.revisar(id, propiedad, x.estado, u.nombre, u.prueba); }
    /** Una asesora sin ficha ligada no ve los de nadie. */
    private static Long suyos(Usuario u) { return !u.rol.equals("ASESOR") ? null : u.asesorId == null ? Long.valueOf(-1) : u.asesorId; }
}
