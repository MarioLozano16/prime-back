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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** El Control de asignaciones. Dirección y Oficina lo ven; solo Dirección mueve los interruptores. Nunca lo ve la cuenta de demostración. */
@RestController @RequestMapping("/api/v1/asignaciones") @PreAuthorize(AsignacionesApi.VE)
public class AsignacionesApi {
    static final String VE = "hasAnyRole('ADMIN','DIRECCION','OFICINA') and !principal.prueba", DIRIGE = "hasAnyRole('ADMIN','DIRECCION') and !principal.prueba";
    private static final String FILA = "select a.id, a.estado, a.entro_en, a.detectado_en, a.verificado_en, a.resuelto_en, a.canal, a.regla, a.certeza, a.motivo, a.detalle, a.acerto, a.justo, a.acerto_original, a.clase, a.porque, a.propiedad_estado, a.revisada_por, a.categoria, array_to_string(a.motivos, ',') motivos, (select v.que from asignacion_revision v where v.asignacion_id = a.id and v.que <> 'OBSERVACION' order by v.id desc limit 1) revision, coalesce(nullif(trim(coalesce(e.datos->>'FirstName', '') || ' ' || coalesce(e.datos->>'LastName', '')), ''), 'Sin nombre') cliente, right((telefonos21(e.datos))[1], 4) telefono, mi.datos->>'MemberFullName' inicial, ma.datos->>'MemberFullName' actual, t.nombre toca, c.nombre captador, p.clave propiedad, a.propiedad_de from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key left join espejo21 mi on mi.tipo = 'Member' and mi.llave = a.inicial_key left join espejo21 ma on ma.tipo = 'Member' and ma.llave = a.actual_key left join asesor t on t.id = a.asesor_id left join asesor c on c.id = a.captador_id left join propiedad p on p.id = a.propiedad_id ";
    private final JdbcTemplate jdbc; private final Control control; private final Supervision supervision; private final Ejecutor ejecutor; private final Entradas21 entradas; private final Datos d; private final Relaciones relaciones; private final Campana campana; private final Robot robot; private final ObjectMapper json = new ObjectMapper();
    public AsignacionesApi(JdbcTemplate jdbc, Control control, Supervision supervision, Ejecutor ejecutor, Entradas21 entradas, Datos d, Relaciones relaciones, Campana campana, Robot robot) { this.robot = robot; this.campana = campana; this.relaciones = relaciones; this.jdbc = jdbc; this.control = control; this.supervision = supervision; this.ejecutor = ejecutor; this.entradas = entradas; this.d = d; }

    /** corregibles y correctas cuentan solo lo comprobado; lo demás se informa como no determinado, nunca como error de alguien. */
    @GetMapping public Map<String, Object> ver(@RequestParam(defaultValue = "7") @Min(1) @Max(90) int dias) {
        Timestamp desde = Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(dias))); var m = new LinkedHashMap<String, Object>(); m.put("encendida", control.activo("sombra")); m.put("detenido", control.detenido()); m.put("desde", control.desde().orElse(null)); m.put("noAsigna", ejecutor.falta()); m.put("sinGuardia", supervision.sinGuardia());
        m.put("resumen", jdbc.queryForMap("select count(*) total, count(*) filter (where acerto) correctas, count(*) filter (where acerto is false) equivocadas, count(*) filter (where acerto is null) sin_determinar, count(*) filter (where estado = 'EJECUCION_NO_DISPONIBLE') por_corregir, count(*) filter (where estado in ('REQUIERE_REVISION','INFORMACION_INSUFICIENTE')) por_revisar, count(*) filter (where estado = 'RESPONSABLE_CONFIRMADO') corregidas, count(asesor_id) recomendadas, count(*) filter (where toca_key = actual_key and estado <> 'CANCELADO') confirmadas, count(*) filter (where estado in ('CAMBIO_RESPONSABLE_DETECTADO','CAMBIO_MANUAL_CONFIRMADO')) cambiadas, count(*) filter (where estado = 'CANCELADO') canceladas, count(*) filter (where acerto and not justo) sin_turno, percentile_cont(0.5) within group (order by extract(epoch from detectado_en - entro_en) / 60)::int minutos_en_detectar, (percentile_cont(0.5) within group (order by extract(epoch from resuelto_en - detectado_en) / 60) filter (where estado = 'RESPONSABLE_CONFIRMADO'))::int minutos_en_corregir from asignacion where entro_en >= ?", desde));
        m.put("clases", jdbc.queryForList("select clase, count(*) total from asignacion where entro_en >= ? and clase is not null group by clase", desde));
        m.put("vinculos", jdbc.queryForList("select propiedad_estado estado, propiedad_de como, count(*) total from asignacion where entro_en >= ? and propiedad_estado is not null group by 1, 2 order by 3 desc", desde));
        m.put("casos", jdbc.queryForList(FILA + "where a.entro_en >= ? order by a.estado = 'EJECUCION_NO_DISPONIBLE' desc, a.entro_en desc limit 500", desde)); return m;
    }
    @GetMapping("/{id:\\d+}") public Map<String, Object> caso(@PathVariable long id) {
        var xs = jdbc.queryForList(FILA + "where a.id = ?", id); if (xs.isEmpty()) throw new IllegalArgumentException("Ese caso no existe"); var m = new LinkedHashMap<>(xs.getFirst()); String x = jdbc.queryForObject("select decision::text from asignacion where id = ?", String.class, id); m.put("decision", x == null ? null : json.readValue(x, Map.class));
        m.put("propiedades", jdbc.queryForList("select clave, que, evidencia, quien, en from asignacion_propiedad where asignacion_id = ? order by id", id)); m.put("historia", jdbc.queryForList("select tipo, texto, quien, en from asignacion_evento where asignacion_id = ? order by id", id)); m.put("revisiones", jdbc.queryForList("select que, nota, quien, en from asignacion_revision where asignacion_id = ? order by id", id)); m.put("lead_key", jdbc.queryForObject("select lead_key from asignacion where id = ?", String.class, id)); m.put("noAsigna", ejecutor.falta()); situacion(m, id); return m;
    }
    /** Con qué se compara: quién lo tenía antes, quién estaba de guardia ese día (según el calendario de hoy) y qué propiedad ligó 21Online. */
    private void situacion(Map<String, Object> m, long id) {
        var e = jdbc.queryForMap("select a.lead_key, (telefonos21(e.datos))[1] tel, nullif(e.datos->>'InterestListingKey', '') propiedad_21 from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key where a.id = ?", id); m.put("propiedad_21", e.get("propiedad_21"));
        Instant entro = ((Timestamp) m.get("entro_en")).toInstant(); ZonedDateTime t = entro.atZone(Horario.ZONA); LocalDate dia = (Horario.guardias(t) ? t : Horario.abre(t)).toLocalDate();
        m.put("guardia_dia", dia); m.put("guardia", jdbc.queryForList("select distinct a.nombre from guardia g join asesor a on a.id = g.asesor_id where g.fecha = ? and not a.prueba order by 1", String.class, java.sql.Date.valueOf(dia)));
        var r = relaciones.antes(jdbc.queryForList("select unnest(identidades21(datos)) from espejo21 where tipo = 'Lead' and llave = ?", String.class, e.get("lead_key")), entro, (String) e.get("lead_key"), d.diasDeCartera(entro)); m.put("anterior", r.miembro() == null ? null : jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ?", String.class, r.miembro()).stream().findFirst().orElse(null)); m.put("anterior_como", r.evidencia());
    }
    public record Casa(@NotBlank @Size(max = 40) String clave, @NotBlank @Size(max = 300) String evidencia) { }
    @PostMapping("/{id}/propiedad") public void propiedad(@PathVariable long id, @Valid @RequestBody Casa x, @AuthenticationPrincipal Usuario u) { supervision.corregir(id, x.clave.strip(), x.evidencia.strip(), u.nombre); d.auditar(u, "ASIGNACION_PROPIEDAD", String.valueOf(id), x.clave); }
    @PostMapping("/{id}/revisada") public void revisada(@PathVariable long id, @AuthenticationPrincipal Usuario u) { if (jdbc.update("update asignacion set revisada_por = ? where id = ?", u.nombre, id) == 0) throw new IllegalArgumentException("Ese caso no existe"); Supervision.evento(jdbc, d, id, "REVISADA", "La marcó como revisada", u.nombre); }
    public record Revision(@NotNull @Pattern(regexp = "REVISADA|CORRECTA|INCIDENCIA|EXCEPCION|FALTAN_DATOS|OBSERVACION|FALSO_POSITIVO|RESUELTA") String que, @Size(max = 500) String nota) { }
    /** Lo que concluye una persona. Solo se guarda en Salvia y no borra lo que dijo la supervisión. */
    @Transactional @PostMapping("/{id:\\d+}/revision") public void revision(@PathVariable long id, @Valid @RequestBody Revision x, @AuthenticationPrincipal Usuario u) {
        String nota = x.nota == null || x.nota.isBlank() ? null : x.nota.strip(); if (nota == null && List.of("OBSERVACION", "EXCEPCION").contains(x.que)) throw new IllegalArgumentException("Escriban la nota");
        if (jdbc.update("insert into asignacion_revision(asignacion_id, que, nota, categoria, quien, en) select id, ?, ?, categoria, ?, ? from asignacion where id = ?", x.que, nota, u.nombre, Timestamp.from(d.reloj.ahora()), id) == 0) throw new IllegalArgumentException("Ese caso no existe");
        if (!x.que.equals("OBSERVACION")) jdbc.update("update asignacion set revisada_por = ? where id = ?", u.nombre, id); d.auditar(u, "SUPERVISION_REVISION", String.valueOf(id), x.que);
    }
    @PostMapping("/{id:\\d+}/reevaluar") public void reevaluar(@PathVariable long id) { supervision.evaluar(jdbc.queryForList("select lead_key from asignacion where id = ?", String.class, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Ese caso no existe"))); }

    @GetMapping("/supervision") public Map<String, Object> supervision() { return campana.ver(); }
    @GetMapping("/supervision/informes/{corte}") public Map<?, ?> informe(@PathVariable String corte) { return campana.corte(corte); }
    public record Inicio(@NotNull Instant configuradaEn, @NotBlank @Size(max = 600) String configuracion) { }
    @PreAuthorize(DIRIGE) @PostMapping("/supervision/iniciar") public void iniciar(@Valid @RequestBody Inicio x, @AuthenticationPrincipal Usuario u) { campana.iniciar(x.configuradaEn, x.configuracion.strip(), u); }
    @PreAuthorize(DIRIGE) @PostMapping("/{id}/asignar") public void asignar(@PathVariable long id, @AuthenticationPrincipal Usuario u) { ejecutor.ordenar(id, u.nombre); d.auditar(u, "ASIGNACION_ORDEN", String.valueOf(id), ""); }

    /** Lo que ya pasó, por medio de contacto: cuántos traen propiedad y cuántos quedaron con quien la captó. No supone lo que no está. */
    @GetMapping("/historico") public List<Map<String, Object>> historico(@RequestParam(defaultValue = "90") @Min(1) @Max(365) int dias) {
        return jdbc.queryForList("select coalesce(nullif(e.datos->>'ContactMedium', ''), 'Sin dato') medio, count(*) total, count(e.datos->>'InterestListingKey') con_propiedad, count(a.externo_id) con_captador, count(*) filter (where a.externo_id = e.datos->>'AssignedMemberKey') con_su_captador, count(*) filter (where coalesce(e.datos->>'AssignedMemberKey', '') = '') sin_asesor from espejo21 e left join propiedad p on not p.prueba and lower(regexp_replace(p.clave, '--\\d+$', '')) = lower(e.datos->>'InterestListingKey') left join asesor a on a.id = p.captador_id where e.tipo = 'Lead' and e.retirado_en is null and (e.datos->>'OriginalEntryTimestamp')::timestamptz >= ? group by 1 order by 2 desc", Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(dias))));
    }

    /** Los anuncios por los que ha escrito alguien y lo que promueven, si ya se dijo. Primero los que faltan. sin_uso: en dos meses nadie escribió por él. */
    @GetMapping("/anuncios") public List<Map<String, Object>> anuncios() {
        return jdbc.queryForList("select z.*, coalesce(n.plataforma, z.vino) plataforma, p.clave propiedad, c.nombre captador, n.id is not null revisado, n.desde, n.hasta, n.id is not null and z.ultimo < ? sin_uso, coalesce(n.hasta < ?, false) vencido, (select string_agg(q.clave, ',' order by q.clave) from anuncio_propiedad x join propiedad q on q.id = x.propiedad_id where x.anuncio_id = n.id) varias, (select string_agg(q.clave, ',' order by q.clave) from propiedad q where q.estado <> 'ACTIVA' and (q.id = n.propiedad_id or q.id in (select x.propiedad_id from anuncio_propiedad x where x.anuncio_id = n.id))) retiradas "
            + "from (select anuncio id, max(anuncio_nombre) nombre, max(campana) campana, max(plataforma) vino, count(distinct telefono) personas, max(dicho_en) ultimo, max(array_to_string(candidatas, ',')) filter (where origen = 'ANUNCIO' and confianza = 'MEDIA') parece from zernio_evento where anuncio is not null group by anuncio) z left join anuncio n on n.id = z.id left join propiedad p on p.id = n.propiedad_id left join asesor c on c.id = p.captador_id order by n.id is not null, z.personas desc, z.id limit 200",
            Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(60))), java.sql.Date.valueOf(d.reloj.mx().toLocalDate()));
    }
    public record Promueve(@Size(max = 40) String clave, @Size(max = 20) List<@NotBlank @Size(max = 40) String> claves, @Size(max = 40) String plataforma, LocalDate desde, LocalDate hasta) { }
    /** Ninguna o varias claves: el anuncio no dice cuál le interesa a quien escribe. shortcut: un anuncio guarda un solo periodo; con historial si llegan a reutilizarlos. */
    @Transactional @PutMapping("/anuncios/{id}") public void anuncio(@PathVariable String id, @Valid @RequestBody Promueve x, @AuthenticationPrincipal Usuario u) {
        if (jdbc.queryForObject("select count(*) from zernio_evento where anuncio = ?", Integer.class, id) == 0) throw new IllegalArgumentException("Ese anuncio no existe"); if (x.clave == null && x.claves == null) throw new IllegalArgumentException("Digan qué propiedades promueve");
        if (x.desde != null && x.hasta != null && x.hasta.isBefore(x.desde)) throw new IllegalArgumentException("Revisen las fechas del anuncio");
        List<Long> casas = (x.claves != null ? x.claves : List.of(x.clave)).stream().map(String::strip).filter(k -> !k.isEmpty()).map(k -> supervision.delInventario(k).id).distinct().toList(); String de = x.plataforma == null || x.plataforma.isBlank() ? null : x.plataforma.strip();
        jdbc.update("insert into anuncio(id, propiedad_id, quien, en, plataforma, desde, hasta) values (?, ?, ?, ?, ?, ?, ?) on conflict (id) do update set propiedad_id = excluded.propiedad_id, quien = excluded.quien, en = excluded.en, plataforma = excluded.plataforma, desde = excluded.desde, hasta = excluded.hasta", id, casas.size() == 1 ? casas.getFirst() : null, u.nombre, Timestamp.from(d.reloj.ahora()), de, x.desde, x.hasta);
        jdbc.update("delete from anuncio_propiedad where anuncio_id = ?", id); if (casas.size() > 1) for (Long c : casas) jdbc.update("insert into anuncio_propiedad values (?, ?)", id, c);
        d.auditar(u, "ASIGNACION_ANUNCIO", id, x.claves != null ? String.join(", ", x.claves) : x.clave.strip());
    }
    /** Qué propiedades mueven gente. personas: quienes escribieron por un anuncio suyo o la pidieron, cada una una vez. Los anuncios de varias no cuentan para ninguna. */
    @GetMapping("/anuncios/demanda") public List<Map<String, Object>> demanda(@RequestParam(defaultValue = "90") @Min(1) @Max(365) int dias) {
        Timestamp desde = Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(dias)));
        return jdbc.queryForList("with casa as (select id, lower(regexp_replace(clave, '--\\d+$', '')) k from propiedad where not prueba), z as (select coalesce(c.id, n.propiedad_id) casa, z.telefono, z.anuncio from zernio_evento z left join anuncio n on n.id = z.anuncio" + Supervision.VALE + "left join casa c on c.k = lower(regexp_replace(z.clave, '--\\d+$', '')) where z.dicho_en >= ? and z.telefono is not null), "
            + "g as (select casa, count(distinct telefono) personas, count(distinct telefono) filter (where anuncio is not null) por_anuncio, count(distinct anuncio) anuncios from z where casa is not null group by casa), l as (select c.id casa, count(*) prospectos from espejo21 e join casa c on c.k = lower(e.datos->>'InterestListingKey') where e.tipo = 'Lead' and e.retirado_en is null and (e.datos->>'OriginalEntryTimestamp')::timestamptz >= ? group by c.id) "
            + "select p.clave, p.titulo, p.estado, coalesce(g.personas, 0) personas, coalesce(g.por_anuncio, 0) por_anuncio, coalesce(g.anuncios, 0) anuncios, coalesce(l.prospectos, 0) prospectos from propiedad p left join g on g.casa = p.id left join l on l.casa = p.id where g.casa is not null or l.casa is not null order by coalesce(g.personas, 0) + coalesce(l.prospectos, 0) desc, p.clave limit 50", desde, desde);
    }

    /** Lo que pasó con cada solicitud para «Fuentes de leads». Sin nombre ni teléfono completo. */
    @GetMapping("/entradas") public Map<String, Object> entradas() {
        var m = new LinkedHashMap<String, Object>(); m.put("falta", entradas.falta());
        m.put("solicitudes", jdbc.queryForList("select e.id, e.estado, e.detalle, e.creada_en, e.enviada_en, e.cerrada_en, right(e.telefono, 4) telefono, p.clave propiedad from entrada21 e join propiedad p on p.id = e.propiedad_id order by e.id desc limit 100")); return m;
    }

    @org.springframework.beans.factory.annotation.Autowired private Operaciones operaciones; @org.springframework.beans.factory.annotation.Autowired private Guardias21 guardias21; @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.c21.Calendario21 calendario21;
    public record Operacion(@NotNull Operaciones.Tipo tipo, @NotBlank @Size(max = 100) String objeto, @NotNull @Size(max = 8) Map<String, String> datos) { }
    /** Sin permiso escrito queda como simulación: lo dice la respuesta. */
    @PreAuthorize(DIRIGE) @PostMapping("/robot/operaciones") public Map<String, String> operar(@Valid @RequestBody Operacion x, @AuthenticationPrincipal Usuario u) { String e = operaciones.pedir(x.tipo, x.objeto.strip(), x.datos, u.nombre); d.auditar(u, "ROBOT_OPERACION", x.tipo.name(), e); return Map.of("estado", e); }
    public record Permitidas(@NotNull Set<@Pattern(regexp = "TURNO|TRANSFERIR|ETAPA|CITA_CREAR|CITA_MOVER|CITA_CANCELAR|LEER_GUARDIAS") String> operaciones, @NotBlank @Size(max = 300) String motivo) { }
    @PreAuthorize(DIRIGE) @PutMapping("/robot/operaciones") public void permitir(@Valid @RequestBody Permitidas x, @AuthenticationPrincipal Usuario u) { control.operaciones(x.operaciones, x.motivo.strip(), u.nombre); d.auditar(u, "ROBOT_OPERACIONES", "21Online", String.join(",", x.operaciones)); }
    @PreAuthorize(DIRIGE) @PostMapping("/robot/guardias/{mes}") public Map<String, Object> cargarGuardias(@PathVariable YearMonth mes, @AuthenticationPrincipal Usuario u) { return guardias21.cargar(mes, u); }
    @GetMapping("/disponibilidad") public List<Map<String, Object>> disponibilidad(@RequestParam LocalDate dia) { return calendario21.disponibilidad(dia); }
    public record Enlace(@Size(max = 1000) String url) { }
    @PreAuthorize(DIRIGE) @PutMapping("/calendarios/{asesor}") public void calendario(@PathVariable long asesor, @Valid @RequestBody Enlace x, @AuthenticationPrincipal Usuario u) { calendario21.guardar(asesor, x.url, u); }
    /** Hora de Cuernavaca. Sin «hasta», dura hasta que se marque el regreso. */
    public record Pausa(@NotNull Long asesorId, @NotNull LocalDateTime desde, LocalDateTime hasta, @NotBlank @Size(max = 200) String motivo) { }
    @Transactional @PostMapping("/pausas") public void pausar(@Valid @RequestBody Pausa x, @AuthenticationPrincipal Usuario u) {
        if (x.hasta != null && !x.hasta.isAfter(x.desde)) throw new IllegalArgumentException("El regreso debe ser después de la salida"); if (jdbc.queryForObject("select count(*) from asesor where id = ? and not prueba", Integer.class, x.asesorId) == 0) throw new IllegalArgumentException("Ese asesor no existe"); d.cerrojo();
        Timestamp a = Timestamp.from(x.desde.atZone(Horario.ZONA).toInstant()), b = x.hasta == null ? null : Timestamp.from(x.hasta.atZone(Horario.ZONA).toInstant());
        if (jdbc.queryForObject("select exists(select 1 from asesor_pausa where asesor_id = ? and desde < coalesce(?::timestamptz, 'infinity') and coalesce(hasta, 'infinity') > ?)", Boolean.class, x.asesorId, b, a)) throw new IllegalArgumentException("Ya tiene un descanso anotado en ese rato");
        jdbc.update("insert into asesor_pausa(asesor_id, desde, hasta, motivo, quien, en) values (?, ?, ?, ?, ?, ?)", x.asesorId, a, b, x.motivo.strip(), u.nombre, Timestamp.from(d.reloj.ahora())); d.auditar(u, "DESCANSO", "asesor " + x.asesorId, x.desde + " a " + (x.hasta == null ? "su regreso" : x.hasta));
    }
    /** Ya regresó. Si todavía no empezaba, se borra. */
    @Transactional @DeleteMapping("/pausas/{id}") public void regresa(@PathVariable long id, @AuthenticationPrincipal Usuario u) {
        Timestamp ya = Timestamp.from(d.reloj.ahora()); if (jdbc.update("delete from asesor_pausa where id = ? and desde >= ?", id, ya) + jdbc.update("update asesor_pausa set hasta = ? where id = ? and desde < ? and coalesce(hasta, 'infinity') > ?", ya, id, ya, ya) == 0) throw new IllegalArgumentException("Ese descanso ya terminó"); d.auditar(u, "DESCANSO_TERMINA", "descanso " + id, "");
    }

    public record Sesion(@NotBlank @Size(max = 3_000_000) String archivo, @NotBlank @Size(max = 200) String clave) { }
    /** La sesión que una persona abrió en 21Online va cifrada al servicio del robot. Aquí no se guarda. */
    @PreAuthorize(DIRIGE) @PostMapping("/robot/sesion") public void sesion(@Valid @RequestBody Sesion x, @AuthenticationPrincipal Usuario u) { try { operaciones.sesion(x.archivo.strip(), x.clave.strip()); } catch (com.jlprime.api.piloto.Destino21.Error e) { throw new IllegalArgumentException(e.getMessage()); } d.auditar(u, "ROBOT_SESION", "21Online", "Se renovó la sesión"); }
    @org.springframework.beans.factory.annotation.Autowired private Canales canales;
    /** Qué se ve de cada canal y qué pasó con lo que llegó por ahí. */
    @GetMapping("/canales") public Map<String, Object> canales(@RequestParam(defaultValue = "30") @Min(1) @Max(90) int dias) { return canales.ver(dias); }
    @GetMapping("/robot") public Map<String, Object> robot() { return robot.ver(); }
    /** enterado: sabe que los 14 días siguen en curso. */
    public record Modo(@NotNull Robot.Modo modo, @NotBlank @Size(max = 300) String motivo, boolean enterado) { }
    @PreAuthorize(DIRIGE) @PutMapping("/robot/modo") public void modo(@Valid @RequestBody Modo x, @AuthenticationPrincipal Usuario u) { robot.cambiar(x.modo, x.motivo.strip(), x.enterado, u); }
    /** Lo que 21Online autorizó por escrito. Tiene que cubrir las tres cosas; si no, el robot no puede trabajar. */
    public record Autorizacion(@NotBlank @Size(max = 300) String documento, @AssertTrue(message = "La autorización tiene que permitir automatizaciones") boolean automatiza, @AssertTrue(message = "La autorización tiene que permitir una sesión que quede abierta") boolean sesion, @AssertTrue(message = "La autorización tiene que permitir cambiar asignaciones") boolean reasigna) { }
    @PreAuthorize(DIRIGE) @PutMapping("/robot/autorizacion") public void autorizacion(@Valid @RequestBody Autorizacion x, @AuthenticationPrincipal Usuario u) { robot.autorizar(x.documento.strip(), u); }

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
