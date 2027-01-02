package com.jlprime.api.asistente;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;

/** El panel del asistente interno. Solo Dirección y administradores. Aquí se administra el asistente; nada de esto toca clientes, reparto ni 21Online. */
@RestController @RequestMapping("/api/v1/asistente") @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
public class AsistenteApi {
    private final Linea linea; private final Accesos accesos; private final Asistente asistente; private final Conocimiento conocimiento; private final OrigenSalvia real; private final Repos.Prompts prompts; private final JdbcTemplate jdbc; private final ObjectMapper json; private final Datos d; private final Solicitudes solicitudes; private final com.jlprime.api.canal.Whatsapp wa;
    public AsistenteApi(Linea linea, Accesos accesos, Asistente asistente, Conocimiento conocimiento, OrigenSalvia real, Repos.Prompts prompts, JdbcTemplate jdbc, ObjectMapper json, Datos d, Solicitudes solicitudes, com.jlprime.api.canal.Whatsapp wa) { this.solicitudes = solicitudes; this.wa = wa; this.linea = linea; this.accesos = accesos; this.asistente = asistente; this.conocimiento = conocimiento; this.real = real; this.prompts = prompts; this.jdbc = jdbc; this.json = json; this.d = d; }
    public record Estado(@NotBlank String estado) { }
    public record Envios(boolean envia) { }
    public record Valor(@NotBlank String clave, @Size(max = 1000) String valor) { }
    public record CambioRol(@NotNull List<String> permisos, @PositiveOrZero Integer limiteDia, @PositiveOrZero Integer limiteMes, @PositiveOrZero BigDecimal presupuestoMesUsd) { }
    public record Texto(@NotBlank @Size(max = 12000) String contenido) { }
    /** accesoId: con los permisos de una persona; si no, un rol con sus excepciones. reales: el inventario de verdad en vez del ejemplo. */
    public record Prueba(@NotBlank @Size(max = 2000) String texto, Long accesoId, String rol, Map<String, Boolean> permisos, Long asesorId, boolean reales) { }

    private Timestamp hoy() { return Timestamp.from(d.reloj.hoy()); }
    @GetMapping public Map<String, Object> resumen() {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("estado", linea.estado()); m.put("estadoPedido", linea.valor("estado")); m.put("encendido", linea.encendida()); m.put("envia", linea.envia()); m.put("enviosPermitidos", linea.si("envios")); m.put("pruebasFijas", linea.pruebasFijas()); m.put("faltan", linea.faltan());
        m.put("accesos", jdbc.queryForList("select estado, count(*) total from asistente_acceso group by 1 order by 1")); m.put("instruccion", prompts.findByClaveAndPublicadoTrue("INTERNO").map(p -> p.version).orElse(null)); m.put("documentos", jdbc.queryForObject("select count(*) from asistente_documento where estado = 'PUBLICADO'", Integer.class));
        m.putAll(jdbc.queryForMap("select count(*) filter (where autor = 'PERSONA') \"mensajesHoy\", count(distinct quien) \"personasHoy\", count(*) filter (where via in ('RESPALDO','SIN_IA')) \"sinIaHoy\" from asistente_mensaje where quien like 'a:%' and en >= ?", hoy()));
        m.putAll(jdbc.queryForMap("select count(*) filter (where motivo = 'DESCONOCIDO') \"desconocidosHoy\", count(*) filter (where estado = 'IGNORADA' and motivo <> 'DESCONOCIDO') \"bloqueadosHoy\", count(*) filter (where estado = 'FALLIDA') \"fallasHoy\" from asistente_entrada where recibida_en >= ?", hoy()));
        m.putAll(jdbc.queryForMap("select count(*) filter (where estado = 'RETENIDO') retenidos, count(*) filter (where estado = 'FALLIDO') \"enviosFallidos\", count(*) filter (where estado in ('ENVIADO','ENTREGADO','LEIDO')) \"enviadosHoy\" from asistente_envio where creado_en >= ?", hoy()));
        m.putAll(jdbc.queryForMap("select count(*) filter (where autor = 'PERSONA') \"mensajesMes\", max(en) \"ultimaActividad\" from asistente_mensaje where quien like 'a:%' and en >= ?", accesos.mes())); m.put("rechazadosMes", jdbc.queryForObject("select count(*) from asistente_entrada where estado = 'IGNORADA' and recibida_en >= ?", Long.class, accesos.mes()));
        String n = linea.compartido() ? wa.numero() : null; m.put("compartido", linea.compartido()); m.put("numero", n == null || n.isBlank() ? null : Accesos.tapado(n.replaceAll("\\D", ""))); m.put("meta", !linea.encendida() ? "APAGADO" : wa.sinLlave() ? "SIN_LLAVE" : "LISTO"); m.put("openai", asistente.motivoIa()); m.put("herramientasActivas", Caja.TODAS.stream().filter(h -> !linea.apagadas().contains(h.nombre())).count()); m.put("herramientas", Caja.TODAS.size()); m.put("solicitudes", solicitudes.porRevisar()); m.put("prospectos", real.prospectosAl());
        m.put("inventario", real.actualizado()); m.putAll(gasto()); return m;
    }
    private Map<String, Object> gasto() { Map<String, Object> m = new LinkedHashMap<>(); m.put("gastoHoy", asistente.gasto(d.reloj.hoy())); m.put("topeDia", linea.monto("presupuesto_dia_usd")); m.put("gastoMes", asistente.gasto(accesos.mes().toInstant())); m.put("topeMes", linea.monto("presupuesto_mes_usd")); return m; }
    @PostMapping("/estado") public void estado(@Valid @RequestBody Estado x, @AuthenticationPrincipal Usuario u) { linea.estado(x.estado, u); }
    @PostMapping("/envios") public void envios(@RequestBody Envios x, @AuthenticationPrincipal Usuario u) { linea.envios(x.envia, u); }
    @GetMapping("/config") public List<Map<String, Object>> config() { return linea.configuracion().stream().filter(c -> !List.of("estado", "envios", "herramientas_apagadas").contains(c.get("clave"))).toList(); }
    @PutMapping("/config") public void config(@Valid @RequestBody Valor x, @AuthenticationPrincipal Usuario u) { linea.configurar(x.clave, x.valor, u); }

    @GetMapping("/accesos") public List<Map<String, Object>> accesos() {
        Map<Long, Map<String, Object>> uso = new HashMap<>(); jdbc.queryForList("select acceso_id, count(*) filter (where autor = 'PERSONA') mensajes, sum(costo_usd) costo, max(en) ultimo from asistente_mensaje where quien like 'a:%' and en >= ? group by 1", accesos.mes()).forEach(r -> uso.put((Long) r.get("acceso_id"), r));
        Map<Long, Map<String, Object>> alta = new HashMap<>(); jdbc.queryForList("select id, creado_por, creado_en from asistente_acceso").forEach(r -> alta.put((Long) r.get("id"), r));
        return accesos.todos().stream().map(a -> { Map<String, Object> u = uso.getOrDefault(a.id(), Map.of()); return Caja.mapa("acceso", a, "impide", accesos.impide(a), "efectivos", accesos.permisos(a), "mensajesMes", u.getOrDefault("mensajes", 0), "costoMes", u.getOrDefault("costo", 0), "ultimo", u.get("ultimo"), "autorizo", alta.get(a.id()).get("creado_por"), "autorizadoEn", alta.get(a.id()).get("creado_en")); }).toList();
    }
    @PostMapping("/accesos") public Map<String, Long> alta(@RequestBody Acceso x, @AuthenticationPrincipal Usuario u) { return Map.of("id", accesos.guardar(null, x, u)); }
    @PutMapping("/accesos/{id}") public void cambiar(@PathVariable Long id, @RequestBody Acceso x, @AuthenticationPrincipal Usuario u) { accesos.guardar(id, x, u); }
    @PostMapping("/accesos/{id}/estado") public void estado(@PathVariable Long id, @Valid @RequestBody Estado x, @AuthenticationPrincipal Usuario u) { accesos.estado(id, x.estado, u); }
    @PostMapping("/accesos/{id}/olvidar") public void olvidar(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { Acceso a = accesos.ver(id).orElseThrow(); accesos.olvidar(id); d.auditar(u, "ASISTENTE_OLVIDAR", Accesos.marca(a), "Se borró lo que recordaba"); }
    @GetMapping("/accesos/{id}/historial") public List<Map<String, Object>> historial(@PathVariable Long id) { return accesos.historial(id); }
    @GetMapping("/permisos") public Map<String, Object> permisos() { return Map.of("permisos", Permisos.TODOS.values(), "roles", accesos.roles()); }
    @PutMapping("/roles/{rol}") public void rol(@PathVariable String rol, @Valid @RequestBody CambioRol x, @AuthenticationPrincipal Usuario u) { accesos.rol(rol, x.permisos, x.limiteDia, x.limiteMes, x.presupuestoMesUsd, u); }

    public record RolNuevo(@NotBlank @Size(max = 40) String nombre, String como) { }
    @PostMapping("/roles") public Map<String, String> rol(@Valid @RequestBody RolNuevo x, @AuthenticationPrincipal Usuario u) { return Map.of("rol", accesos.crear(x.nombre, x.como, u)); }
    @DeleteMapping("/roles/{rol}") public void quitar(@PathVariable String rol, @AuthenticationPrincipal Usuario u) { accesos.quitar(rol, u); }

    public record Resuelve(boolean atendida, @Size(max = 300) String nota) { }
    @GetMapping("/solicitudes") public List<Solicitudes.Solicitud> solicitudes() { return solicitudes.ver(null, 200).stream().filter(s -> !Solicitudes.SUYAS.contains(s.tipo())).toList(); }
    @PostMapping("/solicitudes/{id}") public void resolver(@PathVariable long id, @Valid @RequestBody Resuelve x, @AuthenticationPrincipal Usuario u) { solicitudes.resolver(id, x.atendida, x.nota, u); }

    @GetMapping("/instrucciones") public List<Prompt> instrucciones() { return prompts.findAllByOrderByClaveAscVersionDesc().stream().filter(p -> p.clave.equals("INTERNO")).toList(); }
    @GetMapping("/herramientas") public List<Map<String, Object>> herramientas() { Set<String> no = linea.apagadas(); return Caja.TODAS.stream().map(h -> Caja.mapa("nombre", h.nombre(), "que", h.que(), "permisos", h.permisos().stream().map(p -> Permisos.TODOS.get(p).nombre()).toList(), "activa", !no.contains(h.nombre()))).toList(); }
    @PutMapping("/herramientas/{nombre}") public void herramienta(@PathVariable String nombre, @RequestParam boolean activa, @AuthenticationPrincipal Usuario u) { Set<String> no = new TreeSet<>(linea.apagadas()); no.remove(""); if (activa) no.remove(nombre); else no.add(nombre); linea.configurar("herramientas_apagadas", String.join(",", no), u); }

    @GetMapping("/conocimiento") public List<Map<String, Object>> documentos() { return conocimiento.todos(); }
    @PostMapping("/conocimiento/archivo") public Map<String, String> archivo(@RequestParam org.springframework.web.multipart.MultipartFile archivo) throws java.io.IOException { String n = Objects.requireNonNullElse(archivo.getOriginalFilename(), "documento"); return Map.of("titulo", n.replaceAll(".*[/\\\\]", "").replaceAll("\\.[^.]+$", ""), "fuente", n.replaceAll(".*[/\\\\]", ""), "contenido", Conocimiento.leer(n, archivo.getBytes())); }
    @PostMapping("/conocimiento") public Map<String, Long> documento(@RequestBody Conocimiento.Documento x, @AuthenticationPrincipal Usuario u) { return Map.of("id", conocimiento.guardar(null, x, u)); }
    @PutMapping("/conocimiento/{id}") public void documento(@PathVariable Long id, @RequestBody Conocimiento.Documento x, @AuthenticationPrincipal Usuario u) { conocimiento.guardar(id, x, u); }
    @PostMapping("/conocimiento/{id}/estado") public void documento(@PathVariable Long id, @Valid @RequestBody Estado x, @AuthenticationPrincipal Usuario u) { conocimiento.estado(id, x.estado, u); }
    @GetMapping("/conocimiento/{id}/versiones") public List<Map<String, Object>> versiones(@PathVariable Long id) { return conocimiento.versiones(id); }

    @GetMapping("/conversaciones") public List<Map<String, Object>> conversaciones() { return jdbc.queryForList("select a.id, a.nombre || ' ' || a.apellidos nombre, count(*) filter (where m.autor = 'PERSONA') mensajes, max(m.en) ultimo from asistente_mensaje m join asistente_acceso a on a.id = m.acceso_id where m.quien like 'a:%' group by a.id order by max(m.en) desc limit 200"); }
    /** Leer lo que alguien habló con el asistente queda anotado. */
    @GetMapping("/conversaciones/{id}") public List<Map<String, Object>> conversacion(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Acceso a = accesos.ver(id).orElseThrow(); if (jdbc.queryForObject("select count(*) from auditoria where accion = 'ASISTENTE_LECTURA' and usuario_id = ? and objeto = ? and en >= ?", Integer.class, u.id, Accesos.marca(a), Timestamp.from(d.reloj.ahora().minusSeconds(3600))) == 0) d.auditar(u, "ASISTENTE_LECTURA", Accesos.marca(a), "Abrió la conversación");
        return mensajes("a:" + id);
    }
    private List<Map<String, Object>> mensajes(String quien) { return jdbc.query("select * from (select m.id, m.autor, m.texto, m.via, m.modelo, m.tokens_entrada, m.tokens_salida, m.costo_usd, m.ms, m.trazas::text trazas, m.en, e.estado, e.error from asistente_mensaje m left join asistente_envio e on e.entrada_id = m.entrada_id and m.autor = 'ASISTENTE' where m.quien = ? order by m.id desc limit 100) x order by id",
        (r, i) -> Caja.mapa("id", r.getLong("id"), "autor", r.getString("autor"), "texto", r.getString("texto"), "via", r.getString("via"), "modelo", r.getString("modelo"), "entrada", r.getLong("tokens_entrada"), "salida", r.getLong("tokens_salida"), "costo", r.getBigDecimal("costo_usd"), "ms", r.getObject("ms", Integer.class), "trazas", json.readTree(r.getString("trazas")), "en", r.getTimestamp("en").toInstant(), "envio", r.getString("estado"), "error", r.getString("error")), quien); }

    /** El mismo motor que contesta en WhatsApp. No hay envío: ni siquiera pasa por la cola. */
    @PostMapping("/simulador") public Map<String, Object> simular(@Valid @RequestBody Prueba x, @AuthenticationPrincipal Usuario u) {
        Acceso a = x.accesoId == null ? null : accesos.ver(x.accesoId).orElseThrow(); Accesos.Rol rol = accesos.rol(a == null ? Objects.requireNonNullElse(x.rol, "ASESOR") : a.rol()); Map<String, Boolean> mas = a == null ? Objects.requireNonNullElse(x.permisos, Map.of()) : a.permisos(); Permisos.validar(mas.keySet()); Set<String> puede = Permisos.efectivos(rol.permisos(), mas);
        if (x.reales && !u.rol.equals("ADMIN") && puede.stream().anyMatch(p -> p.startsWith("admin."))) throw new IllegalArgumentException("Solo un administrador puede simular a otro con datos reales");
        Origen origen = x.reales ? real : new OrigenEjemplo(d.reloj); Long asesor = a != null && x.reales ? a.asesorId() : x.reales ? x.asesorId : Long.valueOf(1);
        var p = new Asistente.Persona("s:" + u.id + (x.reales ? ":real" : ""), null, a == null ? u.nombre : a.completo(), rol.nombre(), asesor, puede, null); var r = asistente.atender(p, x.texto.strip(), origen, null, BigDecimal.ZERO); if (x.reales) d.auditar(u, "ASISTENTE_SIMULADOR", "Datos reales", "Como " + (a == null ? rol.nombre() : a.completo()));
        return Caja.mapa("respuesta", r, "permisos", puede, "herramientas", ofrece(puede), "impide", a == null ? null : accesos.impide(a), "enviado", false);
    }
    private List<String> ofrece(Set<String> puede) { Set<String> no = linea.apagadas(); return Caja.TODAS.stream().filter(h -> !no.contains(h.nombre()) && h.para(puede)).map(Caja.Herramienta::que).toList(); }
    /** Lo que tendría a la mano una persona o un rol, sin preguntar nada. */
    @GetMapping("/simulador/herramientas") public List<String> ofrece(@RequestParam(required = false) Long accesoId, @RequestParam(defaultValue = "ASESOR") String rol) { return ofrece(accesoId == null ? Permisos.efectivos(accesos.rol(rol).permisos(), Map.of()) : accesos.permisos(accesos.ver(accesoId).orElseThrow())); }
    @GetMapping("/simulador") public List<Map<String, Object>> simulador(@RequestParam(defaultValue = "false") boolean reales, @AuthenticationPrincipal Usuario u) { return mensajes("s:" + u.id + (reales ? ":real" : "")); }
    @PostMapping("/simulador/reiniciar") public void reiniciar(@RequestParam(defaultValue = "false") boolean reales, @AuthenticationPrincipal Usuario u) { String q = "s:" + u.id + (reales ? ":real" : ""); jdbc.update("delete from asistente_mensaje where quien = ?", q); jdbc.update("delete from asistente_memoria where quien = ?", q); }

    @GetMapping("/estadisticas") public Map<String, Object> estadisticas(@RequestParam(defaultValue = "30") int dias) {
        int n = Math.max(1, Math.min(90, dias)); LocalDate de = d.reloj.mx().toLocalDate().minusDays(n - 1L); Timestamp desde = Timestamp.from(de.atStartOfDay(Horario.ZONA).toInstant()); Map<String, Object> m = new LinkedHashMap<>(); m.put("desde", de.toString());
        m.putAll(jdbc.queryForMap("select count(*) filter (where autor = 'PERSONA') mensajes, count(distinct quien) personas, count(*) filter (where via = 'REGLAS') \"porReglas\", count(*) filter (where via = 'IA') \"porIa\", count(*) filter (where via in ('RESPALDO','SIN_IA')) \"sinIa\", round(avg(ms) filter (where autor = 'ASISTENTE')) \"msPromedio\" from asistente_mensaje where quien like 'a:%' and en >= ?", desde));
        m.put("porDia", jdbc.queryForList("select to_char(en at time zone 'America/Mexico_City', 'YYYY-MM-DD') dia, count(*) total from asistente_mensaje where autor = 'PERSONA' and quien like 'a:%' and en >= ? group by 1 order by 1", desde));
        m.put("herramientas", jdbc.queryForList("select t->>'herramienta' nombre, count(*) total, count(*) filter (where t->>'ok' = 'false') fallas from asistente_mensaje m, jsonb_array_elements(m.trazas) t where m.quien like 'a:%' and m.en >= ? group by 1 order by 2 desc", desde));
        m.put("bloqueos", jdbc.queryForList("select motivo, count(*) total from asistente_entrada where estado = 'IGNORADA' and recibida_en >= ? group by 1 order by 2 desc", desde)); return m;
    }
    @GetMapping("/costos") public Map<String, Object> costos() {
        Map<String, Object> m = gasto(); Timestamp mes = accesos.mes();
        m.put("porPersona", jdbc.queryForList("select coalesce(a.nombre || ' ' || a.apellidos, 'Simulador') nombre, count(*) filter (where m.autor = 'PERSONA') mensajes, sum(m.tokens_entrada) entrada, sum(m.tokens_salida) salida, sum(m.costo_usd) costo from asistente_mensaje m left join asistente_acceso a on a.id = m.acceso_id where m.en >= ? group by 1 order by 5 desc limit 100", mes));
        m.put("porModelo", jdbc.queryForList("select modelo, count(*) llamadas, sum(tokens_entrada) entrada, sum(tokens_salida) salida, sum(costo_usd) costo from consumo where uso = 'interno' and en >= ? group by 1 order by 5 desc", mes)); return m;
    }
    @GetMapping("/auditoria") public List<Map<String, Object>> auditoria() { return jdbc.queryForList("select id, quien, accion, objeto, detalle, en from auditoria where accion like 'ASISTENTE\\_%' or accion like '%PROMPT%' and objeto like 'INTERNO%' order by id desc limit 200"); }
}
