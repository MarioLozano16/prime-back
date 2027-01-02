package com.jlprime.api.web;

import com.jlprime.api.reparto.*;
import com.jlprime.api.tv.Piso;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Lo que pasa ahora, para Dirección. Cada cifra sale de un hecho registrado; lo que no consta se dice «no se sabe», nunca «hecho». Solo lee. */
@RestController
public class Operacion {
    public enum Va { CONFIRMADA, PENDIENTE, FALLIDA, SUSPENDIDA, DESCONOCIDO, REQUIERE }
    public record Asunto(String nombre, String nota, String ruta, Map<Va, Long> cuantos) { }
    private static final Logger log = LoggerFactory.getLogger(Operacion.class);
    private final JdbcTemplate jdbc; private final Reloj reloj; private final Piso piso; private final Estado estado;
    public Operacion(JdbcTemplate jdbc, Reloj reloj, Piso piso, Estado estado) { this.jdbc = jdbc; this.reloj = reloj; this.piso = piso; this.estado = estado; }

    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
    @GetMapping("/api/v1/direccion/operacion") public List<Asunto> ver() { return asuntos(); }
    /** Sin revisar sesión: quien lo llama desde dentro ya comprobó el permiso. */
    public List<Asunto> asuntos() {
        Timestamp dia = Timestamp.from(reloj.ahora().minus(Duration.ofDays(1))), hoy = Timestamp.from(reloj.hoy()), pasado = Timestamp.from(reloj.hoy().plus(Duration.ofDays(2)));
        return List.of(
            intenta("Prospectos recientes", "/bandeja", () -> { var t = piso.ver(); var m = new EnumMap<Va, Long>(Va.class); t.cuantos().forEach((e, n) -> m.merge(va(e), n, Long::sum)); return new Object[]{"Hoy llegaron " + t.hoy() + ". Confirmada: ya los atiende una persona", m}; }),
            intenta("Reparto en 21Online", "/asignaciones", () -> new Object[]{"Últimas 24 horas, contra las reglas de la oficina", cuenta("select case when acerto then 'CONFIRMADA' when not acerto then 'REQUIERE' else 'DESCONOCIDO' end, count(*) from asignacion where entro_en >= ? and estado <> 'CANCELADO' group by 1", dia)}),
            intenta("Fichas a asesores", "/inteligencia/piloto", () -> new Object[]{"Últimas 24 horas. Confirmada: WhatsApp dice que le llegó", cuenta("select case when a.error is not null or s.estado in ('FALLIDA','SIN_CANAL') then 'FALLIDA' when s.estado in ('ENTREGADA','LEIDA') then 'CONFIRMADA' when s.estado in ('PENDIENTE','ENVIANDO') then 'PENDIENTE' when s.estado = 'CANCELADA' then 'SUSPENDIDA' else 'DESCONOCIDO' end, count(*) from aviso_asesor a left join salida s on s.id = a.salida_id where a.en >= ? group by 1", dia)}),
            intenta("Órdenes del robot", "/asignaciones", () -> new Object[]{"Últimas 24 horas y lo que sigue abierto. Suspendida: solo se simuló", cuenta("select case when estado = 'CONFIRMADA' then 'CONFIRMADA' when estado = 'ERROR' then 'FALLIDA' when estado in ('SIMULADA','CANCELADA') then 'SUSPENDIDA' else 'PENDIENTE' end, count(*) from robot_operacion where en >= ? or estado in ('PENDIENTE','EJECUTANDO','VERIFICANDO') group by 1", dia)}),
            intenta("Visitas de hoy y mañana", "/agenda", () -> new Object[]{"Las agendadas en Salvia", cuenta("select case when c.estado in ('CONFIRMADA','REALIZADA') then 'CONFIRMADA' when c.estado = 'PROPUESTA' then 'PENDIENTE' when c.estado = 'CANCELADA' then 'SUSPENDIDA' else 'REQUIERE' end, count(*) from cita c join lead l on l.id = c.lead_id join cliente k on k.id = l.cliente_id where not k.prueba and c.inicio >= ? and c.inicio < ? group by 1", hoy, pasado)}),
            intenta("Guardia de hoy", "/asesores?ver=guardias", this::guardia),
            intenta("Avisos sin resolver", "/#alertas", () -> new Object[]{"Requiere a alguien: los urgentes", cuenta("select case when a.urgente then 'REQUIERE' else 'PENDIENTE' end, count(*) from alerta a left join lead l on l.id = a.lead_id left join cliente k on k.id = l.cliente_id where not a.resuelta and not coalesce(k.prueba, false) group by 1")}),
            intenta("Conexiones", "/ajustes?ver=integraciones", this::conexiones));
    }
    private static Va va(Piso.Estado e) { return switch (e) { case ATENCION, ACEPTADO -> Va.CONFIRMADA; case DIRECCION, POR_VENCER, SIN_ASESOR -> Va.REQUIERE; default -> Va.PENDIENTE; }; }
    private Object[] guardia() {
        var t = piso.ver(); var hoy = t.guardias().hoy(); var m = new EnumMap<Va, Long>(Va.class); hoy.forEach(x -> m.merge(x.descansa() ? Va.SUSPENDIDA : Va.CONFIRMADA, 1L, Long::sum)); if (hoy.isEmpty() && !t.hoyCierra()) m.put(Va.REQUIERE, 1L);
        return new Object[]{t.hoyCierra() ? "Hoy no se abre" : hoy.isEmpty() ? "Nadie tiene turno hoy" : String.join(", ", hoy.stream().map(x -> x.nombre() + " " + x.desde() + "–" + x.hasta() + (x.descansa() ? " (descansa)" : "")).toList()), m};
    }
    @SuppressWarnings("unchecked") private Object[] conexiones() {
        var m = new EnumMap<Va, Long>(Va.class); var mal = new ArrayList<String>();
        for (Estado.Pieza p : (List<Estado.Pieza>) estado.leer().get("piezas")) { Va v = switch (p.estado()) { case CONECTADO -> Va.CONFIRMADA; case ATRASADO -> Va.PENDIENTE; case FALLA -> Va.FALLIDA; case APAGADO -> Va.SUSPENDIDA; case SIN_COMPROBAR -> Va.DESCONOCIDO; default -> Va.REQUIERE; }; m.merge(v, 1L, Long::sum); if (v == Va.FALLIDA || v == Va.REQUIERE) mal.add(p.nombre()); }
        return new Object[]{mal.isEmpty() ? "Ninguna pide atención" : "Revisar: " + String.join(", ", mal), m};
    }
    private Map<Va, Long> cuenta(String sql, Object... con) { var m = new EnumMap<Va, Long>(Va.class); jdbc.query(sql, r -> { m.put(Va.valueOf(r.getString(1)), r.getLong(2)); }, con); return m; }
    /** Si una parte no se puede leer, las demás se ven y esa dice que no se sabe. */
    @SuppressWarnings("unchecked") private static Asunto intenta(String nombre, String ruta, Supplier<Object[]> lee) {
        try { Object[] x = lee.get(); return new Asunto(nombre, (String) x[0], ruta, (Map<Va, Long>) x[1]); } catch (RuntimeException e) { log.warn("Operación: no se pudo leer «{}»", nombre, e); return new Asunto(nombre, "No se pudo leer", ruta, Map.of(Va.DESCONOCIDO, 1L)); }
    }
}
