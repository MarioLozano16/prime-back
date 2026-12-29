package com.jlprime.api.web;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Lo que dirección ve y prueba del agente de IA. */
@RestController
@RequestMapping("/api/v1")
public class AgenteApi {
    private final Api api; private final OpenAi ia; private final Repos.Turnos turnos; private final Repos.Acciones acciones; private final Repos.Seguimientos seguimientos; private final Repos.Reportes reportes; private final Repos.Leads leads;
    private final Repos.Clientes clientes; private final Reportes hacer; private final Repos.Salidas salidas; private final Ficticios ficticios; private final Coordinador bot; private final Motor motor; private final Datos d; private final JdbcTemplate jdbc;
    public AgenteApi(Api api, OpenAi ia, Repos.Turnos turnos, Repos.Acciones acciones, Repos.Seguimientos seguimientos, Repos.Reportes reportes, Repos.Leads leads, Repos.Clientes clientes, Reportes hacer, Ficticios ficticios, Repos.Salidas salidas,
                     Coordinador bot, Motor motor, Datos d, JdbcTemplate jdbc) {
        this.api = api; this.ia = ia; this.turnos = turnos; this.acciones = acciones; this.seguimientos = seguimientos; this.reportes = reportes; this.leads = leads; this.clientes = clientes; this.hacer = hacer;
        this.salidas = salidas; this.ficticios = ficticios; this.bot = bot; this.motor = motor; this.d = d; this.jdbc = jdbc;
    }
    @PreAuthorize(Api.MANDA) @GetMapping("/agente/estado") public Map<String, Object> estado() {
        var hoy = java.sql.Timestamp.from(d.reloj.hoy()); Map<String, Object> r = new LinkedHashMap<>();
        r.put("listo", ia.listo()); r.put("faltan", api.faltaOpenai()); r.put("modelo", ia.modelo()); r.put("gastoHoy", ia.gastoHoy()); r.put("topeDia", ia.topeDia()); r.put("modeloAvanzado", ia.avanzado()); r.put("gastoMes", ia.gastoMes()); r.put("topeMes", ia.topeMes());
        for (var x : Map.of("turnosHoy", "HECHO", "respaldosHoy", "RESPALDO").entrySet()) r.put(x.getKey(), jdbc.queryForObject("select count(*) from turno where creado_en >= ? and estado = ?", Long.class, hoy, x.getValue()));
        r.put("fallosHoy", jdbc.queryForObject("select coalesce(sum(fallos), 0) from turno where creado_en >= ?", Long.class, hoy));
        r.put("ultimoError", jdbc.queryForList("select error from turno where error is not null and creado_en >= ? order by id desc limit 1", String.class, hoy).stream().findFirst().orElse(null));
        return r;
    }
    public record TurnoVista(Long id, String estado, String modelo, String motivoModelo, BigDecimal costoUsd, long tokensEntrada, long tokensSalida, String error, Instant creadoEn, Instant terminadoEn, List<Accion> acciones) { }
    @Transactional(readOnly = true) @GetMapping("/leads/{id}/agente") public Map<String, Object> deLead(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Lead l = api.mio(id, u); List<Turno> ts = turnos.findTop50ByLeadIdOrderByIdDesc(id);
        Map<Long, List<Accion>> as = acciones.findByTurnoIdInOrderByIdAsc(ts.stream().map(t -> t.id).toList()).stream().collect(Collectors.groupingBy(a -> a.turnoId));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("resumen", l.resumen); r.put("necesidades", l.necesidades); r.put("temperatura", l.temperatura);
        r.put("turnos", ts.stream().map(t -> new TurnoVista(t.id, t.estado, t.modelo, t.motivoModelo, t.costoUsd, t.tokensEntrada, t.tokensSalida, t.error, t.creadoEn, t.terminadoEn, as.getOrDefault(t.id, List.of()))).toList());
        r.put("seguimientos", seguimientos.findByLeadIdOrderByParaElAsc(id));
        return r;
    }

    // ---------- Reportes ----------
    @PreAuthorize(Api.DIRIGE) @GetMapping("/reportes") public List<Reporte> reportes(@AuthenticationPrincipal Usuario u) { return u.prueba ? List.of() : reportes.findTop60ByOrderByIdDesc(); }
    @PreAuthorize(Api.DIRIGE) @PostMapping("/reportes") public Reporte reporte() { return hacer.ahora(); }
    public record Envio(Long reporteId, String telefono, String tipo, String estado, String error, Instant en) { }
    /** Si cada reporte se entregó. El teléfono va tapado. */
    @PreAuthorize(Api.DIRIGE) @GetMapping("/reportes/envios") public List<Envio> envios(@AuthenticationPrincipal Usuario u) {
        return u.prueba ? List.of() : salidas.findByReporteIdIn(reportes.findTop60ByOrderByIdDesc().stream().map(r -> r.id).toList()).stream().map(s -> new Envio(s.reporteId, "••" + s.telefono.substring(s.telefono.length() - 4), s.tipo, s.estado, s.error, s.creadaEn)).toList();
    }
    @PreAuthorize(Api.DIRIGE) @PostMapping("/reportes/{id}/reintentar") public Map<String, Integer> reintentar(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { int n = hacer.reintentar(id); d.auditar(u, "REPORTE", "reporte " + id, "Reintentó " + n + " envío(s)"); return Map.of("envios", n); }

    // ---------- Pruebas: personas ficticias, nada sale a WhatsApp ----------
    @PreAuthorize(Api.DIRIGE) @GetMapping("/pruebas") public Map<String, Object> pruebas() {
        List<Map<String, Object>> cs = new ArrayList<>();
        for (int i = 1; i <= 9; i++) { int n = i; clientes.findByTelefono(Ficticios.telefono(n)).flatMap(c -> leads.abierto(c.id)).ifPresent(l -> cs.add(Map.of("conversacion", n, "leadId", l.id))); }
        return Map.of("apagado", ficticios.apagada(), "preparado", ficticios.preparado(), "conversaciones", cs);
    }
    @PreAuthorize(Api.DIRIGE) @PostMapping("/pruebas/preparar") public void preparar() { ficticios.preparar(); }
    public record Dicho(@Min(1) @Max(9) int conversacion, @NotBlank @Size(max = 1000) String texto) { }
    @Transactional @PreAuthorize(Api.DIRIGE) @PostMapping("/pruebas/mensajes") public Map<String, Long> decir(@Valid @RequestBody Dicho x, @AuthenticationPrincipal Usuario u) {
        ficticios.preparar();
        ficticios.cliente(x.conversacion, "Sin nombre").pruebaIa = !u.prueba;      // la demostración pública nunca gasta en OpenAI
        return Map.of("leadId", bot.llega(new Coordinador.Llegada("WHATSAPP", null, Ficticios.telefono(x.conversacion), null, x.texto.strip(), null, null)).id);
    }
    @Transactional @PreAuthorize(Api.DIRIGE) @PostMapping("/pruebas/leads/{id}/aceptar") public void aceptar(@PathVariable Long id) {
        Lead l = leads.findById(id).orElseThrow();
        if (!clientes.findById(l.clienteId).orElseThrow().prueba) throw new IllegalArgumentException("Ese cliente no es de prueba");
        if (l.asesorId == null || !motor.aceptar(id, l.asesorId)) throw new IllegalArgumentException("No hay un asesor de prueba esperando aceptar");
    }
    @PreAuthorize(Api.DIRIGE) @DeleteMapping("/pruebas") public void borrar(@AuthenticationPrincipal Usuario u) { ficticios.borrar(); d.auditar(u, "PRUEBAS_BORRADAS", "conversaciones ficticias", ""); }
}
