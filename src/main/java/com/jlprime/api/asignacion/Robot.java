package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * El robot que corregiría en 21Online lo que se repartió mal. No decide a quién le toca (eso es de Decisor, con reglas fijas y sin IA) ni toca 21Online (eso es de Ejecutor, por Destino21).
 * Solo dice cuándo se puede actuar y sobre cuáles. Sin autorización escrita de 21Online y sin una conexión para hacerlo, no hay forma de encenderlo.
 */
@Component
public class Robot {
    public enum Modo { DESACTIVADO, SUPERVISION, SIMULACION, APROBACION, AUTOMATICO }
    static final String QUIEN = "Robot";
    /** Más viejo que esto ya pudo atenderse: lo decide una persona. */
    private static final Duration FRESCO = Duration.ofHours(24);
    /** shortcut: límites fijos; pasarlos a Control si Dirección pide otros con el robot ya trabajando. */
    private static final int POR_VUELTA = 5, FALLAS = 3;
    /** Inequívoco: comprobado, con destino claro, sin que nadie lo haya movido, recién llegado, sin negociación, sin otro igual y sin que una persona haya opinado distinto. */
    private static final String CLAROS = "select a.id, t.nombre from asignacion a join asesor t on t.id = a.asesor_id join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key and e.retirado_en is null where a.estado = 'EJECUCION_NO_DISPONIBLE' and a.ejecuciones = 0 and a.certeza = 'ALTA' and 'AUTOMATIZABLE' = any(a.motivos) and not 'POSIBLE_DUPLICADO' = any(a.motivos) and lower(coalesce(e.datos->>'Stage', '')) in ('nuevo','unassigned') and a.revisada_por is null "
        + "and not exists (select 1 from piloto_canalizacion k join piloto_caso c on c.id = k.caso_id and c.prueba = k.prueba where not c.simulado and right(c.telefono, 10) = any(telefonos21(e.datos)) and k.creado_en > a.entro_en - interval '2 days') and not exists (select 1 from asignacion_revision v where v.asignacion_id = a.id and v.que <> 'INCIDENCIA') and a.detectado_en >= ? and a.entro_en >= ? ";
    private static final String CUENTA = "select count(evaluado_en) analizados, count(*) filter (where acerto) correctas, count(*) filter (where not acerto) incorrectas, count(*) filter (where estado = 'RESPONSABLE_CONFIRMADO' and ejecuciones > 0) por_robot, count(*) filter (where not acerto and ejecuciones = 0 and estado in ('RESPONSABLE_CONFIRMADO','CAMBIO_RESPONSABLE_DETECTADO','CAMBIO_MANUAL_CONFIRMADO')) por_otros, count(*) filter (where estado = 'REQUIERE_REVISION') a_revision, count(*) filter (where estado = 'INFORMACION_INSUFICIENTE') sin_evidencia, "
        + "count(*) filter (where estado = 'ERROR_DEFINITIVO') fallas, count(*) filter (where estado = 'EJECUCION_NO_DISPONIBLE') pendientes, count(*) filter (where estado in ('PENDIENTE_EJECUCION','ASIGNANDO','VERIFICANDO')) en_curso, count(*) filter (where exists (select 1 from asignacion_evento v where v.asignacion_id = a.id and v.tipo = 'SIMULACION')) simuladas, round(avg(extract(epoch from resuelto_en - ordenada_en) / 60) filter (where estado = 'RESPONSABLE_CONFIRMADO' and ejecuciones > 0), 1) minutos from asignacion a where entro_en >= ? and entro_en < ?";
    private final JdbcTemplate jdbc; private final Control control; private final Ejecutor ejecutor; private final Datos d; private final Operaciones mas; private volatile Instant ultima; private int ausente;
    public Robot(JdbcTemplate jdbc, Control control, Ejecutor ejecutor, Datos d, Operaciones mas) { this.mas = mas; this.jdbc = jdbc; this.control = control; this.ejecutor = ejecutor; this.d = d; }

    private record Requisito(String que, boolean listo) { }
    private List<Requisito> requisitos() {
        return List.of(new Requisito("Autorización escrita de 21Online registrada", !control.valor("autorizacion").equals("-")), new Requisito("Conexión para cambiar asignaciones en 21Online", ejecutor.conexion() == null), new Requisito("Permiso para escribir en el servidor de Salvia", control.servidor()), new Requisito("Sin paro de emergencia", !control.detenido()));
    }
    private boolean observando() { return control.observando(); }
    private Instant desde() { return jdbc.query("select max(en) from asignacion_cambio where clave = 'modo'", (r, i) -> r.getTimestamp(1)).stream().filter(Objects::nonNull).findFirst().map(Timestamp::toInstant).orElse(Instant.EPOCH); }

    @Transactional public void cambiar(Modo m, String motivo, boolean enterado, Usuario u) {
        d.cerrojo(); String era = control.valor("modo"); if (era.equals(m.name())) return; boolean escribe = Control.ESCRIBE.contains(m.name());
        if (escribe) requisitos().stream().filter(x -> !x.listo).findFirst().ifPresent(x -> { throw new IllegalArgumentException("Todavía no se puede. Falta: " + x.que); });
        if (observando() && !enterado && (escribe || m == Modo.DESACTIVADO)) throw new IllegalArgumentException("La supervisión de 14 días sigue en curso: confirmen que lo saben para continuar");
        control.cambiar("sombra", m == Modo.DESACTIVADO ? "no" : "si", motivo, u.nombre); if (!control.valor("modo").equals(m.name())) control.anota("modo", control.valor("modo"), m.name(), motivo, u.nombre);
        d.auditar(u, "ROBOT_MODO", era + " → " + m, motivo);
    }
    @Transactional public void autorizar(String documento, Usuario u) { control.anota("autorizacion", control.valor("autorizacion"), documento, "Cubre automatizaciones, sesión abierta y cambio de asignaciones", u.nombre); d.auditar(u, "ROBOT_AUTORIZACION", "21Online", documento); }

    /** En cualquier modo: cinco vueltas seguidas sin su servidor, o la sesión que ya servía y se cerró. */
    private void conexion() {
        var s = mas.servicio(); if (!Boolean.TRUE.equals(s.get("configurado"))) return; boolean conectado = Boolean.TRUE.equals(s.get("conectado")), sesion = conectado && s.get("falta") != null && s.get("ultimaBuena") != null; ausente = conectado ? 0 : ausente + 1;
        if (ausente >= 5) d.alertaDelDia("ROBOT_SIN_CONEXION", "El servidor del robot de 21Online no responde. Lo pendiente se conserva; mientras tanto los cambios se hacen a mano"); else if (conectado) d.resolver("ROBOT_SIN_CONEXION");
        if (sesion && !control.detenido()) d.alertaDelDia("ROBOT_SIN_SESION", "El robot dejó de entrar a 21Online: " + s.get("falta") + ". Lo pendiente se conserva"); else if (conectado && s.get("falta") == null) d.resolver("ROBOT_SIN_SESION");
    }
    /** Cada minuto. Repetirla no repite nada: la orden es única por prospecto y la guarda Ejecutor. */
    public void vuelta() {
        conexion(); ultima = d.reloj.ahora(); String m = control.valor("modo"); if (control.activo("pausa")) return;
        if (!Control.ESCRIBE.contains(m)) { ejecutor.suelta(); mas.suelta(); if (m.equals("SIMULACION")) for (var x : claros(200)) if (jdbc.queryForObject("select count(*) from asignacion_evento where asignacion_id = ? and tipo = 'SIMULACION'", Integer.class, x.get("id")) == 0) Supervision.evento(jdbc, d, (long) x.get("id"), "SIMULACION", "Se lo habría pasado a " + x.get("nombre") + ". No se cambió nada", QUIEN); return; }
        String falta = ejecutor.falta(); if (falta != null) { d.alertaDelDia("ROBOT_DETENIDO", "El robot de asignaciones no puede trabajar: " + falta); return; }
        if (m.equals("AUTOMATICO")) for (var x : claros(POR_VUELTA)) ejecutor.ordenar((long) x.get("id"), QUIEN);
        ejecutor.vuelta(); mas.vuelta();
        Timestamp retoma = jdbc.queryForObject("select coalesce(max(en), 'epoch') from asignacion_cambio where clave in ('pausa','modo')", Timestamp.class);
        if (jdbc.queryForObject("select (select count(*) from asignacion where estado = 'ERROR_DEFINITIVO' and resuelto_en > ?) + (select count(*) from robot_operacion where estado = 'ERROR' and resuelto_en > ?)", Integer.class, retoma, retoma) >= FALLAS) { control.cambiar("pausa", "si", FALLAS + " cambios sin confirmar", QUIEN); d.alertaDelDia("ROBOT_EN_PAUSA", "El robot de asignaciones se puso en pausa solo: 21Online no confirmó " + FALLAS + " cambios. Revísenlos antes de reanudarlo"); }
    }
    /** Solo con una lectura reciente de 21Online, y solo lo que llegó después de encender el modo: nunca corrige lo acumulado. */
    private List<Map<String, Object>> claros(int n) {
        Instant ya = d.reloj.ahora(); if (jdbc.queryForObject("select count(*) from espejo21_estado where tipo = 'Lead' and bien_en >= ?", Integer.class, Timestamp.from(ya.minus(Campana.SIN_LECTURA))) == 0) return List.of();
        return jdbc.queryForList(CLAROS + "order by a.id limit " + n, Timestamp.from(desde()), Timestamp.from(ya.minus(FRESCO).isBefore(d.corte()) ? d.corte() : ya.minus(FRESCO)));
    }

    public Map<String, Object> ver() {
        Instant ya = d.reloj.ahora(), mes = ya.minus(Duration.ofDays(30)); var m = new LinkedHashMap<String, Object>(); m.put("modo", control.valor("modo")); m.put("pausa", control.valor("pausa").equals("si")); m.put("detenido", control.detenido()); m.put("observando", observando()); m.put("requisitos", requisitos()); m.put("autorizacion", control.valor("autorizacion")); m.put("falta", ejecutor.falta()); m.put("operaciones", mas.ver()); m.put("servicio", mas.servicio());
        m.put("vuelta", ultima); m.put("leido", jdbc.query("select bien_en from espejo21_estado where tipo = 'Lead'", (r, i) -> r.getTimestamp(1)).stream().filter(Objects::nonNull).findFirst().orElse(null)); m.put("lecturas", control.leidoEsteMes()); m.put("tope", control.numero("api_mes")); m.put("cuentas", cuenta(mes, ya)); m.put("periodos", periodos(mes, ya));
        m.put("historial", jdbc.queryForList("select v.asignacion_id id, v.tipo, v.texto, v.quien, v.en from asignacion_evento v where v.tipo in ('ORDEN','SIMULACION','PENDIENTE_EJECUCION','VERIFICANDO','RESPONSABLE_CONFIRMADO','ERROR_DEFINITIVO','CANCELADO') order by v.id desc limit 30")); m.put("cambios", jdbc.queryForList("select clave, antes, despues, motivo, quien, en from asignacion_cambio where clave in ('modo','pausa','emergencia','autorizacion','operaciones') order by id desc limit 20")); return m;
    }
    private Map<String, Object> cuenta(Instant a, Instant b) { return jdbc.queryForMap(CUENTA, Timestamp.from(a), Timestamp.from(b)); }
    /** Lo que pasó en cada modo, por separado: lo que reparte 21Online solo no se mezcla con lo que corrigió el robot. */
    private List<Map<String, Object>> periodos(Instant desde, Instant ya) {
        var xs = jdbc.query("select antes, despues, en from asignacion_cambio where clave = 'modo' and en >= ? order by id", (r, i) -> new Object[]{r.getString(1), r.getString(2), r.getTimestamp(3).toInstant()}, Timestamp.from(desde)); var ys = new ArrayList<Map<String, Object>>(); Instant a = desde; String modo = xs.isEmpty() ? control.valor("modo") : (String) xs.getFirst()[0];
        for (var x : xs) { ys.add(periodo(modo, a, (Instant) x[2])); modo = (String) x[1]; a = (Instant) x[2]; } ys.add(periodo(modo, a, ya)); return ys.reversed();
    }
    private Map<String, Object> periodo(String modo, Instant a, Instant b) { var m = new LinkedHashMap<String, Object>(); m.put("modo", modo); m.put("desde", a); m.put("hasta", b); m.putAll(cuenta(a, b)); return m; }
}
