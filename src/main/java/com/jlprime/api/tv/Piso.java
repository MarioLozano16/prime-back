package com.jlprime.api.tv;

import com.jlprime.api.asignacion.Canales;
import com.jlprime.api.piloto.Canalizador;
import com.jlprime.api.reparto.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Lo que está pasando ahora con los prospectos recientes, para la televisión. Cada estado sale de un hecho registrado (quién lo tiene en 21Online, quién escribió, qué botón pulsó el asesor); lo que no consta no se afirma.
 * Solo nombres abreviados: ni teléfonos, ni mensajes, ni presupuesto, ni el motivo por el que algo llegó a Dirección.
 */
@Component
public class Piso {
    private static final Duration FRESCO = Duration.ofSeconds(12), RECIEN = Duration.ofMinutes(5), DIA = Duration.ofHours(24), PENDIENTE = Duration.ofDays(7); private static final int CABEN = 24;
    /** En el orden en que se enseñan: primero lo que necesita a alguien. */
    public enum Estado { DIRECCION, POR_VENCER, SIN_ASESOR, NUEVO, REASIGNADO, ASIGNADO, ACEPTADO, PERFILANDO, CENTURIONSITO, ATENCION }
    /** van y total: minutos del plazo que corre; vacíos si no corre ninguno. */
    public record Vivo(String id, String nombre, String canal, String asesor, String operacion, String zona, Instant entrada, Estado estado, boolean reasignado, Long van, Long total) { }
    public record Turno(String nombre, String desde, String hasta, boolean ahora, boolean descansa) { }
    public record Guardias(List<Turno> hoy, LocalDate siguiente, List<Turno> proximas) { }
    public record Todo(boolean abierta, boolean hoyCierra, Instant abre, long hoy, Map<Estado, Long> cuantos, List<Vivo> vivos, Guardias guardias) { }

    private final JdbcTemplate jdbc; private final Datos d; private final Canalizador canalizador; private final Canales canales; private Todo ultimo; private Instant de = Instant.EPOCH, fallo = Instant.EPOCH;
    public Piso(JdbcTemplate jdbc, Datos d, Canalizador canalizador, Canales canales) { this.jdbc = new JdbcTemplate(jdbc.getDataSource()); this.jdbc.setQueryTimeout(8); this.d = d;       // una pantalla nunca ocupa la base: si tarda, se corta y se queda con lo último
        this.canalizador = canalizador; this.canales = canales; }

    /** La misma lectura para todas las televisiones. Si falla, descansa un minuto: cada pantalla se queda con lo último que tenía. */
    public synchronized Todo ver() {
        Instant ya = d.reloj.ahora(); if (ultimo != null && !ya.isBefore(de) && ya.isBefore(de.plus(FRESCO))) return ultimo;
        if (!ya.isBefore(fallo) && ya.isBefore(fallo.plusSeconds(60))) throw new IllegalStateException("La lectura en vivo falló hace menos de un minuto");
        try { ultimo = arma(ya); } catch (RuntimeException e) { fallo = ya; throw e; } de = ya; return ultimo;
    }
    private Todo arma(Instant ya) {
        ZonedDateTime mx = d.reloj.mx(); Map<Long, long[]> casos = canalizador.plazos(); Map<String, long[]> redes = canales.plazos(); String entro = Pantalla.fecha("l.datos->>'OriginalEntryTimestamp'");
        List<Vivo> son = jdbc.query("""
            select x.llave, x.quien, x.entro, x.datos->>'Stage' stage, x.datos->>'FirstName' nombre, x.datos->>'LastName' apellido, x.datos->>'ContactMedium' medio, m.datos->>'MemberFullName' asesora, p.datos->>'OperationType' operacion, coalesce(nullif(p.datos->>'SubdivisionName', ''), p.datos->>'City') zona,
              c.id caso, c.estado caso_estado, c.saludado, c.perfil->>'operacion' busca, coalesce(jsonb_exists_any(c.perfil, array['operacion','tipo_inmueble','zona','presupuesto']), false) perfila,
              k.estado entrega, k.quien entrega_a, coalesce(k.avisos, 0) avisos, coalesce(k.aceptado_en, f.aceptado_en) acepto, coalesce(cardinality(k.relevados), 0) relevos,
              exists(select 1 from piloto_mensaje s where s.caso_id = c.id and s.autor = 'PERSONA' and s.en > x.entro - interval '1 hour') or exists(select 1 from canal_conversacion q join canal_mensaje s on s.conversacion = q.id where q.lead_key = x.llave and s.autor = 'PERSONA' and s.en > x.entro - interval '1 hour') persona,
              exists(select 1 from espejo21_cambio v where v.tipo = 'Lead' and v.llave = x.llave and v.campo = 'RESPONSABLE' and v.antes is not null and v.despues is not null) cambio,
              exists(select 1 from canal_vencido v join asignacion a on a.id = v.asignacion_id where a.lead_key = x.llave and v.miembro = x.quien) vencido
            from (select l.llave, l.datos, l.telefonos, l.datos->>'AssignedMemberKey' quien, ENTRO entro from espejo21 l where l.tipo = 'Lead' and l.retirado_en is null and l.visto_desde > ?) x
            left join espejo21 m on m.tipo = 'Member' and m.llave = x.quien left join espejo21 p on p.tipo = 'Property' and p.llave = x.datos->>'InterestListingKey'
            left join lateral (select * from piloto_caso c where not c.simulado and right(c.telefono, 10) = any(x.telefonos) order by c.desde desc limit 1) c on true
            left join piloto_canalizacion k on k.caso_id = c.id and k.prueba = c.prueba
            left join lateral (select max(f.aceptado_en) aceptado_en from ficha_canal f join asesor a on a.id = f.asesor_id where f.lead_key = x.llave and a.externo_id = x.quien) f on true
            where x.entro > ? or c.estado = 'ENTREGADO' and k.estado <> 'ATENCION_HUMANA'""".replace("ENTRO", entro), (r, i) -> vivo(r, ya, casos, redes), ts(ya.minus(PENDIENTE)), ts(ya.minus(DIA)))
            .stream().filter(Objects::nonNull).sorted(Comparator.comparing(Vivo::estado).thenComparing(Vivo::entrada, Comparator.reverseOrder()).thenComparing(Vivo::id)).toList();
        Map<Estado, Long> cuantos = new EnumMap<>(Estado.class); for (Estado e : Estado.values()) cuantos.put(e, 0L); son.forEach(v -> cuantos.merge(v.estado, 1L, Long::sum));
        Long hoy = jdbc.queryForObject("select count(*) from espejo21 l where l.tipo = 'Lead' and l.retirado_en is null and l.visto_desde > ? and " + entro + " >= ?", Long.class, ts(ya.minus(PENDIENTE)), ts(d.reloj.hoy()));
        return new Todo(Horario.abierto(mx), Horario.cerrado(mx.toLocalDate()), Horario.abierto(mx) ? null : Horario.abre(mx).toInstant(), hoy, cuantos, son.stream().limit(CABEN).toList(), guardias(mx));
    }
    private static Vivo vivo(ResultSet r, Instant ya, Map<Long, long[]> casos, Map<String, long[]> redes) throws SQLException {
        String etapa = Pantalla.etapa(r.getString("stage")), caso = r.getString("caso_estado"), entrega = r.getString("entrega"), quien = r.getString("quien"); if (etapa.startsWith("cerrado") || "BAJA".equals(caso)) return null;
        long[] p = caso == null ? redes.get(r.getString("llave")) : casos.get(r.getLong("caso")); boolean entregado = "ENTREGADO".equals(caso), cambio = r.getBoolean("cambio") || r.getInt("relevos") > 0; Instant entro = r.getTimestamp("entro").toInstant();
        Estado e = r.getBoolean("persona") || "HUMANO".equals(caso) || "ATENCION_HUMANA".equals(entrega) || !etapa.equals("nuevo") && !etapa.equals("otro") ? Estado.ATENCION
            : r.getBoolean("vencido") || entregado && ("ERROR_ASIGNACION".equals(entrega) || r.getInt("avisos") > 0 || "Dirección".equals(r.getString("entrega_a"))) ? Estado.DIRECCION
            : p != null && p[0] * 10 >= p[1] * 7 ? Estado.POR_VENCER
            : "IA".equals(caso) && r.getBoolean("saludado") ? r.getBoolean("perfila") ? Estado.PERFILANDO : Estado.CENTURIONSITO
            : r.getTimestamp("acepto") != null ? Estado.ACEPTADO
            : entro.isAfter(ya.minus(RECIEN)) ? Estado.NUEVO
            : quien == null || entregado && ("PENDIENTE_ASIGNACION".equals(entrega) || "ASIGNACION_EN_PROCESO".equals(entrega)) ? Estado.SIN_ASESOR
            : cambio ? Estado.REASIGNADO : Estado.ASIGNADO;
        String asesor = e == Estado.SIN_ASESOR || e == Estado.CENTURIONSITO || e == Estado.PERFILANDO || quien == null ? null : r.getString("asesora") == null ? "Por confirmar" : Pantalla.limpio(Pantalla.corto(r.getString("asesora")));
        return new Vivo(r.getString("llave"), Pantalla.abreviado(r.getString("nombre"), r.getString("apellido")), Pantalla.limpio(r.getString("medio")), asesor, operacion(r.getString("operacion"), r.getString("busca")), Pantalla.limpio(r.getString("zona")), entro, e, cambio, p == null ? null : p[0], p == null ? null : p[1]);
    }
    private static String operacion(String de21, String dijo) { return "ForSale".equals(de21) ? "Compra" : "ForLease".equals(de21) ? "Renta" : dijo == null ? null : dijo.toLowerCase(Locale.ROOT).contains("rent") ? "Renta" : dijo.toLowerCase(Locale.ROOT).matches(".*(compr|vent).*") ? "Compra" : null; }
    /** Las de hoy y, si ya terminaron o no hay, las del siguiente día que tenga. */
    private Guardias guardias(ZonedDateTime mx) {
        LocalDate hoy = mx.toLocalDate(); LocalDate sigue = jdbc.queryForObject("select min(g.fecha) from guardia g join asesor a on a.id = g.asesor_id and not a.prueba where g.fecha > ? and g.fecha <= ?", LocalDate.class, hoy, hoy.plusDays(14));
        return new Guardias(turnos(hoy, mx), sigue, sigue == null ? List.of() : turnos(sigue, null));
    }
    private List<Turno> turnos(LocalDate dia, ZonedDateTime ya) {
        return jdbc.query("select a.id, a.nombre, g.inicio, g.fin from guardia g join asesor a on a.id = g.asesor_id and not a.prueba where g.fecha = ? order by g.inicio, a.nombre", (r, i) -> {
            LocalTime de = r.getObject("inicio", LocalTime.class), a = r.getObject("fin", LocalTime.class), t = ya == null ? null : ya.toLocalTime();
            return new Turno(Pantalla.limpio(Pantalla.corto(r.getString("nombre"))), de.toString(), a.toString(), t != null && Horario.abierto(ya) && !t.isBefore(de) && t.isBefore(a), ya != null && d.descansa(r.getLong("id"), ya.toInstant()));
        }, dia);
    }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }
}
