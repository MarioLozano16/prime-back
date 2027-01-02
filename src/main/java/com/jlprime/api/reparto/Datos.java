package com.jlprime.api.reparto;

import com.jlprime.api.modelo.*;
import java.time.*;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Lo que comparten el motor, el bot y la API: ajustes, bitácora, alertas, buzón de salida y el cerrojo del reparto. */
@Component
public class Datos {
    public record Cambio() { }
    private final Repos.Ajustes ajustes; private final Repos.Eventos eventos; private final Repos.Alertas alertas;
    private final Repos.Salidas salidas; private final Repos.Auditorias auditorias; private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher bus; public final Reloj reloj; private final Instant corte;

    public Datos(Repos.Ajustes ajustes, Repos.Eventos eventos, Repos.Alertas alertas, Repos.Salidas salidas, Repos.Auditorias auditorias,
                 JdbcTemplate jdbc, ApplicationEventPublisher bus, Reloj reloj, @org.springframework.beans.factory.annotation.Value("${jlprime.corte-historico}") String corte) {
        this.corte = Instant.parse(corte);
        this.ajustes = ajustes; this.eventos = eventos; this.alertas = alertas; this.salidas = salidas;
        this.auditorias = auditorias; this.jdbc = jdbc; this.bus = bus; this.reloj = reloj;
    }

    /** Un solo cambio de reparto a la vez, aunque haya dos copias de la app encendidas. Dura lo que la transacción. */
    public void cerrojo() { jdbc.query("select pg_advisory_xact_lock(7117)", rs -> { }); }

    /** La última versión autorizada antes de las reglas nuevas. Lo que entró antes se consulta y se informa; Salvia no lo cambia ni lo vuelve a decidir. Sin fecha clara, se conserva. */
    public Instant corte() { return corte; }
    public boolean historico(Instant entro) { return entro == null || entro.isBefore(corte); }

    public String ajuste(String clave) { return ajustes.findById(clave).orElseThrow().valor; }
    public int numero(String clave) { return Integer.parseInt(ajuste(clave).trim()); }
    /** Hasta cuántos días atrás cuenta «su asesor», visto desde ese momento. Es el único lugar que lo decide. */
    public int diasDeCartera(Instant momento) { ZonedDateTime t = momento.atZone(Horario.ZONA); return (int) java.time.temporal.ChronoUnit.DAYS.between(t.minusMonths(numero("cartera_meses")), t); }
    /** Dirección pidió que la oficina se entere de lo que llega después de la guardia. */
    public boolean avisaTarde(ZonedDateTime t) { return Horario.tarde(t) && ajuste("oficina_tarde").equals("si"); }
    public int[] numeros(String clave) { return java.util.Arrays.stream(ajuste(clave).split(",")).map(String::trim).filter(s -> !s.isEmpty()).mapToInt(Integer::parseInt).toArray(); }
    /** Mientras la IA está conversando, ella pide el reparto; si tarda más de 90 segundos, corre solo. */
    public boolean turnoReciente(Long lead) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from turno where lead_id = ? and estado = 'PENDIENTE' and creado_en > ?)", Boolean.class, lead, java.sql.Timestamp.from(reloj.ahora().minusSeconds(90))));
    }
    /** El saludo que escribió dirección, si dejó uno. */
    public java.util.Optional<String> saludo() { return java.util.Optional.of(ajuste("saludo").strip()).filter(s -> !s.equals("-")); }
    public boolean botActivo() { return ajuste("bot_activo").equals("si"); }

    public void evento(Lead l, String tipo, String detalle, String autor) {
        LeadEvento e = new LeadEvento();
        e.leadId = l.id; e.asesorId = l.asesorId; e.tipo = tipo; e.detalle = detalle; e.autor = autor; e.en = reloj.ahora();
        eventos.save(e); bus.publishEvent(new Cambio());
    }
    /** Está en un descanso o ausencia por horas. No pierde su guardia ni lo que ya tiene; solo no recibe nuevos. */
    public boolean descansa(long asesor, java.time.Instant en) { var t = java.sql.Timestamp.from(en); return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor_pausa where asesor_id = ? and desde <= ? and coalesce(hasta, 'infinity') > ?)", Boolean.class, asesor, t, t)); }
    public boolean conAcceso(String telefono) { return telefono != null && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asistente_acceso where right(telefono, 10) = ?)", Boolean.class, telefono)); }
    /** Dirección lo marcó ausente hoy o fuera del reparto. */
    public boolean ausente(long asesor) { var hoy = java.sql.Date.valueOf(reloj.mx().toLocalDate()); return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor_reparto where asesor_id = ? and (participa is false or ausente_desde <= ? and coalesce(ausente_hasta, 'infinity'::date) >= ?))", Boolean.class, asesor, hoy, hoy)); }
    /** Lo que le impide una visita en ese rato: un descanso o algo de su calendario de 21Online, si lo compartió. */
    public boolean ocupado(long asesor, java.time.Instant inicio, java.time.Instant fin) {
        var a = java.sql.Timestamp.from(inicio); var b = java.sql.Timestamp.from(fin);
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor_pausa where asesor_id = ? and desde < ? and coalesce(hasta, 'infinity') > ?) or exists(select 1 from cita21 where asesor_id = ? and inicio < ? and fin > ?)", Boolean.class, asesor, b, a, asesor, b, a));
    }
    /** Una sola alerta abierta por motivo y cliente. */
    public void alerta(Lead l, String tipo, String texto, boolean urgente) {
        if (alertas.existsByLeadIdAndTipoAndResueltaFalse(l.id, tipo)) return;
        if (jdbc.update("insert into alerta(lead_id, asesor_id, tipo, texto, urgente, en) values (?, ?, ?, ?, ?, ?) on conflict do nothing", l.id, l.asesorId, tipo, texto, urgente, java.sql.Timestamp.from(reloj.ahora())) > 0) bus.publishEvent(new Cambio());
    }
    /** Como mucho una al día por cliente, aunque alguien ya la haya dado por vista. */
    public void alertaDeHoy(Lead l, String tipo, String texto, boolean urgente) { if (!alertas.existsByLeadIdAndTipoAndEnGreaterThanEqual(l.id, tipo, reloj.hoy())) alerta(l, tipo, texto, urgente); }
    /** Sin ninguna guardia en dos semanas nadie ha cargado el calendario: no es lo mismo que un día sin guardia. */
    public boolean calendarioCargado(boolean prueba) {
        LocalDate hoy = reloj.mx().toLocalDate();
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from guardia g join asesor a on a.id = g.asesor_id where a.prueba = ? and g.fecha between ? and ?)", Boolean.class, prueba, hoy.minusDays(7), hoy.plusDays(7)));
    }
    /** Avisos del sistema, sin cliente: uno por motivo y por día. */
    public void alertaDelDia(String tipo, String texto) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where lead_id is null and tipo = ? and en >= ?)", Boolean.class, tipo, java.sql.Timestamp.from(reloj.hoy())))) return;
        jdbc.update("update alerta set resuelta = true where lead_id is null and tipo = ? and not resuelta and en < ?", tipo, java.sql.Timestamp.from(reloj.hoy()));       // la de hoy reemplaza a la de ayer
        if (jdbc.update("insert into alerta(tipo, texto, urgente, en, dia) values (?, ?, true, ?, ?) on conflict do nothing", tipo, texto, java.sql.Timestamp.from(reloj.ahora()), java.sql.Date.valueOf(reloj.mx().toLocalDate())) > 0) bus.publishEvent(new Cambio());
    }
    /** Un aviso por cada cosa que pasó, sin cliente. */
    public long aviso(String tipo, String texto) { return avisa(tipo, texto, false); }
    public long urgente(String tipo, String texto) { return avisa(tipo, texto, true); }
    private long avisa(String tipo, String texto, boolean urgente) { Alerta a = new Alerta(); a.tipo = tipo; a.texto = texto; a.urgente = urgente; a.en = reloj.ahora(); alertas.saveAndFlush(a); bus.publishEvent(new Cambio()); return a.id; }
    /** El asesor que ya atiende a este teléfono en 21Online, si consta. */
    public java.util.Optional<Long> cartera(String telefono) { return telefono == null ? java.util.Optional.empty() : jdbc.queryForList("select asesor_id from cartera where telefono = ?", Long.class, telefono).stream().findFirst(); }
    /** Lo que el sistema avisó y ya se arregló solo. */
    public void resolver(String tipo) { if (jdbc.update("update alerta set resuelta = true where lead_id is null and tipo = ? and not resuelta", tipo) > 0) bus.publishEvent(new Cambio()); }
    public void resolver(Lead l, String tipo) { if (jdbc.update("update alerta set resuelta = true where lead_id = ? and tipo = ? and not resuelta", l.id, tipo) > 0) bus.publishEvent(new Cambio()); }
    public void auditar(Usuario u, String accion, String objeto, String detalle) {
        Auditoria a = new Auditoria();
        a.usuarioId = u == null ? null : u.id; a.quien = u == null ? "sistema" : u.nombre;
        a.accion = accion; a.objeto = objeto; a.detalle = detalle; a.en = reloj.ahora();
        auditorias.save(a);
    }
    private Salida salida(Lead l, String telefono, String tipo, String cuerpo, String uso, Map<String, Object> extra, boolean automatica, int venceMin) {
        Salida s = new Salida();
        s.leadId = l.id; s.telefono = telefono; s.tipo = tipo; s.cuerpo = cuerpo; s.uso = uso; s.extra = extra; s.automatica = automatica;
        s.creadaEn = s.noAntes = reloj.ahora(); s.venceEn = s.creadaEn.plusSeconds(venceMin * 60L);
        return s;
    }
    /** El dispositivo de guardia, si los avisos van ahí. */
    public java.util.Optional<String> guardia() { return java.util.Optional.of(ajuste("guardia_telefono").strip()).filter(t -> t.matches("\\d{10}")); }
    /** A dónde se le avisa a un asesor: al dispositivo de guardia. Sin él no se usa su teléfono personal: queda sin canal y dirección se entera. */
    private String telefono(Asesor a) {
        if (a.prueba || ajuste("guardia_telefono").strip().equals("personal")) return a.telefono == null ? "" : a.telefono;
        return guardia().orElseGet(() -> { alertaDelDia("SIN_TELEFONO_DE_GUARDIA", "Falta el WhatsApp del dispositivo de guardia: los avisos a los asesores no están saliendo. Se pone en Ajustes, en «guardia_telefono»."); return ""; });
    }
    public Salida alAsesor(Lead l, Asesor a, String uso, String plantilla, java.util.List<String> parametros, String cuerpo, Map<String, String> botones) {
        if (!a.prueba && guardia().isPresent()) {                // un solo dispositivo para todos: cada aviso dice de quién es
            parametros = new java.util.ArrayList<>(parametros); int i = plantilla.equals("lista_leads_asesor") ? 1 : 0; parametros.set(i, parametros.get(i) + " (para " + a.nombre + ")");
            cuerpo = "Para " + a.nombre + ". " + cuerpo;
        }
        Salida s = salida(l, telefono(a), "PLANTILLA", cuerpo, uso,
                Map.of("plantilla", plantilla, "parametros", parametros, "botones", botones), true, 30);
        s.para = "ASESOR"; s.asesorId = a.id;
        bus.publishEvent(new Cambio());
        return salidas.save(s);
    }
    /** Mensaje libre: solo cuando el asesor acaba de tocar un botón, que abre sus 24 horas. */
    public void textoAlAsesor(Lead l, Asesor a, String cuerpo) {
        Salida s = salida(l, telefono(a), "TEXTO", !a.prueba && guardia().isPresent() ? "*Para " + a.nombre + "*\n" + cuerpo : cuerpo, "INFORMATIVO", null, true, 30);
        s.para = "ASESOR"; s.asesorId = a.id; salidas.save(s);
    }
    /** Por el número interno, al WhatsApp que validó Dirección. Se vuelve a revisar antes de salir. */
    public Salida alInterno(Asesor a, String plantilla, java.util.List<String> parametros, String cuerpo) {
        Salida s = new Salida(); s.para = "ASESOR"; s.asesorId = a.id; s.telefono = a.whatsapp; s.tipo = "PLANTILLA"; s.cuerpo = cuerpo; s.uso = com.jlprime.api.piloto.Avisos.USO; s.extra = Map.of("plantilla", plantilla, "parametros", parametros); s.automatica = true;
        s.creadaEn = s.noAntes = reloj.ahora(); s.venceEn = s.creadaEn.plusSeconds(3600); return salidas.saveAndFlush(s);
    }
    /** Al captador que llegó a su máximo del día: a quién no le llegó, sin datos del cliente. Apagado hasta que Dirección lo apruebe. */
    public void avisaTope(Asesor a, String clave) {
        if (a == null || a.prueba || !a.avisos || a.whatsappValidadoEn == null || !ajuste("aviso_tope_captador").equals("si")) return; int n = numero("captador_tope_dia");
        alInterno(a, "aviso_tope_captador", java.util.List.of("" + n, clave), "Hoy ya recibiste " + n + " clientes por tus propiedades, que es el máximo del día. Un cliente que preguntó por la " + clave + " pasa a la guardia.");
    }
    /** Lo que escribió el cliente mientras lo atiende una persona, a su asesor. Fuera de sus 24 horas va como plantilla. */
    public void reenviar(Lead l, Asesor a, Cliente c, String texto) {
        String t = texto.replaceAll("\\s+", " ").strip(), dice = "«" + (t.length() <= 500 ? t : t.substring(0, 499) + "…") + "»";
        if (a.entranteEn != null && a.entranteEn.isAfter(reloj.ahora().minus(java.time.Duration.ofHours(23)))) textoAlAsesor(l, a, c.nombre + ": " + dice + "\n\nResponde a este mensaje y se lo entrego.");
        else alAsesor(l, a, "INFORMATIVO", "resumen_cliente", java.util.List.of(c.nombre, dice + " Responde a este mensaje y se lo entrego."), c.nombre + ": " + dice, Map.of());
    }
    public Salida alCliente(Lead l, Cliente c, String tipo, String cuerpo, String uso, Map<String, Object> extra, boolean automatica) {
        String canal = tipo.equals("PLANTILLA") ? "WHATSAPP" : c.ultimoCanal;      // las plantillas solo existen en WhatsApp
        Salida s = salida(l, c.destino(canal), tipo, cuerpo, uso, extra, automatica, automatica ? 30 : 60); s.canal = canal;
        s.para = "CLIENTE"; s.clienteId = c.id;
        bus.publishEvent(new Cambio());
        return salidas.save(s);
    }
}
