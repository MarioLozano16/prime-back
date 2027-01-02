package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Destino21;
import com.jlprime.api.reparto.Datos;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Asignar en 21Online por la conexión oficial que exista. La puerta es Robot21; sin su servicio, nada pasa de aquí.
 * Revisa antes y después, ordena una sola vez y, si no sabe qué ocurrió, solo vuelve a mirar: nunca repite la orden.
 */
@Component
public class Ejecutor {
    private static final Duration APARTADO = Duration.ofMinutes(2);
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Control control; private final Destino21 destino; private final Repos.Asesores asesores; private final Datos d; private final Operaciones mas;
    public Ejecutor(JdbcTemplate jdbc, TransactionTemplate tx, Control control, Destino21 destino, Repos.Asesores asesores, Datos d, Operaciones mas) { this.mas = mas; this.jdbc = jdbc; this.tx = tx; this.control = control; this.destino = destino; this.asesores = asesores; this.d = d; }
    private record Orden(long id, String lead, String estado, Long asesor, String actual, String telefono) { }

    /** Por qué no se puede asignar desde aquí; null si se puede. */
    public String falta() { return destino.falta() != null ? destino.falta() : control.detenido() ? "Está puesto el paro de emergencia" : control.activo("pausa") ? "El robot está en pausa" : !control.ejecuta() ? "La asignación en 21Online está apagada" : null; }
    /** Lo que quedó a medias al salir de un modo que escribe: si nunca se pidió, vuelve a la lista; si ya se había pedido, lo confirma una persona. */
    void suelta() {
        for (var x : jdbc.queryForList("update asignacion set estado = case when ejecuciones = 0 then 'EJECUCION_NO_DISPONIBLE' else 'REQUIERE_REVISION' end, detalle = case when ejecuciones = 0 then 'Se detuvo antes de pedir el cambio' else 'Se detuvo sin confirmar el cambio: revísenlo en 21Online' end, apartado_hasta = null where estado in ('PENDIENTE_EJECUCION','ASIGNANDO','VERIFICANDO') and (apartado_hasta is null or apartado_hasta <= ?) returning id, estado, detalle", Timestamp.from(d.reloj.ahora()))) Supervision.evento(jdbc, d, ((Number) x.get("id")).longValue(), (String) x.get("estado"), (String) x.get("detalle"), "sistema");
    }
    String conexion() { return destino.falta(); }
    public void ordenar(long id, String quien) {
        String f = falta(); if (f != null) throw new IllegalArgumentException(f); if (historico("select entro_en from asignacion where id = ?", id)) throw new IllegalArgumentException(Operaciones.HISTORICO); Timestamp ya = Timestamp.from(d.reloj.ahora());
        if (jdbc.update("update asignacion set estado = 'PENDIENTE_EJECUCION', ordenada_en = ?, ordenada_por = ?, clave_operacion = ? where id = ? and estado = 'EJECUCION_NO_DISPONIBLE' and ejecuciones = 0 and asesor_id is not null", ya, quien, UUID.randomUUID().toString(), id) == 0) throw new IllegalArgumentException("Ese caso ya no está pendiente de asignar");
        Supervision.evento(jdbc, d, id, "ORDEN", "Pidió asignarlo en 21Online", quien);
    }
    private boolean historico(String sql, Object x) { return d.historico(jdbc.queryForList(sql, Timestamp.class, x).stream().findFirst().map(Timestamp::toInstant).orElse(null)); }
    public void vuelta() { for (int i = 0; i < 20 && falta() == null && uno(); i++) { } }

    /** Aparta un caso para que otra copia de Salvia no lo tome. Uno que quedó a medias ya no se ordena: se verifica. */
    boolean uno() {
        Instant ahora = d.reloj.ahora(); Orden o = tx.execute(t -> jdbc.query("update asignacion a set estado = case when a.estado = 'PENDIENTE_EJECUCION' then 'ASIGNANDO' else 'VERIFICANDO' end, apartado_hasta = ? where id = (select id from asignacion where estado in ('PENDIENTE_EJECUCION','ASIGNANDO','VERIFICANDO') and (apartado_hasta is null or apartado_hasta <= ?) order by ordenada_en limit 1 for update skip locked) returning a.id, a.lead_key, a.estado, a.asesor_id, a.actual_key, a.ordenada_en, (select (telefonos21(e.datos))[1] from espejo21 e where e.tipo = 'Lead' and e.llave = a.lead_key)",
            (r, i) -> new Orden(r.getLong(1), r.getString(2), r.getTimestamp(6).toInstant().isBefore(ahora.minus(Duration.ofMinutes(control.numero("caducidad_minutos")))) && r.getString(3).equals("ASIGNANDO") ? "CADUCO" : r.getString(3), r.getLong(4), r.getString(5), r.getString(7)), Timestamp.from(ahora.plus(APARTADO)), Timestamp.from(ahora)).stream().findFirst().orElse(null));
        if (o == null) return false; if (o.estado.equals("CADUCO")) { fin(o, "CANCELADO", "Pasó demasiado tiempo: hay que volver a decidir"); return true; }
        Asesor a = asesores.findById(o.asesor).orElseThrow(); Destino21.Expediente x;
        try { x = ver(o); } catch (Destino21.Error e) { if (!e.reintentar) fin(o, "REQUIERE_REVISION", "No se pudo mirar en 21Online: " + e.getMessage()); else if (o.estado.equals("VERIFICANDO")) sinConfirmar(o, ahora, e.getMessage()); else espera(o, "PENDIENTE_EJECUCION", e.getMessage()); return true; }
        if (x == null) { fin(o, "REQUIERE_REVISION", "Ya no aparece en 21Online"); return true; }
        if (a.id.equals(x.asesorId())) { fin(o, "RESPONSABLE_CONFIRMADO", "21Online confirma que lo tiene " + a.nombre); if (o.estado.equals("VERIFICANDO")) conversacion(o, a); return true; }
        if (o.estado.equals("VERIFICANDO")) { sinConfirmar(o, ahora, "Todavía no se confirma"); return true; }
        Asesor era = o.actual == null ? null : asesores.findAll().stream().filter(z -> o.actual.equals(z.externoId)).findFirst().orElse(null);
        if (x.atiende() || !Objects.equals(x.asesorId(), era == null ? null : era.id)) { fin(o, x.atiende() ? "CAMBIO_MANUAL_CONFIRMADO" : "CAMBIO_RESPONSABLE_DETECTADO", x.atiende() ? "Una persona ya lo atiende: no se toca" : "Cambió de responsable antes: se respeta"); return true; }
        if (falta() != null || jdbc.update("update asignacion set ejecuciones = ejecuciones + 1 where id = ? and ejecuciones = 0 and estado = 'ASIGNANDO'", o.id) == 0) { espera(o, "VERIFICANDO", "Se detuvo antes de asignar"); return true; }
        try { destino.asignar(o.lead, o.actual, a); }
        catch (Destino21.Error e) {
            if (!e.nada) espera(o, "VERIFICANDO", "No se sabe si 21Online lo cambió: se va a comprobar"); else if (e.reintentar) { jdbc.update("update asignacion set ejecuciones = 0 where id = ?", o.id); espera(o, "PENDIENTE_EJECUCION", e.getMessage()); } else fin(o, "REQUIERE_REVISION", "No se hizo: " + e.getMessage()); return true;
        } catch (RuntimeException e) { espera(o, "VERIFICANDO", "No se sabe si 21Online lo cambió: se va a comprobar"); return true; }
        try { x = ver(o); } catch (Destino21.Error e) { x = null; }
        if (x != null && a.id.equals(x.asesorId())) { fin(o, "RESPONSABLE_CONFIRMADO", "21Online confirma que lo tiene " + a.nombre); conversacion(o, a); } else espera(o, "VERIFICANDO", "Se pidió el cambio; falta que 21Online lo confirme"); return true;
    }
    /** Mover al prospecto suele llevarse su conversación: se comprueba y, solo si se quedó atrás, se transfiere. */
    private void conversacion(Orden o, Asesor a) { var m = new LinkedHashMap<String, String>(); m.put("de", o.actual); m.put("a", a.externoId); mas.pedir(Operaciones.Tipo.TRANSFERIR, o.lead, m, Robot.QUIEN); }
    private void sinConfirmar(Orden o, Instant ahora, String detalle) { if (jdbc.queryForObject("select ordenada_en < ? from asignacion where id = ?", Boolean.class, Timestamp.from(ahora.minus(Duration.ofMinutes(15))), o.id)) fin(o, "ERROR_DEFINITIVO", "No se pudo confirmar: revísenlo en 21Online. No se vuelve a intentar"); else espera(o, "VERIFICANDO", detalle); }
    /** Quien llegó por Instagram o Messenger no tiene teléfono: se mira en su página. */
    private Destino21.Expediente ver(Orden o) {
        if (o.telefono == null) { String k = destino.responsable(o.lead); Asesor a = k == null ? null : asesores.findAll().stream().filter(z -> k.equals(z.externoId)).findFirst().orElse(null); return new Destino21.Expediente(o.lead, null, a == null ? null : a.id, a == null ? k : a.nombre, k != null && k.startsWith("?") || Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from canal_conversacion c join canal_mensaje m on m.conversacion = c.id where c.lead_key = ? and m.autor in ('PERSONA','DUDA'))", Boolean.class, o.lead)), List.of()); }
        return destino.buscar(o.telefono).stream().filter(x -> x.id().equals(o.lead)).findFirst().orElse(null);
    }
    private void espera(Orden o, String estado, String detalle) { jdbc.update("update asignacion set estado = ?, detalle = ?, apartado_hasta = ? where id = ?", estado, detalle, Timestamp.from(d.reloj.ahora().plus(APARTADO)), o.id); Supervision.evento(jdbc, d, o.id, estado, detalle, "sistema"); }
    private void fin(Orden o, String estado, String detalle) { Timestamp ya = Timestamp.from(d.reloj.ahora()); jdbc.update("update asignacion set estado = ?, detalle = ?, apartado_hasta = null, verificado_en = ?, resuelto_en = ? where id = ?", estado, detalle, ya, ya, o.id); Supervision.evento(jdbc, d, o.id, estado, detalle, "sistema"); }
}
