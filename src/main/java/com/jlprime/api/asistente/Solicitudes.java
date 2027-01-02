package com.jlprime.api.asistente;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Lo que alguien pide o se anota por WhatsApp. Aquí solo se escribe en la tabla de solicitudes: registrar no aprueba, y nada de esto se ejecuta solo, tampoco cuando se encienda el robot. */
@Component
public class Solicitudes {
    static final Map<String, String> TIPOS = new LinkedHashMap<>();
    static { String[] x = {"RECORDATORIO", "Recordatorio", "TAREA", "Tarea", "INCIDENCIA", "Incidencia", "AYUDA", "Ayuda con un cliente", "SALIDA", "Salida o comida", "AUSENCIA", "Ausencia", "HORARIO", "Cambio de horario o descanso", "NO_PUEDO_ATENDER", "No puede atender a un prospecto", "OPERACION", "Cambio en 21Online", "OTRA", "Otra"}; for (int i = 0; i < x.length; i += 2) TIPOS.put(x[i], x[i + 1]); }
    /** Lo que es para la propia persona: no espera a Dirección. */
    static final Set<String> SUYAS = Set.of("RECORDATORIO", "TAREA");
    public record Solicitud(Long id, Long accesoId, String persona, String tipo, String detalle, Instant paraEl, Instant venceEn, String estado, String nota, String quien, Instant resueltaEn, Instant creadaEn) { }
    private final JdbcTemplate jdbc; private final Datos d;
    public Solicitudes(JdbcTemplate jdbc, Datos d) { this.jdbc = jdbc; this.d = d; }

    private static Instant i(Timestamp t) { return t == null ? null : t.toInstant(); }
    private List<Solicitud> lee(String donde, Object... con) { return jdbc.query("select s.*, case when s.estado = 'AVISADA' and exists (select 1 from asistente_envio v where v.solicitud_id = s.id and v.estado in ('RETENIDO','FALLIDO','CANCELADO')) then 'NO_ENVIADA' else s.estado end como, trim(a.nombre || ' ' || a.apellidos) persona from asistente_solicitud s join asistente_acceso a on a.id = s.acceso_id " + donde, (r, n) -> new Solicitud(r.getLong("id"), r.getLong("acceso_id"), r.getString("persona"), r.getString("tipo"), r.getString("detalle"), i(r.getTimestamp("para_el")), i(r.getTimestamp("vence_en")), r.getString("como"), r.getString("nota"), r.getString("quien"), i(r.getTimestamp("resuelta_en")), i(r.getTimestamp("creada_en"))), con); }
    /** acceso null: las de todos. Las pendientes van primero. */
    public List<Solicitud> ver(Long acceso, int max) { return lee("where cast(? as bigint) is null or s.acceso_id = ? order by s.estado = 'PENDIENTE' desc, s.id desc limit ?", acceso, acceso, max); }
    /** Las que esperan a Dirección. */
    public long porRevisar() { return jdbc.queryForObject("select count(*) from asistente_solicitud where estado = 'PENDIENTE' and tipo not in ('RECORDATORIO','TAREA')", Long.class); }

    /** Repetir lo mismo devuelve la que ya estaba. */
    Solicitud registrar(Long acceso, String tipo, String detalle, Instant para) {
        if (!TIPOS.containsKey(tipo)) throw new IllegalArgumentException("No reconozco ese tipo de solicitud"); String t = detalle == null ? "" : detalle.strip(); if (t.length() < 3) throw new IllegalArgumentException("Cuéntame un poco más para registrarla"); t = Formato.corta(t, 500); Instant ya = d.reloj.ahora();
        if (tipo.equals("RECORDATORIO") && para == null) throw new IllegalArgumentException("¿Para qué día y hora quieres el recordatorio?"); if (para != null && (para.isBefore(ya.minusSeconds(60)) || para.isAfter(ya.plus(Duration.ofDays(366))))) throw new IllegalArgumentException("Esa fecha ya pasó o está a más de un año");
        if (jdbc.queryForObject("select count(*) from asistente_solicitud where acceso_id = ? and creada_en >= ?", Integer.class, acceso, Timestamp.from(ya.minus(Duration.ofDays(1)))) >= 30) throw new IllegalArgumentException("Ya registraste 30 solicitudes en un día. Lo demás, en Salvia o con Dirección.");
        jdbc.update("insert into asistente_solicitud(acceso_id, tipo, detalle, para_el, vence_en, creada_en) values (?,?,?,?,?,?) on conflict do nothing", acceso, tipo, t, para == null ? null : Timestamp.from(para), tipo.equals("OPERACION") ? Timestamp.from(ya.plus(Duration.ofDays(1))) : null, Timestamp.from(ya));
        return lee("where s.acceso_id = ? and s.tipo = ? and s.detalle = ? and s.para_el is not distinct from ? and s.estado = 'PENDIENTE'", acceso, tipo, t, para == null ? null : Timestamp.from(para)).getFirst();
    }
    /** Solo la suya y solo si nadie la ha resuelto. */
    boolean cancelar(Long acceso, long id) { return jdbc.update("update asistente_solicitud set estado = 'CANCELADA', resuelta_en = ? where id = ? and acceso_id = ? and estado = 'PENDIENTE'", Timestamp.from(d.reloj.ahora()), id, acceso) > 0; }
    /** Una persona dice qué pasó con ella. Marcarla atendida no hace el cambio: dice que alguien ya lo hizo. */
    public void resolver(long id, boolean atendida, String nota, Usuario u) {
        vencer(); Solicitud s = lee("where s.id = ?", id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Esa solicitud no existe")); String n = nota == null || nota.isBlank() ? null : nota.strip(); if (!atendida && n == null) throw new IllegalArgumentException("Escribe por qué no procede");
        if (jdbc.update("update asistente_solicitud set estado = ?, nota = ?, quien = ?, resuelta_en = ? where id = ? and estado = 'PENDIENTE'", atendida ? "ATENDIDA" : "RECHAZADA", n, u.nombre, Timestamp.from(d.reloj.ahora()), id) == 0) throw new IllegalArgumentException("Esa solicitud ya no está pendiente");
        d.auditar(u, "ASISTENTE_SOLICITUD", TIPOS.get(s.tipo()) + " n.º " + id + " de " + s.persona(), (atendida ? "Atendida" : "Rechazada") + (n == null ? "" : ": " + n));
    }
    void vencer() { jdbc.update("update asistente_solicitud set estado = 'VENCIDA', resuelta_en = ? where estado = 'PENDIENTE' and vence_en < ?", Timestamp.from(d.reloj.ahora()), Timestamp.from(d.reloj.ahora())); }
    /** Los recordatorios que ya tocan. WhatsApp solo deja escribir a quien escribió en las últimas 24 horas: los demás esperan a que esa persona vuelva a escribir. */
    List<Solicitud> tocan() { Timestamp ya = Timestamp.from(d.reloj.ahora()); return lee("where s.estado = 'PENDIENTE' and s.tipo = 'RECORDATORIO' and s.para_el <= ? and exists (select 1 from asistente_entrada e where e.telefono = a.telefono and e.recibida_en > ?) order by s.para_el limit 50", ya, Timestamp.from(d.reloj.ahora().minusSeconds(86_000))); }
    /** Se marca y se encola juntos: un recordatorio nunca sale dos veces. */
    void avisar(Solicitud s) { Timestamp ya = Timestamp.from(d.reloj.ahora()); jdbc.update("with x as (update asistente_solicitud set estado = 'AVISADA', resuelta_en = ? where id = ? and estado = 'PENDIENTE' returning id, acceso_id) insert into asistente_envio(acceso_id, solicitud_id, telefono, cuerpo, huella, estado, no_antes, creado_en) select a.id, x.id, a.telefono, ?, 'aviso', 'PENDIENTE', ?, ? from x join asistente_acceso a on a.id = x.acceso_id", ya, s.id(), "⏰ Me pediste recordarte: " + s.detalle(), ya, ya); }
}
