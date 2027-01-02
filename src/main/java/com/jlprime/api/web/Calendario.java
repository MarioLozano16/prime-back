package com.jlprime.api.web;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Qué tan cubierto está el calendario de guardias. Solo lee lo capturado: no propone ni inventa turnos. */
@RestController
@RequestMapping("/api/v1/guardias/cobertura")
public class Calendario {
    public record Hueco(LocalTime desde, LocalTime hasta) { }
    /** turnos: los capturados. personas: quienes de verdad pueden cubrir ese día. inicio y fin: el horario de guardia de esa fecha. */
    public record Dia(LocalDate fecha, boolean cerrado, LocalTime inicio, LocalTime fin, int turnos, int personas, List<Hueco> huecos, List<String> avisos) { }
    public record Tramo(int dias, long abiertos, long completos, long incompletos, long vacios) { }
    /** ultima: la última guardia capturada de hoy en adelante. */
    public record Cobertura(List<Dia> dias, List<Tramo> proximos, LocalDate ultima) { }
    private record Persona(String nombre, String estado, boolean recibe, boolean baja, Boolean participa, LocalDate desde, LocalDate hasta) {
        boolean activa() { return recibe && estado.equals("ACTIVO"); }
        /** Por qué no puede cubrir esa fecha. hayActivas: si todas las cuentas siguen apagadas en Salvia, eso no dice nada de una en particular. */
        String impide(LocalDate f, LocalDate hoy, boolean hayActivas) {
            if (baja) return "ya no está en el equipo activo de 21Online"; if (Boolean.FALSE.equals(participa)) return "no participa en el reparto";
            if (desde != null && !f.isBefore(desde) && (hasta == null || !f.isAfter(hasta))) return "tiene una ausencia anotada";
            if (estado.equals("PAUSA")) return f.equals(hoy) ? "está en pausa hoy" : null;      // la pausa termina sola al día siguiente
            return hayActivas && !activa() ? "no recibe clientes en Salvia" : null;
        }
    }
    private final Repos.Guardias guardias; private final JdbcTemplate jdbc; private final Datos d;
    public Calendario(Repos.Guardias guardias, JdbcTemplate jdbc, Datos d) { this.guardias = guardias; this.jdbc = jdbc; this.d = d; }

    @PreAuthorize(Api.MANDA) @Transactional(readOnly = true) @GetMapping public Cobertura ver(@RequestParam LocalDate desde, @RequestParam LocalDate hasta, @AuthenticationPrincipal Usuario u) { return cobertura(desde, hasta, u.prueba); }
    /** Sin revisar sesión: quien lo llama desde dentro ya comprobó el permiso. */
    Cobertura cobertura(LocalDate desde, LocalDate hasta, boolean prueba) {
        if (hasta.isBefore(desde) || hasta.isAfter(desde.plusDays(62))) throw new IllegalArgumentException("Revisen las fechas: se pueden ver hasta dos meses a la vez");
        Map<Long, Persona> gente = new HashMap<>();
        jdbc.query("select a.id, a.nombre, a.estado, a.recibe, exists(select 1 from espejo21 m where m.tipo = 'Member' and m.llave = a.externo_id and (m.retirado_en is not null or m.datos->>'MemberStatus' is distinct from 'Active')), r.participa, r.ausente_desde, r.ausente_hasta from asesor a left join asesor_reparto r on r.asesor_id = a.id where a.prueba = ?",
            r -> { gente.put(r.getLong(1), new Persona(r.getString(2), r.getString(3), r.getBoolean(4), r.getBoolean(5), r.getObject(6, Boolean.class), r.getObject(7, LocalDate.class), r.getObject(8, LocalDate.class))); }, prueba);
        LocalDate hoy = d.reloj.mx().toLocalDate(); List<Dia> mes = dias(desde, hasta, gente, hoy), sigue = dias(hoy, hoy.plusDays(29), gente, hoy);
        return new Cobertura(mes, Stream.of(7, 15, 30).map(n -> tramo(n, sigue.subList(0, n))).toList(),
            jdbc.queryForObject("select max(g.fecha) from guardia g join asesor a on a.id = g.asesor_id where a.prueba = ? and g.fecha >= ?", LocalDate.class, prueba, hoy));
    }
    private List<Dia> dias(LocalDate a, LocalDate b, Map<Long, Persona> gente, LocalDate hoy) {
        boolean hayActivas = gente.values().stream().anyMatch(Persona::activa);
        Map<LocalDate, List<Guardia>> por = guardias.findByFechaBetweenOrderByFechaAscInicioAscIdAsc(a, b).stream().filter(g -> gente.containsKey(g.asesorId)).collect(Collectors.groupingBy(g -> g.fecha));
        return a.datesUntil(b.plusDays(1)).map(f -> dia(f, por.getOrDefault(f, List.of()), gente, hoy, hayActivas)).toList();
    }
    /** La base ya impide que una persona tenga dos turnos el mismo día o que uno termine antes de empezar. */
    private static Dia dia(LocalDate f, List<Guardia> gs, Map<Long, Persona> gente, LocalDate hoy, boolean hayActivas) {
        LocalTime fin = Horario.finGuardia(f), va = Horario.ABRE; boolean cerrado = Horario.cerrado(f); int cubren = 0; List<Hueco> huecos = new ArrayList<>(); List<String> avisos = new ArrayList<>();
        for (Guardia g : gs) {                                   // vienen por hora de inicio
            Persona p = gente.get(g.asesorId); String turno = "El turno de " + p.nombre + ", " + g.inicio + " a " + g.fin + ",";
            if (cerrado) { avisos.add(turno + " cae en día cerrado"); continue; }
            if (!Horario.cuenta(f, g.inicio, g.fin)) { avisos.add(turno + " queda fuera del horario de guardia"); continue; }
            if (g.inicio.isBefore(Horario.ABRE) || g.fin.isAfter(fin)) avisos.add(turno + " solo cuenta de " + Horario.ABRE + " a " + fin);
            String no = p.impide(f, hoy, hayActivas); if (no != null) { avisos.add(p.nombre + " " + no); continue; }
            cubren++; if (g.inicio.isAfter(va)) huecos.add(new Hueco(va, g.inicio)); if (g.fin.isAfter(va)) va = g.fin;
        }
        if (!cerrado && va.isBefore(fin)) huecos.add(new Hueco(va, fin));
        return new Dia(f, cerrado, Horario.ABRE, fin, gs.size(), cubren, huecos, avisos);
    }
    private static Tramo tramo(int n, List<Dia> xs) {
        List<Dia> si = xs.stream().filter(x -> !x.cerrado).toList(); long bien = si.stream().filter(x -> x.huecos.isEmpty()).count(), nada = si.stream().filter(x -> x.personas == 0).count();
        return new Tramo(n, si.size(), bien, si.size() - bien - nada, nada);
    }
}
