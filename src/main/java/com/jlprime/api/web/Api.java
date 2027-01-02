package com.jlprime.api.web;

import com.jlprime.api.Config;
import com.jlprime.api.bot.*;
import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Transactional
public class Api {
    static final String MANDA = "hasAnyRole('ADMIN','DIRECCION','OFICINA')", DIRIGE = "hasAnyRole('ADMIN','DIRECCION')", OPERA = "hasAnyRole('ADMIN','DIRECCION','OFICINA','ASESOR')";
    private static final List<String> ETAPAS = List.of("NUEVO", "CONTACTADO", "CALIFICADO", "VISITA", "PROPUESTA", "NEGOCIACION", "GANADO", "PERDIDO", "OTRO");
    private final Repos.Leads leads; private final Repos.Clientes clientes; private final Repos.Asesores asesores; private final Repos.Guardias guardias; private final Repos.Propiedades propiedades;
    private final Repos.Mensajes mensajes; private final Repos.Eventos eventos; private final Repos.Faltas faltas; private final Repos.Citas citasRepo; private final Repos.Alertas alertas;
    private final Repos.Ajustes ajustes; private final Repos.Prompts prompts; private final Repos.Auditorias auditorias; private final Repos.Usuarios usuarios; private final Repos.Sesiones sesiones; private final Repos.Salidas salidas;
    private final Motor motor; private final Citas citas; private final Coordinador bot; private final Datos d; private final Whatsapp wa; private final com.jlprime.api.canal.Redes redes; private final PasswordEncoder claves; private final Config cfg; private final com.jlprime.api.c21.Sincronizador c21;

    private final com.jlprime.api.piloto.Avisos avisos; private final com.jlprime.api.c21.Cloudinary fotos; private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public Api(Repos.Leads leads, Repos.Clientes clientes, Repos.Asesores asesores, Repos.Guardias guardias, Repos.Propiedades propiedades, Repos.Mensajes mensajes, Repos.Eventos eventos,
               Repos.Faltas faltas, Repos.Citas citasRepo, Repos.Alertas alertas, Repos.Ajustes ajustes, Repos.Prompts prompts, Repos.Auditorias auditorias, Repos.Usuarios usuarios, Repos.Sesiones sesiones,
               Repos.Salidas salidas, Motor motor, Citas citas, Coordinador bot, Datos d, Whatsapp wa, PasswordEncoder claves, Config cfg, com.jlprime.api.c21.Sincronizador c21, com.jlprime.api.c21.Cloudinary fotos, com.jlprime.api.canal.Redes redes, org.springframework.jdbc.core.JdbcTemplate jdbc, com.jlprime.api.piloto.Avisos avisos) {
        this.avisos = avisos;
        this.redes = redes; this.jdbc = jdbc;
        this.fotos = fotos;
        this.c21 = c21;
        this.leads = leads; this.clientes = clientes; this.asesores = asesores; this.guardias = guardias; this.propiedades = propiedades; this.mensajes = mensajes; this.eventos = eventos; this.faltas = faltas;
        this.citasRepo = citasRepo; this.alertas = alertas; this.ajustes = ajustes; this.prompts = prompts; this.auditorias = auditorias; this.usuarios = usuarios; this.sesiones = sesiones; this.salidas = salidas;
        this.motor = motor; this.citas = citas; this.bot = bot; this.d = d; this.wa = wa; this.claves = claves; this.cfg = cfg;
    }

    // ---------- Vistas ----------
    public record Fila(Long id, Long clienteId, String cliente, String telefono, String canal, String tipo, boolean colega, String etapa, Instant etapaEn, boolean detenido, String reparto, String nivel, Long asesorId, String asesor,
                       String propiedad, String zona, BigDecimal presupuesto, String formaPago, String plazo, Instant llegoEn, Instant relojEn, Integer quedan, Instant atendidoEn, boolean baja, boolean botPausado, long version, boolean prueba, String temperatura,
                       Long propiedadId, String ultimoTexto, Instant ultimoEn, String ultimoAutor, long sinResponder, String origen, String origenUrl, boolean de21) { }
    private static boolean esAsesor(Usuario u) { return u.rol.equals("ASESOR"); }
    Lead mio(Long id, Usuario u) {
        Lead l = leads.findById(id).orElseThrow(() -> new IllegalArgumentException("Ese cliente no existe"));
        if (esAsesor(u) && (u.asesorId == null || !u.asesorId.equals(l.asesorId))) throw new AccessDeniedException("ajeno");
        if (u.prueba && !clientes.findById(l.clienteId).orElseThrow().prueba) throw new AccessDeniedException("real");   // la demostración nunca ve lo real
        return l;
    }
    private List<Fila> filas(Collection<Lead> ls) {
        Map<Long, Cliente> cs = clientes.findAllById(ls.stream().map(l -> l.clienteId).toList()).stream().collect(Collectors.toMap(c -> c.id, Function.identity()));
        Map<Long, Asesor> as = asesores.findAll().stream().collect(Collectors.toMap(a -> a.id, Function.identity()));
        Map<Long, Propiedad> ps = propiedades.findAllById(ls.stream().map(l -> l.propiedadId).filter(Objects::nonNull).toList()).stream().collect(Collectors.toMap(p -> p.id, Function.identity()));
        Map<String, Integer> topes = Map.of("VISITA", d.numero("dias_visita"), "PROPUESTA", d.numero("dias_propuesta"), "NEGOCIACION", d.numero("dias_negociacion"));
        Map<Long, Repos.Mensajes.Ultimo> us = ls.isEmpty() ? Map.of() : mensajes.ultimos(ls.stream().map(l -> l.id).toList()).stream().collect(Collectors.toMap(Repos.Mensajes.Ultimo::getLead, Function.identity()));
        Instant ahora = d.reloj.ahora();
        return ls.stream().map(l -> {
            Cliente c = cs.get(l.clienteId); Asesor a = l.asesorId == null ? null : as.get(l.asesorId); Propiedad p = l.propiedadId == null ? null : ps.get(l.propiedadId);
            Repos.Mensajes.Ultimo ult = us.get(l.id);
            boolean corre = List.of("AVISADO", "ACEPTADO").contains(l.reparto) && l.relojEn != null;
            return new Fila(l.id, c.id, c.nombre, c.telefono, l.canal, l.tipo, l.colega, l.etapa, l.etapaEn, topes.containsKey(l.etapa) && l.etapaEn.isBefore(ahora.minus(Duration.ofDays(topes.get(l.etapa)))),
                    l.reparto, l.nivel, l.asesorId, a == null ? l.asesorExterno : a.nombre, p == null ? null : p.clave + " · " + p.titulo, l.zona, l.presupuesto, l.formaPago, l.plazo, l.llegoEn, l.relojEn,
                    corre ? (int) Math.max(0, l.plazoMin - Horario.minutos(l.relojEn, ahora)) : null, l.atendidoEn, c.baja, l.botPausado, l.version, c.prueba, l.temperatura, l.propiedadId,
                    ult == null ? null : ult.getTexto().substring(0, Math.min(160, ult.getTexto().length())), ult == null ? l.seguimientoEn : ult.getEn(), ult == null ? null : ult.getAutor(), ult == null ? 0 : ult.getPendientes(), l.origen, l.origenUrl, l.importadoEn != null);
        }).toList();
    }
    /** Sin «todos», lo que se mueve aquí; con «todos», también el historial traído de 21Online. */
    @GetMapping("/leads") public List<Fila> leads(@AuthenticationPrincipal Usuario u, @RequestParam(defaultValue = "false") boolean todos, @RequestParam(required = false) Long propiedad) {
        if (propiedad != null) return filas(leads.dePropiedad(propiedad, u.prueba).stream().filter(l -> !esAsesor(u) || l.asesorId != null && l.asesorId.equals(u.asesorId)).toList());
        PageRequest p = PageRequest.of(0, todos ? 5000 : 500);
        return filas(!esAsesor(u) ? todos ? leads.recientes(u.prueba, p) : leads.vivos(u.prueba, p) : u.asesorId == null ? List.of() : leads.findByAsesorIdOrderByLlegoEnDesc(u.asesorId, p));
    }
    public record MensajeVista(Long id, String autor, String quien, String canal, String texto, Instant en, String estado, String error) { }
    public record Detalle(Fila lead, List<MensajeVista> mensajes, List<LeadEvento> historia, List<Cita> citas, boolean puedeEscribir, String porQueNo) { }
    @GetMapping("/leads/{id}") public Detalle detalle(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Lead l = mio(id, u); Cliente c = clientes.findById(l.clienteId).orElseThrow();
        List<Mensaje> todos = mensajes.findByClienteIdOrderByEnAscIdAsc(l.clienteId);
        // Lo que el cliente habló en otro caso con otra persona no es de este asesor.
        Set<Long> suyos = !esAsesor(u) ? null : leads.findAllById(todos.stream().map(m -> m.leadId).filter(Objects::nonNull).distinct().toList()).stream().filter(x -> u.asesorId.equals(x.asesorId)).map(x -> x.id).collect(Collectors.toSet());
        List<Mensaje> ms = suyos == null ? todos : todos.stream().filter(m -> suyos.contains(m.leadId)).toList();
        Map<Long, Salida> ss = salidas.findAllById(ms.stream().map(m -> m.salidaId).filter(Objects::nonNull).toList()).stream().collect(Collectors.toMap(s -> s.id, Function.identity()));
        Map<Long, String> us = usuarios.findAll().stream().collect(Collectors.toMap(x -> x.id, x -> x.nombre));
        String no = porQueNo(l, c, u);
        return new Detalle(filas(List.of(l)).getFirst(), ms.stream().map(m -> { Salida s = m.salidaId == null ? null : ss.get(m.salidaId);
            return new MensajeVista(m.id, m.autor, m.usuarioId == null ? null : us.get(m.usuarioId), m.canal, m.texto, m.en, s == null ? null : s.estado, s == null ? null : s.error); }).toList(),
            eventos.findByLeadIdOrderByIdAsc(id), citasRepo.findByLeadIdOrderByInicioAsc(id), no == null, no);
    }
    private String porQueNo(Lead l, Cliente c, Usuario u) {
        if (u.rol.equals("CONSULTA")) return "Tu usuario es solo de consulta";
        boolean w = c.ultimoCanal.equals("WHATSAPP");
        if (!c.prueba && !(w ? wa.listo() : redes.listo())) return w ? "WhatsApp todavía no está conectado" : "La página de Facebook e Instagram todavía no está conectada";
        if (c.destino(c.ultimoCanal) == null) return "El cliente no tiene teléfono";
        if (l.cerrado()) return "El caso está cerrado";
        if (c.ultimoEntranteEn == null || c.ultimoEntranteEn.isBefore(d.reloj.ahora().minus(Duration.ofHours(24)))) return "Pasaron 24 horas desde su último mensaje: " + (w ? "WhatsApp solo permite plantillas" : "Meta ya no deja escribirle por aquí" + (c.telefono == null ? "" : "; llámenle o escríbanle a su teléfono"));
        return null;
    }

    // ---------- Clientes y conversación ----------
    public record Nuevo(@NotBlank @Size(max = 120) String nombre, @Size(max = 30) String telefono, @Size(max = 200) String correo, @Pattern(regexp = "FACEBOOK|INSTAGRAM|FORMULARIO|LLAMADA|PORTAL|OFICINA|OTRO") @NotNull String canal,
                        @Pattern(regexp = "|COMPRADOR|VENDEDOR|ARRENDATARIO|ARRENDADOR|INVERSIONISTA") String tipo, @Size(max = 40) String clave, @Size(max = 2000) String texto) { }
    @PreAuthorize(MANDA) @PostMapping("/leads") public Map<String, Long> nuevo(@Valid @RequestBody Nuevo x, @AuthenticationPrincipal Usuario u) {
        if (x.clave != null && !x.clave.isBlank() && propiedades.findByClaveIgnoreCase(x.clave.strip()).isEmpty()) throw new IllegalArgumentException("Esa clave no está en el inventario");
        Lead l = bot.llega(new Coordinador.Llegada(x.canal, x.nombre, x.telefono, x.correo, x.texto, x.clave, x.tipo));
        d.auditar(u, "CLIENTE_NUEVO", "lead " + l.id, x.canal);
        return Map.of("id", l.id);
    }
    public record Texto(@NotBlank @Size(max = 4000) String texto) { }
    @PreAuthorize(OPERA) @PostMapping("/leads/{id}/mensajes") public void escribir(@PathVariable Long id, @Valid @RequestBody Texto x, @AuthenticationPrincipal Usuario u) {
        d.cerrojo();
        Lead l = mio(id, u); Cliente c = clientes.findById(l.clienteId).orElseThrow();
        String no = porQueNo(l, c, u);
        if (no != null) throw new IllegalArgumentException(no);
        Salida s = d.alCliente(l, c, "TEXTO", x.texto.strip(), "PERSONA", null, false);
        bot.guardar(l, "PERSONA", x.texto.strip(), s.canal, u.id, s.id);
        // Solo cuenta como atención si escribe el asesor que lo tiene; lo que firma dirección no detiene el reloj.
        if (u.asesorId != null && u.asesorId.equals(l.asesorId)) motor.atendido(l, u.nombre);
        else salidas.cancelarAutomaticas(l.id, "Ya le escribió una persona");
    }
    @PreAuthorize(OPERA) @PostMapping("/leads/{id}/aceptar") public void aceptar(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { if (u.asesorId == null || !motor.aceptar(id, u.asesorId)) throw new IllegalArgumentException("Ese cliente ya no está esperando tu respuesta"); }
    @PreAuthorize(OPERA) @PostMapping("/leads/{id}/no-disponible") public void noDisponible(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { if (u.asesorId == null || !motor.noDisponible(id, u.asesorId)) throw new IllegalArgumentException("Ese cliente ya no está esperando tu respuesta"); }
    public record Orden(@NotBlank @Pattern(regexp = "asignar|al_reparto|ya_atendido|no_es_cliente|quitar_baja") String accion, Long asesorId, @NotBlank @Size(min = 3, max = 300) String motivo) { }
    @PreAuthorize(MANDA) @PostMapping("/leads/{id}/ordenes") public void ordenar(@PathVariable Long id, @Valid @RequestBody Orden x, @AuthenticationPrincipal Usuario u) {
        d.cerrojo(); mio(id, u);
        if (x.accion.equals("asignar") && x.asesorId == null) throw new IllegalArgumentException("Elige un asesor");
        switch (x.accion) {
            case "asignar" -> motor.asignarA(id, x.asesorId, u.nombre);
            case "al_reparto" -> motor.alReparto(id, u.nombre);
            case "no_es_cliente" -> motor.noEsCliente(id, x.motivo.strip(), u.nombre);
            case "ya_atendido" -> { Lead l = mio(id, u); if (l.asesorId == null) throw new IllegalArgumentException("Primero asígnalo a un asesor"); motor.atendido(l, u.nombre); }
            default -> clientes.findById(mio(id, u).clienteId).orElseThrow().baja = false;
        }
        d.auditar(u, x.accion.toUpperCase(), "lead " + id, x.motivo);
    }
    /** Nota interna: el cliente nunca la ve. */
    @PreAuthorize(OPERA) @PostMapping("/leads/{id}/notas") public void nota(@PathVariable Long id, @Valid @RequestBody Texto x, @AuthenticationPrincipal Usuario u) {
        Lead l = mio(id, u); d.cerrojo();      // un doble clic o un reintento no deja la misma nota dos veces
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from lead_evento where lead_id = ? and tipo = 'NOTA' and autor = ? and detalle = ? and en > ?)", Boolean.class, id, u.nombre, x.texto.strip(), java.sql.Timestamp.from(d.reloj.ahora().minusSeconds(60))))) d.evento(l, "NOTA", x.texto.strip(), u.nombre);
    }
    @PreAuthorize(OPERA) @PostMapping("/leads/{id}/bot/{accion}") public void botDe(@PathVariable Long id, @PathVariable String accion, @AuthenticationPrincipal Usuario u) {
        if (!List.of("pausar", "reactivar").contains(accion)) throw new IllegalArgumentException("Acción desconocida");
        d.cerrojo();
        Lead l = mio(id, u); l.botPausado = accion.equals("pausar");
        if (l.botPausado) salidas.cancelarAutomaticas(id, "El bot está en pausa");
        d.evento(l, "BOT", l.botPausado ? "Bot en pausa: atiende una persona" : "Bot reactivado", u.nombre);
    }
    public record Ficha(@Size(max = 120) String nombre, @Pattern(regexp = "SIN_TIPO|COMPRADOR|VENDEDOR|ARRENDATARIO|ARRENDADOR|INVERSIONISTA") String tipo, @Size(max = 80) String zona, @DecimalMin("1000") BigDecimal presupuesto,
                        @Size(max = 80) String formaPago, @Size(max = 80) String plazo, @NotNull String etapa, @Size(max = 300) String motivo, long version) { }
    @PreAuthorize(OPERA) @PutMapping("/leads/{id}") public void ficha(@PathVariable Long id, @Valid @RequestBody Ficha x, @AuthenticationPrincipal Usuario u) {
        d.cerrojo();
        Lead l = mio(id, u);
        if (l.version != x.version) throw new IllegalStateException("Alguien cambió este cliente mientras lo editabas. Vuelve a abrirlo.");
        if (x.nombre != null && !x.nombre.isBlank()) clientes.findById(l.clienteId).orElseThrow().nombre = x.nombre.strip();
        if (x.tipo != null && !x.tipo.equals(l.tipo) || !Objects.equals(vacio(x.zona), l.zona) || (x.presupuesto == null ? l.presupuesto != null : l.presupuesto == null || x.presupuesto.compareTo(l.presupuesto) != 0)) d.evento(l, "DATOS", "Actualizó lo que busca", u.nombre);       // de aquí sale desde cuándo se sabe
        if (x.tipo != null) l.tipo = x.tipo;
        l.zona = vacio(x.zona); l.presupuesto = x.presupuesto; l.formaPago = vacio(x.formaPago); l.plazo = vacio(x.plazo);
        if (!x.etapa.equals(l.etapa)) {
            if (!ETAPAS.contains(x.etapa)) throw new IllegalArgumentException("Esa etapa no existe");
            if (x.etapa.equals("VISITA")) throw new IllegalArgumentException("Visita se acredita con el reporte de la visita");
            if (x.etapa.equals("PERDIDO") && vacio(x.motivo) == null) throw new IllegalArgumentException("Escribe el motivo: ningún caso se pierde sin motivo");
            if (l.cerrado() && leads.abierto(l.clienteId).isPresent()) throw new IllegalArgumentException("El cliente ya tiene otro caso abierto");
            d.evento(l, "ETAPA", l.etapa + " → " + x.etapa + (vacio(x.motivo) == null ? "" : ". " + x.motivo), u.nombre);
            l.etapa = x.etapa; l.etapaEn = d.reloj.ahora(); l.motivoCierre = l.cerrado() ? vacio(x.motivo) : null;
        }
        d.auditar(u, "FICHA", "lead " + id, x.etapa);
    }
    private static String vacio(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    // ---------- Tablero ----------
    @GetMapping("/tablero") public Map<String, Object> tablero(@AuthenticationPrincipal Usuario u) {
        List<Fila> todos = leads(u, false, null); Instant hoy = d.reloj.hoy();
        List<Fila> deHoy = (esAsesor(u) ? todos : filas(leads.recibidos(u.prueba, hoy))).stream().filter(l -> !l.llegoEn.isBefore(hoy)).toList();
        OptionalDouble min = deHoy.stream().filter(l -> l.atendidoEn != null && !l.de21).mapToLong(l -> Horario.minutos(l.llegoEn, l.atendidoEn)).average();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("llegaron", deHoy.size()); r.put("medibles", deHoy.stream().filter(l -> !l.de21).count()); r.put("atendidos", deHoy.stream().filter(l -> l.atendidoEn != null && !l.de21).count());
        r.put("esperan", todos.stream().filter(l -> !l.reparto.equals("ATENDIDO") && !List.of("GANADO", "PERDIDO").contains(l.etapa)).count());
        r.put("minutos", min.isPresent() ? Math.round(min.getAsDouble()) : null);
        Map<String, Long> cuantos = new HashMap<>();
        if (esAsesor(u)) todos.forEach(l -> cuantos.merge(l.etapa, 1L, Long::sum)); else leads.porEtapa(u.prueba).forEach(x -> cuantos.put((String) x[0], (Long) x[1]));
        r.put("etapas", ETAPAS.stream().map(e -> Map.of("etapa", e, "total", cuantos.getOrDefault(e, 0L), "detenidos", todos.stream().filter(l -> l.etapa.equals(e) && l.detenido).count())).toList());
        r.put("alertas", alertas.findByResueltaFalseOrderByUrgenteDescEnDesc().stream().filter(a -> a.leadId == null ? !u.prueba && List.of("ADMIN", "DIRECCION").contains(u.rol) : todos.stream().anyMatch(l -> l.id.equals(a.leadId))).limit(50).toList());
        r.put("abierto", Horario.abierto(d.reloj.mx())); r.put("whatsapp", wa.listo()); r.put("bot", d.botActivo());
        return r;
    }
    @PreAuthorize(MANDA) @PostMapping("/alertas/{id}/resolver") public void resolver(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { alertas.findById(id).ifPresent(a -> { if (a.leadId != null) mio(a.leadId, u); a.resuelta = true; d.auditar(u, "ALERTA_RESUELTA", "alerta " + id, a.tipo); }); }

    // ---------- Asesores, faltas y guardias ----------
    public record AsesorVista(Long id, String nombre, String telefono, String correo, String estado, boolean recibe, long recibidosHoy, long abiertos, List<Falta> faltas, String puesto, String foto, Gestion gestion) { }
    /** Solo Administración y Dirección lo ven. */
    public record Gestion(String whatsapp, Instant validado, boolean avisos, boolean haceGuardia, String observaciones, String externoId, String en21, Instant leido, Instant ultimaFicha) { }
    @GetMapping("/asesores") public List<AsesorVista> asesores(@AuthenticationPrincipal Usuario u) {
        LocalDate hoy = d.reloj.mx().toLocalDate(); Map<Long, List<Falta>> van = faltas.findByFechaAndQuitadaFalseOrderByIdAsc(hoy).stream().collect(Collectors.groupingBy(f -> f.asesorId)); Map<Long, long[]> n = new HashMap<>(); Map<String, String> fotos = new HashMap<>();
        jdbc.query("select a.id, (select count(*) from lead_evento e where e.asesor_id = a.id and e.tipo = 'ASIGNADO' and e.en >= ?), (select count(*) from lead l where l.asesor_id = a.id and l.etapa not in ('GANADO','PERDIDO')) from asesor a", r -> { n.put(r.getLong(1), new long[]{r.getLong(2), r.getLong(3)}); }, java.sql.Timestamp.from(d.reloj.hoy()));
        jdbc.query("select llave, datos->>'MemberPhotoURL' from espejo21 where tipo = 'Member' and retirado_en is null and datos->>'MemberPhotoURL' like 'https://%'", r -> { fotos.put(r.getString(1), r.getString(2)); });
        Map<String, String> miembros = new HashMap<>(); Map<Long, Instant> fichas = new HashMap<>(); boolean dirige = List.of("ADMIN", "DIRECCION").contains(u.rol);
        if (dirige) { miembros21().forEach(m -> miembros.put(m.get("clave"), m.get("nombre"))); jdbc.query("select asesor_id, max(en) from aviso_asesor where salida_id is not null and asesor_id is not null group by 1", r -> { fichas.put(r.getLong(1), r.getTimestamp(2).toInstant()); }); }
        return asesores.findAll().stream().filter(a -> a.prueba == u.prueba && (!esAsesor(u) || a.id.equals(u.asesorId))).sorted(Comparator.comparing(a -> a.nombre)).map(a -> new AsesorVista(a.id, a.nombre, a.telefono, a.correo, a.estado, a.recibe,
                n.get(a.id)[0], n.get(a.id)[1], van.getOrDefault(a.id, List.of()), a.puesto, a.externoId == null ? null : fotos.get(a.externoId), !dirige ? null : new Gestion(a.whatsapp, a.whatsappValidadoEn, a.avisos, a.haceGuardia, a.observaciones, a.externoId, a.externoId == null ? null : miembros.get(a.externoId), a.leidoEn, fichas.get(a.id)))).toList();
    }
    /** Las personas activas en 21Online, para ligar a cada asesor con la suya. */
    @PreAuthorize(DIRIGE) @GetMapping("/asesores/miembros21") public List<Map<String, String>> miembros21() { return jdbc.query("select llave, datos->>'MemberFullName' nombre from espejo21 where tipo = 'Member' and retirado_en is null and datos->>'MemberStatus' = 'Active' order by 2", (r, i) -> Map.of("clave", r.getString(1), "nombre", String.valueOf(r.getString(2)))); }
    @PreAuthorize(DIRIGE) @GetMapping("/asesores/{id}/asignaciones") public List<Map<String, Object>> asignaciones(@PathVariable Long id) {
        return jdbc.queryForList("select k.caso_id, coalesce(c.perfil->>'nombre', c.contacto, 'Termina en ' || right(c.telefono, 4)) cliente, case when k.asesor_id = ? then k.motivo else 'Pasó a otra persona' end motivo, k.estado, k.asignado_en, k.creado_en from piloto_canalizacion k join piloto_caso c on c.id = k.caso_id where not c.simulado and (k.asesor_id = ? or ? = any(k.relevados)) order by k.creado_en desc limit 30", id, id, id);
    }
    public record AsesorDatos(@NotBlank @Size(max = 120) String nombre, @Size(max = 30) String telefono, @Size(max = 200) String correo, @NotNull @Pattern(regexp = "ACTIVO|PAUSA|APAGADO") String estado, boolean recibe,
        @Size(max = 30) String whatsapp, Boolean validado, Boolean avisos, Boolean haceGuardia, @Size(max = 1000) String observaciones, @Size(max = 100) String externoId) { }
    @PreAuthorize(DIRIGE) @PostMapping("/asesores") public Map<String, Long> crearAsesor(@Valid @RequestBody AsesorDatos x, @AuthenticationPrincipal Usuario u) { return Map.of("id", poner(new Asesor(), x, u)); }
    @PreAuthorize(DIRIGE) @PutMapping("/asesores/{id}") public void cambiarAsesor(@PathVariable Long id, @Valid @RequestBody AsesorDatos x, @AuthenticationPrincipal Usuario u) { d.cerrojo(); poner(asesores.findById(id).orElseThrow(), x, u); }
    private Long poner(Asesor a, AsesorDatos x, Usuario u) {
        String tel = vacio(x.telefono) == null ? null : Coordinador.telefono(x.telefono);
        if (vacio(x.telefono) != null && tel == null) throw new IllegalArgumentException("Ese teléfono no es válido");
        if (tel != null && asesores.findByTelefono(tel).filter(o -> !o.id.equals(a.id)).isPresent()) throw new IllegalArgumentException("Otro asesor ya tiene ese teléfono");
        a.nombre = x.nombre.strip(); a.telefono = tel; a.correo = vacio(x.correo); a.recibe = x.recibe;
        if (!x.estado.equals(a.estado)) a.pausadoEl = x.estado.equals("PAUSA") ? d.reloj.mx().toLocalDate() : null;
        a.estado = x.estado;
        if (x.whatsapp != null) {
            String wa = x.whatsapp.isBlank() ? null : Coordinador.telefono(x.whatsapp); if (!x.whatsapp.isBlank() && wa == null) throw new IllegalArgumentException("Ese WhatsApp no es válido");
            if (wa != null && asesores.findAll().stream().anyMatch(o -> !o.id.equals(a.id) && (wa.equals(o.whatsapp) || wa.equals(o.telefono)))) throw new IllegalArgumentException("Otro asesor ya tiene ese WhatsApp");
            if (!Objects.equals(wa, a.whatsapp)) { a.whatsapp = wa; a.whatsappValidadoEn = null; d.auditar(u, "ASESOR_WHATSAPP", a.nombre, wa == null ? "Quitado" : "Termina en " + wa.substring(6)); }
        }
        if (x.validado != null) { if (x.validado && a.whatsapp == null) throw new IllegalArgumentException("Falta el WhatsApp de notificaciones"); if (x.validado != (a.whatsappValidadoEn != null)) a.whatsappValidadoEn = x.validado ? d.reloj.ahora() : null; }
        if (x.haceGuardia != null) a.haceGuardia = x.haceGuardia; if (x.observaciones != null) a.observaciones = x.observaciones.strip(); if (x.avisos != null) a.avisos = x.avisos;
        if (a.avisos && a.whatsappValidadoEn == null) throw new IllegalArgumentException("Para mandarle fichas, primero valide su WhatsApp");
        if (x.externoId != null && !Objects.equals(vacio(x.externoId), a.externoId)) {
            String k = vacio(x.externoId); if (k != null && miembros21().stream().noneMatch(m -> m.get("clave").equals(k))) throw new IllegalArgumentException("Esa persona no está activa en 21Online"); if (k != null && asesores.findAll().stream().anyMatch(o -> !o.id.equals(a.id) && k.equals(o.externoId))) throw new IllegalArgumentException("Otro asesor ya está ligado a esa persona de 21Online");
            d.auditar(u, "ASESOR_21ONLINE", a.nombre, (a.externoId == null ? "sin ligar" : a.externoId) + " → " + (k == null ? "sin ligar" : k)); a.externoId = k;
        }
        asesores.save(a); avisos.captadores(); d.auditar(u, "ASESOR", a.nombre, x.estado);
        return a.id;
    }
    @PreAuthorize(DIRIGE) @DeleteMapping("/faltas/{id}") public void quitarFalta(@PathVariable Long id, @AuthenticationPrincipal Usuario u) { motor.quitarFalta(id, u.nombre); d.auditar(u, "QUITAR_FALTA", "falta " + id, ""); }

    @Transactional @PreAuthorize(DIRIGE) @PostMapping("/asesores/{id}/reiniciar-faltas") public Map<String, Integer> reiniciarFaltas(@PathVariable Long id, @Valid @RequestBody Texto x, @AuthenticationPrincipal Usuario u) {
        if (asesores.findById(id).filter(a -> a.prueba == u.prueba).isEmpty()) throw new IllegalArgumentException("Ese asesor no existe");
        int n = motor.reiniciarFaltas(id, u.nombre); d.auditar(u, "REINICIAR_FALTAS", "asesor " + id, n + " faltas. " + x.texto.strip());
        return Map.of("quitadas", n);
    }
    @GetMapping("/guardias") public List<Guardia> guardias(@RequestParam LocalDate desde, @RequestParam LocalDate hasta, @AuthenticationPrincipal Usuario u) {
        if (hasta.isAfter(desde.plusDays(62))) throw new IllegalArgumentException("El periodo es demasiado largo");
        Set<Long> suyos = asesores.findAll().stream().filter(a -> a.prueba == u.prueba).map(a -> a.id).collect(Collectors.toSet());
        return guardias.findByFechaBetweenOrderByFechaAscInicioAscIdAsc(desde, hasta).stream().filter(g -> suyos.contains(g.asesorId)).toList();
    }
    public record GuardiaDatos(@NotNull Long asesorId, @NotNull LocalDate fecha, @NotNull LocalTime inicio, @NotNull LocalTime fin) { }
    @PreAuthorize(MANDA) @PostMapping("/guardias") public void guardia(@Valid @RequestBody GuardiaDatos x, @AuthenticationPrincipal Usuario u) {
        if (!x.inicio.isBefore(x.fin)) throw new IllegalArgumentException("La hora de fin debe ser posterior");
        if (Horario.cerrado(x.fecha)) throw new IllegalArgumentException("Ese día la oficina está cerrada");
        if (!Horario.cuenta(x.fecha, x.inicio, x.fin)) throw new IllegalArgumentException("Ese día la guardia es de 9:00 a " + Horario.finGuardia(x.fecha) + ": ese turno no recibiría a nadie");
        if (asesores.findById(x.asesorId).filter(a -> a.recibe && a.haceGuardia).isEmpty()) throw new IllegalArgumentException("Esa persona no está activa o no hace guardias");
        if (guardias.findByFechaOrderByInicioAscIdAsc(x.fecha).stream().anyMatch(g -> g.asesorId.equals(x.asesorId) && x.inicio.isBefore(g.fin) && g.inicio.isBefore(x.fin))) throw new IllegalArgumentException("Ese asesor ya tiene guardia a esa hora");
        Guardia g = new Guardia(); g.asesorId = asesores.findById(x.asesorId).orElseThrow().id; g.fecha = x.fecha; g.inicio = x.inicio; g.fin = x.fin;
        guardias.save(g); d.auditar(u, "GUARDIA", x.fecha.toString(), "asesor " + x.asesorId);
    }
    @PreAuthorize(MANDA) @DeleteMapping("/guardias/{id}") public void borrarGuardia(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        if (operaciones.de21(id)) throw new IllegalArgumentException("Ese turno viene de 21Online y volvería a aparecer: quítenlo allá o anoten una ausencia de esa persona");
        guardias.deleteById(id); d.auditar(u, "GUARDIA_BORRADA", "guardia " + id, ""); }

    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.asignacion.Guardias21 operaciones;

    // ---------- Propiedades ----------
    @PreAuthorize(MANDA) @PostMapping("/propiedades/{id}/fotos") public Map<String, String> subirFoto(@PathVariable Long id, @RequestParam org.springframework.web.multipart.MultipartFile archivo, @AuthenticationPrincipal Usuario u) throws java.io.IOException {
        Propiedad p = propiedades.findById(id).filter(x -> x.prueba == u.prueba).orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe"));
        String url = fotos.agregar(id, archivo.getBytes()); d.auditar(u, "FOTO", p.clave, "Subió una foto"); return Map.of("url", url);
    }
    /** Todas las fotos de una propiedad: las guardadas en Cloudinary y, mientras tanto, las del sitio. */
    @GetMapping("/propiedades/{id}/fotos") public List<String> fotos(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        return propiedades.findById(id).filter(p -> p.prueba == u.prueba).map(p -> fotos.de(id)).orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe"));
    }
    public record PropiedadDatos(@NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9-]+") String clave, @NotBlank @Size(max = 200) String titulo, @NotNull @Pattern(regexp = "VENTA|RENTA") String operacion, @NotBlank @Size(max = 60) String tipo,
                                 @NotBlank @Size(max = 120) String zona, @NotNull @Positive BigDecimal precio, @NotNull @Pattern(regexp = "BORRADOR|ACTIVA|EN_CONTRATO|PENDIENTE|CERRADA|CANCELADA") String estado,
                                 @Size(max = 600) String caracteristicas, @Size(max = 500) @Pattern(regexp = "|https://.+") String fichaUrl, Long captadorId,
                                 @Min(0) @Max(99) Integer recamaras, @DecimalMin("0") @DecimalMax("99") @Digits(integer = 2, fraction = 1) BigDecimal banos, @Positive @Digits(integer = 10, fraction = 2) BigDecimal superficieM2, @Size(max = 500) @Pattern(regexp = "|https://.+") String fotoUrl) { }
    @PreAuthorize(MANDA) @PutMapping("/propiedades") public void propiedad(@Valid @RequestBody PropiedadDatos x, @AuthenticationPrincipal Usuario u) { guardar(x); d.auditar(u, "PROPIEDAD", x.clave, x.estado); }
    @PreAuthorize(MANDA) @PostMapping("/propiedades/importar") public Map<String, Integer> importar(@Valid @RequestBody @Size(min = 1, max = 1000) List<@Valid PropiedadDatos> xs, @AuthenticationPrincipal Usuario u) {
        xs.forEach(this::guardar); d.auditar(u, "INVENTARIO", "propiedades", xs.size() + " registros"); return Map.of("total", xs.size());
    }
    private void guardar(PropiedadDatos x) {
        Propiedad p = propiedades.findByClaveIgnoreCase(x.clave.strip()).orElseGet(Propiedad::new);
        if (x.captadorId != null && !asesores.existsById(x.captadorId)) throw new IllegalArgumentException("El captador de " + x.clave + " no existe");
        p.clave = p.clave == null ? x.clave.strip() : p.clave; p.titulo = x.titulo.strip(); p.operacion = x.operacion; p.tipo = x.tipo.strip(); p.zona = x.zona.strip(); p.precio = x.precio; p.estado = x.estado;
        p.caracteristicas = x.caracteristicas == null ? "" : x.caracteristicas.strip(); p.fichaUrl = vacio(x.fichaUrl); p.captadorId = x.captadorId; p.recamaras = x.recamaras; p.banos = x.banos; p.superficieM2 = x.superficieM2; p.fotoUrl = vacio(x.fotoUrl); p.actualizadaEn = d.reloj.ahora();
        propiedades.saveAndFlush(p);
    }

    // ---------- Agenda ----------
    public record CitaVista(Cita cita, String cliente, String asesor, String propiedad) { }
    @GetMapping("/citas") public List<CitaVista> agenda(@RequestParam LocalDate desde, @RequestParam LocalDate hasta, @AuthenticationPrincipal Usuario u) {
        if (hasta.isAfter(desde.plusDays(62))) throw new IllegalArgumentException("El periodo es demasiado largo");
        List<Cita> cs = citasRepo.findByInicioBetweenOrderByInicioAsc(desde.atStartOfDay(Horario.ZONA).toInstant(), hasta.plusDays(1).atStartOfDay(Horario.ZONA).toInstant()).stream().filter(c -> !esAsesor(u) || c.asesorId.equals(u.asesorId)).toList();
        Map<Long, Fila> fs = filas(leads.findAllById(cs.stream().map(c -> c.leadId).toList())).stream().collect(Collectors.toMap(Fila::id, Function.identity()));
        Map<Long, String> as = asesores.findAll().stream().collect(Collectors.toMap(a -> a.id, a -> a.nombre));
        return cs.stream().filter(c -> fs.get(c.leadId).prueba == u.prueba).map(c -> new CitaVista(c, fs.get(c.leadId).cliente, as.get(c.asesorId), fs.get(c.leadId).propiedad)).toList();
    }
    public record CitaDatos(@NotNull Long leadId, @NotNull LocalDateTime inicio, @NotBlank @Size(max = 200) String lugar) { }
    @PreAuthorize(OPERA) @PostMapping("/citas") public Cita cita(@Valid @RequestBody CitaDatos x, @AuthenticationPrincipal Usuario u) { mio(x.leadId, u); return citas.proponer(x.leadId, x.inicio.atZone(Horario.ZONA).toInstant(), x.lugar.strip()); }
    @PreAuthorize(OPERA) @PostMapping("/citas/{id}/{accion}") public void moverCita(@PathVariable Long id, @PathVariable String accion, @AuthenticationPrincipal Usuario u) { mio(deCita(id), u); citas.cambiar(id, accion, u.nombre); }
    @PreAuthorize(OPERA) @PutMapping("/citas/{id}/reporte") public void reporte(@PathVariable Long id, @Valid @RequestBody Texto x, @AuthenticationPrincipal Usuario u) { mio(deCita(id), u); citas.reporte(id, x.texto.strip(), u.nombre); }
    private Long deCita(Long id) { return citasRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Esa visita no existe")).leadId; }

    // ---------- Configuración ----------
    @PreAuthorize(MANDA) @GetMapping("/integraciones") public Map<String, Object> integraciones(@AuthenticationPrincipal Usuario u) {
        Config.Whatsapp w = cfg.whatsapp(); List<String> faltan = new ArrayList<>();
        if (!w.enabled()) faltan.add("WHATSAPP_ENABLED");
        if (w.token().isBlank()) faltan.add("WHATSAPP_ACCESS_TOKEN"); if (w.phoneId().isBlank()) faltan.add("WHATSAPP_PHONE_NUMBER_ID"); if (w.verifyToken().isBlank()) faltan.add("WHATSAPP_VERIFY_TOKEN");
        if (w.appSecret().isBlank()) faltan.add("META_APP_SECRET"); if (w.version().isBlank()) faltan.add("META_GRAPH_API_VERSION");
        if (wa.sinLlave()) faltan.add("WHATSAPP_ACCESS_TOKEN (venció)");
        return Map.of("whatsapp", Map.of("listo", w.listo() && !wa.sinLlave(), "faltan", faltan, "soloNumeros", w.soloNumeros() == null ? 0 : w.soloNumeros().length), "redes", Map.of("listo", redes.listo(), "responde", redes.responde(), "faltan", redes.faltan()), "openai", Map.of("listo", cfg.openai().listo(), "faltan", faltaOpenai()), "cloudinary", fotos.estado(!u.prueba), "c21", c21.estado(!u.prueba));
    }
    List<String> faltaOpenai() {
        List<String> f = new ArrayList<>(); Config.Openai o = cfg.openai();
        if (!o.enabled()) f.add("OPENAI_ENABLED"); if (Config.vacio(o.apiKey())) f.add("OPENAI_API_KEY"); if (Config.vacio(o.modelo())) f.add("OPENAI_MODEL");
        return f;
    }
    @PreAuthorize(MANDA) @GetMapping("/ajustes") public List<Ajuste> ajustes() { return ajustes.findAll(org.springframework.data.domain.Sort.by("clave")); }
    public record Valor(@NotBlank @Size(max = 320) String valor) { }
    @PreAuthorize(DIRIGE) @PutMapping("/ajustes/{clave}") public void ajuste(@PathVariable String clave, @Valid @RequestBody Valor x, @AuthenticationPrincipal Usuario u) {
        Ajuste a = ajustes.findById(clave).orElseThrow(() -> new IllegalArgumentException("Ese ajuste no existe")); String v = x.valor.strip();
        boolean ok = List.of("bot_activo", "ia_acciones", "oficina_tarde", "faltas_institucionales", "aviso_tope_captador", "alertas_tecnicas", "seguimiento_negociacion").contains(clave) ? v.matches("si|no") : List.of("telefonos_equipo", "reportes_telefonos", "alertas_tecnicas_telefonos").contains(clave) ? v.matches("-|\\d{10}(, ?\\d{10})*") : clave.equals("guardia_telefono") ? v.matches("-|personal|\\d{10}") : clave.equals("whatsapp_institucional") ? v.matches("-|52[1-9]\\d{9}") : clave.equals("ia_tope_mes_usd") ? v.matches("1?[1-9]|10|20") : clave.endsWith("_recordatorios") ? v.matches("\\d{1,3}(,\\d{1,3})*") : clave.equals("saludo") || List.of("organizacion", "oficina", "moneda", "direccion_inversion", "direccion_quejas").contains(clave) && v.length() <= 200 || v.matches("[1-9]\\d{0,2}");
        if (!ok) throw new IllegalArgumentException("Ese valor no sirve para «" + a.nota + "»");
        String era = a.valor + " → " + v; d.auditar(u, "AJUSTE", clave, clave.contains("telefono") || clave.contains("whatsapp") ? era.replaceAll("\\d(?=\\d{4})", "•") : era); a.valor = v;
    }
    @PreAuthorize(DIRIGE) @GetMapping("/prompts") public List<Prompt> prompts() { return prompts.findAllByOrderByClaveAscVersionDesc().stream().filter(p -> !p.clave.equals("GENERAL")).toList(); }
    public record Borrador(@NotBlank @Size(max = 12000) String contenido) { }
    @PreAuthorize(DIRIGE) @PostMapping("/prompts/{clave}") public Map<String, Long> borrador(@PathVariable String clave, @Valid @RequestBody Borrador x, @AuthenticationPrincipal Usuario u) {
        int v = prompts.findFirstByClaveOrderByVersionDesc(clave).orElseThrow(() -> new IllegalArgumentException("Ese prompt no existe")).version;
        Prompt p = new Prompt(); p.clave = clave; p.version = v + 1; p.contenido = x.contenido; p.autor = u.nombre; p.en = d.reloj.ahora();
        return Map.of("id", prompts.save(p).id);
    }
    @PreAuthorize(DIRIGE) @PostMapping("/prompts/{id}/publicar") public void publicar(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Prompt p = prompts.findById(id).orElseThrow(() -> new IllegalArgumentException("Ese prompt no existe"));
        prompts.findByClaveAndPublicadoTrue(p.clave).ifPresent(x -> { x.publicado = false; prompts.saveAndFlush(x); });
        p.publicado = true; d.auditar(u, "PROMPT", p.clave, "versión " + p.version);
    }
    @PreAuthorize(DIRIGE) @GetMapping("/auditoria") public List<Auditoria> auditoria(@AuthenticationPrincipal Usuario u) { return u.prueba ? List.of() : auditorias.findTop200ByOrderByIdDesc(); }

    @PreAuthorize(DIRIGE) @GetMapping("/usuarios") public List<Usuario> usuarios(@AuthenticationPrincipal Usuario yo) { return yo.prueba ? List.of() : usuarios.findAll(org.springframework.data.domain.Sort.by("nombre")).stream().filter(u -> !u.prueba).toList(); }
    public record UsuarioDatos(@NotBlank @Email String correo, @NotBlank @Size(max = 120) String nombre, @NotNull @Pattern(regexp = "ADMIN|DIRECCION|OFICINA|ASESOR|CONSULTA|MARKETING") String rol, Long asesorId, boolean activo, @Size(min = 12, max = 72) String clave) { }
    /** Dirección da de alta a su equipo, pero no crea ni cambia administradores: así nadie se sube el rol. */
    @PreAuthorize(DIRIGE) @PutMapping("/usuarios") public void usuario(@Valid @RequestBody UsuarioDatos x, @AuthenticationPrincipal Usuario yo) {
        String correo = x.correo.strip().toLowerCase(); Usuario u = usuarios.findByCorreo(correo).orElseGet(Usuario::new);
        if (!yo.rol.equals("ADMIN") && (x.rol.equals("ADMIN") || "ADMIN".equals(u.rol))) throw new IllegalArgumentException("Solo un administrador puede crear o cambiar cuentas de administrador");
        if (u.id == null && x.clave == null) throw new IllegalArgumentException("Escribe una contraseña temporal de al menos 12 caracteres");
        if (x.rol.equals("ASESOR") && x.asesorId == null) throw new IllegalArgumentException("Elige a qué asesor corresponde");
        if (yo.id.equals(u.id) && (!x.activo || !x.rol.equals(yo.rol))) throw new IllegalArgumentException("No puedes quitarte tu propio acceso");
        u.correo = correo; u.nombre = x.nombre.strip(); u.rol = x.rol; u.asesorId = x.asesorId; u.activo = x.activo;
        if (x.clave != null) { u.clave = claves.encode(x.clave); u.debeCambiar = true; u.fallos = 0; u.bloqueadoHasta = null; }
        usuarios.saveAndFlush(u); sesiones.revocarDe(yo.id.equals(u.id) ? -1L : u.id); d.auditar(yo, "USUARIO", correo, x.rol);
    }

    @RestControllerAdvice
    public static class Errores {
        @ExceptionHandler(IllegalArgumentException.class) ResponseEntity<Map<String, String>> malo(IllegalArgumentException e) { return r(400, e.getMessage()); }
        @ExceptionHandler({IllegalStateException.class, org.springframework.dao.OptimisticLockingFailureException.class}) ResponseEntity<Map<String, String>> choque(Exception e) { return r(409, e instanceof IllegalStateException ? e.getMessage() : "Alguien más lo cambió. Vuelve a intentarlo."); }
        @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class) ResponseEntity<Map<String, String>> dato(Exception e) { return r(409, "Ese dato choca con otro registro"); }
        @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class) ResponseEntity<Map<String, String>> campos(org.springframework.web.bind.MethodArgumentNotValidException e) {
            return r(400, "Revisa: " + e.getFieldErrors().stream().map(f -> f.getField()).distinct().collect(Collectors.joining(", "))); }
        @ExceptionHandler(NoSuchElementException.class) ResponseEntity<Map<String, String>> nada(Exception e) { return r(404, "No existe"); }
        private static ResponseEntity<Map<String, String>> r(int c, String m) { return ResponseEntity.status(c).body(Map.of("error", m == null ? "No se pudo" : m)); }
    }
}
