package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** El Control de asignaciones. Dirección y Oficina lo ven; solo Dirección mueve los interruptores. Nunca lo ve la cuenta de demostración. */
@RestController @RequestMapping("/api/v1/asignaciones") @PreAuthorize(AsignacionesApi.VE)
public class AsignacionesApi {
    static final String VE = "hasAnyRole('ADMIN','DIRECCION','OFICINA') and !principal.prueba", DIRIGE = "hasAnyRole('ADMIN','DIRECCION') and !principal.prueba";
    private static final String FILA = "select a.id, a.estado, a.entro_en, a.detectado_en, a.verificado_en, a.resuelto_en, a.canal, a.regla, a.certeza, a.motivo, a.detalle, a.acerto, a.clase, a.porque, a.propiedad_estado, a.revisada_por, coalesce(nullif(trim(coalesce(e.datos->>'FirstName', '') || ' ' || coalesce(e.datos->>'LastName', '')), ''), 'Sin nombre') cliente, right((telefonos21(e.datos))[1], 4) telefono, mi.datos->>'MemberFullName' inicial, ma.datos->>'MemberFullName' actual, t.nombre toca, c.nombre captador, p.clave propiedad, a.propiedad_de from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key left join espejo21 mi on mi.tipo = 'Member' and mi.llave = a.inicial_key left join espejo21 ma on ma.tipo = 'Member' and ma.llave = a.actual_key left join asesor t on t.id = a.asesor_id left join asesor c on c.id = a.captador_id left join propiedad p on p.id = a.propiedad_id ";
    private final JdbcTemplate jdbc; private final Control control; private final Supervision supervision; private final Ejecutor ejecutor; private final Entradas21 entradas; private final Datos d; private final Relaciones relaciones; private final ObjectMapper json = new ObjectMapper();
    public AsignacionesApi(JdbcTemplate jdbc, Control control, Supervision supervision, Ejecutor ejecutor, Entradas21 entradas, Datos d, Relaciones relaciones) { this.relaciones = relaciones; this.jdbc = jdbc; this.control = control; this.supervision = supervision; this.ejecutor = ejecutor; this.entradas = entradas; this.d = d; }

    /** corregibles y correctas cuentan solo lo comprobado; lo demás se informa como no determinado, nunca como error de alguien. */
    @GetMapping public Map<String, Object> ver(@RequestParam(defaultValue = "7") @Min(1) @Max(90) int dias) {
        Timestamp desde = Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(dias))); var m = new LinkedHashMap<String, Object>(); m.put("encendida", control.activo("sombra")); m.put("detenido", control.detenido()); m.put("desde", control.desde().orElse(null)); m.put("noAsigna", ejecutor.falta()); m.put("sinGuardia", supervision.sinGuardia());
        m.put("resumen", jdbc.queryForMap("select count(*) total, count(*) filter (where acerto) correctas, count(*) filter (where acerto is false) equivocadas, count(*) filter (where acerto is null) sin_determinar, count(*) filter (where estado = 'EJECUCION_NO_DISPONIBLE') por_corregir, count(*) filter (where estado in ('REQUIERE_REVISION','INFORMACION_INSUFICIENTE')) por_revisar, count(*) filter (where estado = 'RESPONSABLE_CONFIRMADO') corregidas, percentile_cont(0.5) within group (order by extract(epoch from detectado_en - entro_en) / 60)::int minutos_en_detectar, (percentile_cont(0.5) within group (order by extract(epoch from resuelto_en - detectado_en) / 60) filter (where estado = 'RESPONSABLE_CONFIRMADO'))::int minutos_en_corregir from asignacion where entro_en >= ?", desde));
        m.put("clases", jdbc.queryForList("select clase, count(*) total from asignacion where entro_en >= ? and clase is not null group by clase", desde));
        m.put("vinculos", jdbc.queryForList("select propiedad_estado estado, propiedad_de como, count(*) total from asignacion where entro_en >= ? and propiedad_estado is not null group by 1, 2 order by 3 desc", desde));
        m.put("casos", jdbc.queryForList(FILA + "where a.entro_en >= ? order by a.estado = 'EJECUCION_NO_DISPONIBLE' desc, a.entro_en desc limit 500", desde)); return m;
    }
    @GetMapping("/{id:\\d+}") public Map<String, Object> caso(@PathVariable long id) {
        var xs = jdbc.queryForList(FILA + "where a.id = ?", id); if (xs.isEmpty()) throw new IllegalArgumentException("Ese caso no existe"); var m = new LinkedHashMap<>(xs.getFirst()); String x = jdbc.queryForObject("select decision::text from asignacion where id = ?", String.class, id); m.put("decision", x == null ? null : json.readValue(x, Map.class));
        m.put("propiedades", jdbc.queryForList("select clave, que, evidencia, quien, en from asignacion_propiedad where asignacion_id = ? order by id", id)); m.put("historia", jdbc.queryForList("select tipo, texto, quien, en from asignacion_evento where asignacion_id = ? order by id", id)); situacion(m, id); return m;
    }
    /** Con qué se compara: quién lo tenía antes, quién estaba de guardia ese día (según el calendario de hoy) y qué propiedad ligó 21Online. */
    private void situacion(Map<String, Object> m, long id) {
        var e = jdbc.queryForMap("select a.lead_key, (telefonos21(e.datos))[1] tel, nullif(e.datos->>'InterestListingKey', '') propiedad_21 from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key where a.id = ?", id); m.put("propiedad_21", e.get("propiedad_21"));
        Instant entro = ((Timestamp) m.get("entro_en")).toInstant(); ZonedDateTime t = entro.atZone(Horario.ZONA); LocalDate dia = (Horario.guardias(t) ? t : Horario.abre(t)).toLocalDate();
        m.put("guardia_dia", dia); m.put("guardia", jdbc.queryForList("select distinct a.nombre from guardia g join asesor a on a.id = g.asesor_id where g.fecha = ? and not a.prueba order by 1", String.class, java.sql.Date.valueOf(dia)));
        var r = relaciones.antes((String) e.get("tel"), entro, (String) e.get("lead_key"), 365); m.put("anterior", r.miembro() == null ? null : jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ?", String.class, r.miembro()).stream().findFirst().orElse(null)); m.put("anterior_como", r.evidencia());
    }
    public record Casa(@NotBlank @Size(max = 40) String clave, @NotBlank @Size(max = 300) String evidencia) { }
    @PostMapping("/{id}/propiedad") public void propiedad(@PathVariable long id, @Valid @RequestBody Casa x, @AuthenticationPrincipal Usuario u) { supervision.corregir(id, x.clave.strip(), x.evidencia.strip(), u.nombre); d.auditar(u, "ASIGNACION_PROPIEDAD", String.valueOf(id), x.clave); }
    @PostMapping("/{id}/revisada") public void revisada(@PathVariable long id, @AuthenticationPrincipal Usuario u) { if (jdbc.update("update asignacion set revisada_por = ? where id = ?", u.nombre, id) == 0) throw new IllegalArgumentException("Ese caso no existe"); Supervision.evento(jdbc, d, id, "REVISADA", "La marcó como revisada", u.nombre); }
    @PreAuthorize(DIRIGE) @PostMapping("/{id}/asignar") public void asignar(@PathVariable long id, @AuthenticationPrincipal Usuario u) { ejecutor.ordenar(id, u.nombre); d.auditar(u, "ASIGNACION_ORDEN", String.valueOf(id), ""); }

    /** Lo que ya pasó, por medio de contacto: cuántos traen propiedad y cuántos quedaron con quien la captó. No supone lo que no está. */
    @GetMapping("/historico") public List<Map<String, Object>> historico(@RequestParam(defaultValue = "90") @Min(1) @Max(365) int dias) {
        return jdbc.queryForList("select coalesce(nullif(e.datos->>'ContactMedium', ''), 'Sin dato') medio, count(*) total, count(e.datos->>'InterestListingKey') con_propiedad, count(a.externo_id) con_captador, count(*) filter (where a.externo_id = e.datos->>'AssignedMemberKey') con_su_captador, count(*) filter (where coalesce(e.datos->>'AssignedMemberKey', '') = '') sin_asesor from espejo21 e left join propiedad p on not p.prueba and lower(regexp_replace(p.clave, '--\\d+$', '')) = lower(e.datos->>'InterestListingKey') left join asesor a on a.id = p.captador_id where e.tipo = 'Lead' and e.retirado_en is null and (e.datos->>'OriginalEntryTimestamp')::timestamptz >= ? group by 1 order by 2 desc", Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(dias))));
    }

    /** Los anuncios por los que ha escrito alguien y la propiedad que promueven, si ya se dijo. Primero los que faltan. */
    @GetMapping("/anuncios") public List<Map<String, Object>> anuncios() { return jdbc.queryForList("select z.anuncio id, max(z.anuncio_nombre) nombre, max(z.campana) campana, count(distinct z.telefono) personas, max(z.dicho_en) ultimo, p.clave propiedad, c.nombre captador, n.id is not null revisado, max(array_to_string(z.candidatas, ',')) filter (where z.origen = 'ANUNCIO' and z.confianza = 'MEDIA') parece from zernio_evento z left join anuncio n on n.id = z.anuncio left join propiedad p on p.id = n.propiedad_id left join asesor c on c.id = p.captador_id where z.anuncio is not null group by z.anuncio, p.clave, c.nombre, n.id order by n.id is not null, personas desc limit 200"); }
    public record Promueve(@NotNull @Size(max = 40) String clave) { }
    /** Clave vacía: el anuncio no es de una sola propiedad. shortcut: un anuncio guarda solo su propiedad de hoy; con fechas si llegan a reutilizar anuncios. */
    @PutMapping("/anuncios/{id}") public void anuncio(@PathVariable String id, @Valid @RequestBody Promueve x, @AuthenticationPrincipal Usuario u) {
        if (jdbc.queryForObject("select count(*) from zernio_evento where anuncio = ?", Integer.class, id) == 0) throw new IllegalArgumentException("Ese anuncio no existe"); String k = x.clave.strip();
        jdbc.update("insert into anuncio values (?, ?, ?, ?) on conflict (id) do update set propiedad_id = excluded.propiedad_id, quien = excluded.quien, en = excluded.en", id, k.isEmpty() ? null : supervision.delInventario(k).id, u.nombre, Timestamp.from(d.reloj.ahora()));
        d.auditar(u, "ASIGNACION_ANUNCIO", id, k);
    }

    /** Lo que pasó con cada solicitud para «Fuentes de leads». Sin nombre ni teléfono completo. */
    @GetMapping("/entradas") public Map<String, Object> entradas() {
        var m = new LinkedHashMap<String, Object>(); m.put("falta", entradas.falta());
        m.put("solicitudes", jdbc.queryForList("select e.id, e.estado, e.detalle, e.creada_en, e.enviada_en, e.cerrada_en, right(e.telefono, 4) telefono, p.clave propiedad from entrada21 e join propiedad p on p.id = e.propiedad_id order by e.id desc limit 100")); return m;
    }

    @PreAuthorize(DIRIGE) @GetMapping("/control") public Map<String, Object> control() { return control.ver(); }
    public record Cambio(@NotBlank @Size(max = 40) String valor, @NotBlank @Size(max = 300) String motivo) { }
    @PreAuthorize(DIRIGE) @PutMapping("/control/{clave}") public void control(@PathVariable String clave, @Valid @RequestBody Cambio x, @AuthenticationPrincipal Usuario u) { control.cambiar(clave, x.valor.strip(), x.motivo.strip(), u.nombre); d.auditar(u, "ASIGNACION_CONTROL", clave, x.valor); }

    @GetMapping("/equipo") public List<Map<String, Object>> equipo() { return jdbc.queryForList("select a.id, a.nombre, coalesce(m.datos->>'MemberStatus' = 'Active' and m.retirado_en is null, false) activo, r.participa, r.ausente_desde, r.ausente_hasta, r.motivo, r.quien, r.en from asesor a left join asesor_reparto r on r.asesor_id = a.id left join espejo21 m on m.tipo = 'Member' and m.llave = a.externo_id where not a.prueba and a.externo_id is not null order by 3 desc, a.nombre"); }
    public record Lugar(Boolean participa, LocalDate ausenteDesde, LocalDate ausenteHasta, @Size(max = 200) String motivo) { }
    @PutMapping("/equipo/{id}") public void equipo(@PathVariable long id, @Valid @RequestBody Lugar x, @AuthenticationPrincipal Usuario u) {
        if (x.ausenteHasta != null && (x.ausenteDesde == null || x.ausenteHasta.isBefore(x.ausenteDesde))) throw new IllegalArgumentException("Revisen las fechas de la ausencia"); if (jdbc.queryForObject("select count(*) from asesor where id = ? and not prueba", Integer.class, id) == 0) throw new IllegalArgumentException("Ese asesor no existe");
        jdbc.update("insert into asesor_reparto values (?, ?, ?, ?, ?, ?, ?) on conflict (asesor_id) do update set participa = excluded.participa, ausente_desde = excluded.ausente_desde, ausente_hasta = excluded.ausente_hasta, motivo = excluded.motivo, quien = excluded.quien, en = excluded.en", id, x.participa, x.ausenteDesde, x.ausenteHasta, x.motivo, u.nombre, Timestamp.from(d.reloj.ahora())); d.auditar(u, "ASIGNACION_EQUIPO", "asesor " + id, x.participa == null ? "sin decidir" : x.participa ? "participa" : "no participa");
    }
}
