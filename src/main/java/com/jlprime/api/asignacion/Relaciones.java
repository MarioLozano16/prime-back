package com.jlprime.api.asignacion;

import com.jlprime.api.asignacion.Decisor.Lazo;
import java.sql.*;
import java.time.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Quién atendía a una persona ANTES de cierto momento, según 21Online. Un prospecto recién repartido no prueba nada sobre sí mismo:
 * se excluye, y de los demás solo cuenta lo que ya era cierto cuando él llegó. La hora en que Salvia los leyó nunca cuenta como fecha de la relación.
 */
@Component
public class Relaciones {
    /** El cliente se crea junto con su prospecto, a veces unos segundos antes. */
    static final Duration MISMO_INGRESO = Duration.ofMinutes(5); private static final int COMPARTIDO = 5;
    /** miembro: MemberKey de 21Online. conoce: hay registros de esa persona en el espejo, sirvan o no. */
    public record Previa(Lazo lazo, String miembro, Instant desde, String evidencia, List<String> otros, boolean conoce) { }
    private record Fila(String tipo, String llave, String responsable, String etapa, Instant entro, Instant modificado, Instant vistoDesde) { }
    private record Dato(String valor, boolean seguro) { }
    private final JdbcTemplate jdbc;
    public Relaciones(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Igual que telefonos21: más largo es un ID de Instagram o Messenger, no un teléfono. */
    static String diez(String t) { String n = t == null ? "" : t.replaceAll("\\D", ""); return n.length() < 10 || n.length() > 13 && !n.matches("(520\\d|0052)\\d{10}") ? null : n.substring(n.length() - 10); }

    /** Con qué se reconoce a una persona, igual que identidades21: teléfono, correo o identificador de Instagram o Messenger. */
    static String identidad(String t) { if (t == null) return null; String s = t.strip().toLowerCase(); if (s.matches("[^@\\s]+@[^@\\s]+\\.[a-z]{2,}")) return s; String n = s.replaceAll("\\D", ""), d = diez(t); return d == null && n.length() > 13 ? n : d; }
    /** Primero el teléfono o el identificador; el correo solo si lo demás no dice nada, y nunca uno que comparten muchos. */
    public Previa antes(List<String> ids, Instant momento, String propio, int dias) {
        Previa r = new Previa(Lazo.NINGUNO, null, null, null, List.of(), false);
        for (String x : ids.stream().sorted(Comparator.comparing(i -> i.contains("@"))).toList()) {
            if (x.contains("@") && jdbc.queryForObject("select count(*) from espejo21 where tipo in ('Client','Lead') and retirado_en is null and identidades21(datos) @> array[?]::text[]", Integer.class, x) > COMPARTIDO) continue;
            Previa p = antes(x, momento, propio, dias); if (p.lazo != Lazo.NINGUNO) return p; if (p.conoce || r.evidencia == null) r = p;
        } return r;
    }
    /** propio: el LeadKey que se está evaluando. dias: cuánto se respeta la relación. */
    public Previa antes(String telefono, Instant momento, String propio, int dias) {
        String t = identidad(telefono); if (t == null) return new Previa(Lazo.NINGUNO, null, null, null, List.of(), false);
        List<Fila> xs = jdbc.query("select tipo, llave, coalesce(datos->>'AssignedMemberKey', datos->>'PrimaryMemberKey') quien, datos->>'Stage' etapa, datos->>'OriginalEntryTimestamp' entro, modificado, visto_desde from espejo21 where tipo in ('Client','Lead') and retirado_en is null and identidades21(datos) @> array[?]::text[] and llave is distinct from ?",
                (r, i) -> new Fila(r.getString(1), r.getString(2), vacio(r.getString(3)), r.getString(4), fecha(r.getString(5)), en(r, 6), en(r, 7)), t, propio);
        boolean conoce = !xs.isEmpty(); Instant corte = momento.minus(MISMO_INGRESO); List<String> dudas = new ArrayList<>(); record Prueba(String quien, Instant desde, String como) { } List<Prueba> son = new ArrayList<>();
        for (Fila f : xs.stream().filter(f -> f.tipo.equals("Lead")).toList()) {
            if (f.entro == null) { if (f.responsable != null) dudas.add("Hay otro prospecto suyo sin fecha de ingreso"); continue; } if (!f.entro.isBefore(corte)) continue;
            Dato etapa = como(f, "ETAPA", f.etapa, momento), quien = como(f, "RESPONSABLE", f.responsable, momento);
            if (etapa.valor != null && etapa.valor.startsWith("Cerrado")) continue;
            if (!quien.seguro) { dudas.add("Tiene otro prospecto anterior, pero su responsable pudo cambiar después de que llegó este"); continue; }
            if (quien.valor != null) son.add(new Prueba(quien.valor, ultima(f, momento), "tenía un prospecto abierto desde el " + dia(f.entro)));
        }
        son.sort(Comparator.comparing(Prueba::desde).reversed());
        List<Prueba> clientes = new ArrayList<>();
        for (Fila f : xs.stream().filter(f -> f.tipo.equals("Client")).toList()) {
            if (f.entro == null) { if (f.responsable != null) dudas.add("Su ficha de cliente no trae fecha de alta"); continue; } if (!f.entro.isBefore(corte)) continue;
            Dato quien = como(f, "RESPONSABLE", f.responsable, momento);
            if (!quien.seguro) { dudas.add("Ya era cliente desde el " + dia(f.entro) + ", pero su asesor principal pudo cambiar con este mismo prospecto"); continue; }
            if (quien.valor != null) clientes.add(new Prueba(quien.valor, ultima(f, momento), "es su asesor principal; el cliente está dado de alta desde el " + dia(f.entro)));
        }
        if (son.isEmpty() && clientes.stream().map(Prueba::quien).distinct().count() > 1) return new Previa(Lazo.INSUFICIENTE, null, null, "Ese teléfono está en dos clientes con asesores distintos", clientes.stream().map(Prueba::quien).distinct().toList(), true);
        son.addAll(clientes); if (son.isEmpty()) return dudas.isEmpty() ? new Previa(Lazo.NINGUNO, null, null, conoce ? "No tenía asesor antes de llegar" : null, List.of(), conoce) : new Previa(Lazo.INSUFICIENTE, null, null, dudas.getFirst(), List.of(), true);
        Prueba p = son.getFirst(); List<String> otros = son.stream().map(Prueba::quien).filter(x -> !x.equals(p.quien)).distinct().toList();
        return new Previa(p.desde.isBefore(momento.minus(Duration.ofDays(dias))) ? Lazo.VENCIDO : Lazo.VIGENTE, p.quien, p.desde, p.desde.isBefore(momento.minus(Duration.ofDays(dias))) ? "sin movimiento desde el " + dia(p.desde) : p.como, otros, true);
    }
    /** El último movimiento que ya había ocurrido entonces. */
    private static Instant ultima(Fila f, Instant momento) { return f.modificado != null && f.modificado.isAfter(f.entro) && !f.modificado.isAfter(momento) ? f.modificado : f.entro; }
    /** El valor que tenía en ese momento. Si el registro cambió después y Salvia aún no lo conocía, no se puede saber. */
    private Dato como(Fila f, String campo, String hoy, Instant momento) {
        var c = jdbc.query("select antes from espejo21_cambio where tipo = ? and llave = ? and campo = ? and coalesce(modificado, visto_en) > ? order by id limit 1", (r, i) -> Optional.ofNullable(vacio(r.getString(1))), f.tipo, f.llave, campo, Timestamp.from(momento));
        boolean conocido = f.vistoDesde != null && !f.vistoDesde.isAfter(momento);
        if (!c.isEmpty()) return new Dato(c.getFirst().orElse(null), conocido); return new Dato(hoy, conocido || f.modificado != null && !f.modificado.isAfter(momento));
    }
    static Instant fecha(String s) { try { return s == null ? null : OffsetDateTime.parse(s).toInstant(); } catch (java.time.DateTimeException e) { return null; } }
    private static Instant en(ResultSet r, int i) throws SQLException { Timestamp t = r.getTimestamp(i); return t == null ? null : t.toInstant(); }
    private static String vacio(String s) { return s == null || s.isBlank() ? null : s; }
    private static String dia(Instant i) { return i.atZone(com.jlprime.api.reparto.Horario.ZONA).format(java.time.format.DateTimeFormatter.ofPattern("d/MM/yyyy")); }
}
