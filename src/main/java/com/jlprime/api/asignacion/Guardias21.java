package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Destino21;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** El calendario de guardias manda desde 21Online. Salvia lo copia y encima guarda solo las excepciones: nadie captura dos veces. */
@Component
public class Guardias21 {
    /** conservadas: excepciones de Salvia que 21Online no tiene igual. */
    public record Resultado(int nuevas, int cambiadas, int quitadas, int conservadas, int desconocidas, List<String> mesesVacios) { }
    private static final Duration CADA = Duration.ofHours(4), HORA = Duration.ofMinutes(55);
    private final JdbcTemplate jdbc; private final Control control; private final Destino21 destino; private final Operaciones operaciones; private final Repos.Asesores asesores; private final Repos.Guardias guardias; private final Datos d; private final TransactionTemplate tx; private volatile Instant leidas = Instant.EPOCH;
    public Guardias21(JdbcTemplate jdbc, Control control, Destino21 destino, Operaciones operaciones, Repos.Asesores asesores, Repos.Guardias guardias, Datos d, TransactionTemplate tx) { this.tx = tx; this.jdbc = jdbc; this.control = control; this.destino = destino; this.operaciones = operaciones; this.asesores = asesores; this.guardias = guardias; this.d = d; }

    /** Leer no exige un modo que escriba, pero sí la conexión y que el permiso escrito lo cubra. */
    public String falta() { return destino.falta() != null ? destino.falta() : control.detenido() ? "Está puesto el paro de emergencia" : !control.autoriza(Operaciones.LEER_GUARDIAS) ? "El permiso escrito no cubre leer las guardias" : null; }
    /** Se asoma cada media hora; el calendario se lee cada cuatro y la agenda cada hora, para no cansar a 21Online. */
    public void vuelta() { if (falta() != null) return; agenda(); if (leidas.isBefore(d.reloj.ahora().minus(CADA))) try { sincronizar(); } catch (Destino21.Error e) { d.alertaDelDia("GUARDIAS_21", "No se pudieron leer las guardias de 21Online: Salvia sigue con las últimas que tenía"); } }

    /** Este mes y el siguiente. Un mes que allá viene vacío no borra nada: es más probable que falte capturarlo. */
    public Resultado sincronizar() {
        String no = falta(); if (no != null) throw new IllegalArgumentException(no);
        LocalDate hoy = d.reloj.mx().toLocalDate(), fin = hoy.withDayOfMonth(1).plusMonths(2).minusDays(1); var alla = destino.turnos(hoy, fin).stream().filter(Destino21.Turno::activo).toList();      // leer tarda: va antes de apartar la base
        var r = tx.execute(t -> copia(hoy, fin, alla)); leidas = d.reloj.ahora(); return r;
    }
    /** Lo ocupado de hoy y los dos días siguientes, de quien no compartió su enlace. Si no se puede leer, se queda lo último. */
    void agenda() {
        if (!Horario.abierto(d.reloj.mx())) return; LocalDate hoy = d.reloj.mx().toLocalDate();
        for (LocalDate dia : hoy.datesUntil(hoy.plusDays(3)).toList()) {
            if (jdbc.queryForObject("select count(*) from agenda21 where dia = ? and leida_en > ?", Integer.class, java.sql.Date.valueOf(dia), Timestamp.from(d.reloj.ahora().minus(HORA))) > 0) continue;
            Map<String, List<Destino21.CitaAlla>> todas; try { todas = destino.agenda(dia); } catch (Destino21.Error e) { d.alertaDelDia("AGENDA_21", "No se pudo leer la agenda del equipo en 21Online: " + e.getMessage()); return; }
            tx.executeWithoutResult(t -> {
                Timestamp a = Timestamp.from(dia.atStartOfDay(Horario.ZONA).toInstant()), b = Timestamp.from(dia.plusDays(1).atStartOfDay(Horario.ZONA).toInstant()); jdbc.update("delete from cita21 where de = 'AGENDA' and inicio >= ? and inicio < ?", a, b);
                todas.forEach((k, cs) -> { for (var c : cs) jdbc.update("insert into cita21(asesor_id, uid, inicio, fin, titulo, de) select a.id, ?, ?, ?, ?, 'AGENDA' from asesor a where a.externo_id = ? and not a.prueba and not exists (select 1 from calendario21 where asesor_id = a.id) on conflict do nothing", c.id() + "|" + c.inicio(), Timestamp.from(c.inicio()), Timestamp.from(c.fin()), c.prospecto() == null ? "Ocupado" : "Visita de un prospecto", k); });
                jdbc.update("insert into agenda21 values (?, ?) on conflict (dia) do update set leida_en = excluded.leida_en", java.sql.Date.valueOf(dia), Timestamp.from(d.reloj.ahora()));
            });
        }
    }
    private Resultado copia(LocalDate hoy, LocalDate fin, List<Destino21.Turno> alla) {
        var por = asesores.findAll().stream().filter(a -> !a.prueba && a.externoId != null).collect(Collectors.toMap(a -> a.externoId, a -> a.id, (a, b) -> a)); var hay = alla.stream().map(t -> YearMonth.from(t.fecha())).collect(Collectors.toSet());
        var origen = new HashMap<Long, String>(); jdbc.query("select id, origen from guardia where fecha between ? and ?", r -> { origen.put(r.getLong(1), r.getString(2)); }, java.sql.Date.valueOf(hoy), java.sql.Date.valueOf(fin));
        int nuevas = 0, cambiadas = 0, quitadas = 0, conservadas = 0, desconocidas = 0; var vistos = new HashSet<String>(); var usadas = new HashSet<Long>();
        for (var t : alla) {
            Long quien = por.get(t.miembro()); if (quien == null) { desconocidas++; continue; } vistos.add(t.fecha() + "|" + quien);
            var suyas = guardias.findByFechaOrderByInicioAscIdAsc(t.fecha()).stream().filter(x -> x.asesorId.equals(quien)).toList();
            // Puede tener dos turnos el mismo día: primero el que empieza igual. Lo capturado aquí a mano manda.
            Guardia g = suyas.stream().filter(x -> x.inicio.equals(t.inicio())).findFirst().or(() -> suyas.stream().filter(x -> origen.getOrDefault(x.id, "SALVIA").equals("SALVIA")).findFirst()).or(() -> suyas.stream().filter(x -> !usadas.contains(x.id) && alla.stream().noneMatch(y -> y.fecha().equals(t.fecha()) && y.miembro().equals(t.miembro()) && y.inicio().equals(x.inicio))).findFirst()).orElse(null); boolean igual = g != null && g.inicio.equals(t.inicio()) && g.fin.equals(t.fin());
            if (g != null && !igual && origen.getOrDefault(g.id, "SALVIA").equals("SALVIA")) { conservadas++; continue; }
            if (g == null) { g = new Guardia(); g.asesorId = quien; g.fecha = t.fecha(); nuevas++; } else if (!igual) cambiadas++;
            g.inicio = t.inicio(); g.fin = t.fin(); g = guardias.saveAndFlush(g); jdbc.update("update guardia set origen = '21ONLINE' where id = ?", g.id); usadas.add(g.id); origen.put(g.id, "21ONLINE");
        }
        for (Guardia g : guardias.findByFechaBetweenOrderByFechaAscInicioAscIdAsc(hoy, fin)) {
            if (usadas.contains(g.id) || origen.getOrDefault(g.id, "SALVIA").equals("SALVIA") && vistos.contains(g.fecha + "|" + g.asesorId) || !por.containsValue(g.asesorId)) continue;
            if (origen.getOrDefault(g.id, "SALVIA").equals("SALVIA")) conservadas++; else if (hay.contains(YearMonth.from(g.fecha))) { guardias.delete(g); quitadas++; }
        }
        var vacios = java.util.stream.Stream.of(YearMonth.from(hoy), YearMonth.from(fin)).filter(m -> !hay.contains(m)).map(YearMonth::toString).toList();
        if (!vacios.isEmpty() && vacios.contains(YearMonth.from(hoy).toString())) d.alertaDelDia("GUARDIAS_21_VACIAS", "21Online no tiene guardias capturadas este mes: ahí se reparte sin ellas. Salvia conserva las suyas");
        return new Resultado(nuevas, cambiadas, quitadas, conservadas, desconocidas, vacios);
    }
    /** Prepara la captura en 21Online de los turnos que Salvia ya tiene en ese mes, tal cual. Sin permiso queda como simulación. */
    @Transactional public Map<String, Object> cargar(YearMonth mes, Usuario u) {
        LocalDate hoy = d.reloj.mx().toLocalDate(), a = mes.atDay(1).isBefore(hoy) ? hoy : mes.atDay(1); operaciones.sueltaTurnos(a, mes.atEndOfMonth()); var llave = asesores.findAll().stream().filter(x -> !x.prueba).collect(Collectors.toMap(x -> x.id, x -> Optional.ofNullable(x.externoId))); int van = 0, sin = 0; String estado = null;
        for (Guardia g : a.isAfter(mes.atEndOfMonth()) ? List.<Guardia>of() : guardias.findByFechaBetweenOrderByFechaAscInicioAscIdAsc(a, mes.atEndOfMonth())) {
            var m = llave.getOrDefault(g.asesorId, Optional.empty()); if (m.isEmpty()) { sin++; continue; }
            estado = operaciones.pedir(Operaciones.Tipo.TURNO, g.fecha.toString(), Map.of("miembro", m.get(), "inicio", g.inicio.toString(), "fin", g.fin.toString()), u.nombre); van++;
        }
        if (van + sin == 0) throw new IllegalArgumentException("Salvia no tiene guardias de hoy en adelante en ese mes"); d.auditar(u, "ROBOT_GUARDIAS", mes.toString(), van + " turnos, " + estado);
        var r = new LinkedHashMap<String, Object>(); r.put("turnos", van); r.put("sinCuenta", sin); r.put("estado", estado); return r;
    }
    public boolean de21(long id) { return jdbc.queryForList("select origen from guardia where id = ?", String.class, id).contains("21ONLINE"); }
}
