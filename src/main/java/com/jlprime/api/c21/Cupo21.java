package com.jlprime.api.c21;

import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** El cupo de consultas a 21Online: 120 por minuto por credencial y 100,000 al mes por oficina. Se aparta en la base antes de preguntar, así que vale entre reinicios y entre dos copias de Salvia. */
@Component
public class Cupo21 {
    /** De menos a más apretado. */
    public enum Nivel { NORMAL, REVISAR, REDUCIR, PRIORIZAR, RESERVA, ESENCIAL, SUSPENDIDO; public boolean desde(Nivel n) { return compareTo(n) >= 0; } }
    public record Uso(long hoy, long van, long tope, int porciento, Long promedio, Long alCierre, Nivel nivel, Instant pausa) { }
    public record Recurso(String recurso, long lecturas, long fallidas, long reintentos) { }
    /** Minutos de reloj: dos seguidos caben en cualquier ventana de 60 segundos, así que nunca pasan de 120. */
    static final int POR_MINUTO = 60;
    private final JdbcTemplate jdbc; private final TransactionTemplate aparte; private final Reloj reloj;
    public Cupo21(JdbcTemplate jdbc, PlatformTransactionManager m, Reloj reloj) { this.jdbc = jdbc; this.reloj = reloj; aparte = new TransactionTemplate(m); aparte.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW); }      // lo gastado se cuenta aunque la lectura se deshaga

    private java.sql.Date hoy() { return java.sql.Date.valueOf(reloj.mx().toLocalDate()); }
    /** Aparta una consulta. Devuelve cuántos milisegundos hay que esperar si el minuto ya se llenó; cero: adelante. */
    long reserva(String recurso, boolean reintento) {
        return aparte.execute(t -> {
            Instant ahora = reloj.ahora(), minuto = ahora.truncatedTo(ChronoUnit.MINUTES); var c = jdbc.queryForMap("select minuto, van, pausa_hasta from c21_cupo for update");
            if (c.get("pausa_hasta") instanceof Timestamp p && p.toInstant().isAfter(ahora)) throw new Cliente21.Error("21Online pidió esperar: se reanuda solo");
            if (uso().nivel == Nivel.SUSPENDIDO) throw new Cliente21.Error("Se acabó el cupo de consultas del mes: se reanuda el día 1");
            int van = c.get("minuto") instanceof Timestamp m && m.toInstant().equals(minuto) ? (int) c.get("van") : 0; if (van >= POR_MINUTO) return Math.max(1, Duration.between(ahora, minuto.plusSeconds(60)).toMillis());
            jdbc.update("update c21_cupo set minuto = ?, van = ?", Timestamp.from(minuto), van + 1);
            jdbc.update("insert into c21_consumo(dia, lecturas) values (?, 1) on conflict (dia) do update set lecturas = c21_consumo.lecturas + 1", hoy()); detalle(recurso, 1, 0, reintento ? 1 : 0); return 0L;
        });
    }
    private void detalle(String recurso, int lecturas, int fallidas, int reintentos) { jdbc.update("insert into c21_consumo_detalle as c values (?, ?, ?, ?, ?) on conflict (dia, recurso) do update set lecturas = c.lecturas + excluded.lecturas, fallidas = c.fallidas + excluded.fallidas, reintentos = c.reintentos + excluded.reintentos", hoy(), recurso, lecturas, fallidas, reintentos); }
    void mal(String recurso) { aparte.executeWithoutResult(t -> detalle(recurso, 0, 1, 0)); }
    /** La credencial no se suma al cupo. */
    void pase(boolean bien) { aparte.executeWithoutResult(t -> detalle("PASE", 1, bien ? 0 : 1, 0)); }
    /** Lo que pide 21Online al decir que esperemos vale para todas las lecturas y sobrevive a un reinicio. */
    void pausa(Duration cuanto, String motivo) { aparte.executeWithoutResult(t -> jdbc.update("update c21_cupo set pausa_hasta = ?, pausa_motivo = ?", Timestamp.from(reloj.ahora().plus(cuanto)), motivo)); }

    /** Lo que contó Salvia; el número oficial solo lo tiene 21Online. Al cierre: lo que va más el ritmo de los últimos siete días completos por los días que faltan. */
    public Uso uso() {
        LocalDate dia = reloj.mx().toLocalDate();
        return jdbc.queryForObject("select coalesce(sum(lecturas) filter (where dia = ?), 0), coalesce(sum(lecturas) filter (where dia >= ?), 0), round(avg(lecturas) filter (where dia < ? and dia >= ?)), (select valor::bigint from asignacion_control where clave = 'api_mes'), (select pausa_hasta from c21_cupo) from c21_consumo where dia >= ?", (r, i) -> {
            long hoy = r.getLong(1), van = r.getLong(2), tope = r.getLong(4); Long ritmo = r.getObject(3) == null ? null : r.getLong(3), cierre = ritmo == null ? null : van + Math.max(0, ritmo - hoy) + ritmo * (dia.lengthOfMonth() - dia.getDayOfMonth());
            int p = (int) (van * 100 / tope); Timestamp pausa = r.getTimestamp(5); return new Uso(hoy, van, tope, p, ritmo, cierre, nivel(p, cierre == null ? null : (int) (cierre * 100 / tope)), pausa == null || !pausa.toInstant().isAfter(reloj.ahora()) ? null : pausa.toInstant());
        }, hoy(), java.sql.Date.valueOf(dia.withDayOfMonth(1)), hoy(), java.sql.Date.valueOf(dia.minusDays(7)), java.sql.Date.valueOf(dia.minusDays(31)));
    }
    /** El porcentaje manda, pero también cuánto falta del mes: ir al 80 % el día 30 no es problema y al 40 % el día 5 sí. */
    static Nivel nivel(int usado, Integer alCierre) {
        Nivel n = usado >= 100 ? Nivel.SUSPENDIDO : usado >= 95 ? Nivel.ESENCIAL : usado >= 90 ? Nivel.RESERVA : usado >= 85 ? Nivel.PRIORIZAR : usado >= 75 ? Nivel.REDUCIR : usado >= 60 ? Nivel.REVISAR : Nivel.NORMAL;
        if (alCierre == null || usado >= 95) return n; if (alCierre > 100 && !n.desde(Nivel.REDUCIR)) return Nivel.REDUCIR; return alCierre <= 90 && n.desde(Nivel.REVISAR) ? Nivel.REVISAR : n;
    }
    public List<Recurso> recursos() { return jdbc.query("select recurso, sum(lecturas), sum(fallidas), sum(reintentos) from c21_consumo_detalle where dia >= ? group by 1 order by 2 desc, 1", (r, i) -> new Recurso(r.getString(1), r.getLong(2), r.getLong(3), r.getLong(4)), java.sql.Date.valueOf(reloj.mx().toLocalDate().withDayOfMonth(1))); }
}
