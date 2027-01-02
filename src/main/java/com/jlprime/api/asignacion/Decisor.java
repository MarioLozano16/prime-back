package com.jlprime.api.asignacion;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * A quién le toca un cliente. Es la única copia de las reglas: la usan el reparto de Salvia, el piloto y la supervisión de 21Online.
 * No lee la base, no avisa y no asigna: con los mismos hechos siempre contesta lo mismo.
 */
public final class Decisor {
    public static final String VERSION = "2027-01-02";
    private Decisor() { }

    /** ESPERAR: le toca al siguiente turno. REVISAR: faltan datos y adivinar sería peor. */
    public enum Que { ASIGNAR, ESPERAR, OFICINA, DIRECCION, REVISAR }
    public enum Certeza { ALTA, MEDIA, BAJA }
    /**
     * Lo que se sabe de alguien del equipo. puede: recibe clientes nuevos. conserva: sigue atendiendo a los suyos aunque esté en pausa.
     * Quien arma los hechos decide de dónde sale: una cuenta apagada en Salvia no significa que no trabaje.
     */
    public record Persona(Long id, String externo, String nombre, boolean puede, boolean conserva, String porque, String disponibilidad, long comoCaptador, long recibidosHoy, long abiertos, Instant ultimo) { }
    public enum Lazo { NINGUNO, VIGENTE, VENCIDO, INSUFICIENTE }
    /** firme: es de este mismo caso, así que vale aunque ya se le haya ofrecido a otros. */
    public record Relacion(Lazo lazo, Persona quien, boolean firme, String evidencia, List<String> otras) { public static final Relacion NADA = new Relacion(Lazo.NINGUNO, null, false, null, List.of()); }
    public enum Casa { NINGUNA, PROPIA, EXTERNA, DESCONOCIDA, AMBIGUA, VARIAS }
    public record Interes(Casa que, String clave, String estado, Persona captador, String evidencia) { public static final Interes NADA = new Interes(Casa.NINGUNA, null, null, null, null); }
    public enum Solicitud { NORMAL, OFRECE, DIRECCION }
    /** turno y equipo se piden solo si hacen falta. equipo = null: no se sabe quiénes participan en el reparto por carga. */
    public record Hechos(boolean guardia, Solicitud solicitud, Relacion relacion, Interes interes, Set<Long> pasaron, boolean calendario, Supplier<List<Persona>> turno, Supplier<List<Persona>> equipo, List<String> dudas) { }
    /** oficinaTarde: ya no hay guardia, pero la oficina quiere enterarse. No cambia a quién le toca. */
    public record Reglas(int topeCaptador, boolean sinCaptadorRevisar, boolean oficinaTarde) { public Reglas(int topeCaptador, boolean sinCaptadorRevisar) { this(topeCaptador, sinCaptadorRevisar, false); } }
    public record Descartado(String quien, String porque) { }
    public record Decision(Que que, String regla, Long asesorId, String externo, String quien, String motivo, String disponibilidad, Certeza certeza, List<String> pasos, List<Descartado> descartados, List<String> faltan, List<String> incidencias, List<String> validos, boolean intervencion, String version) { }

    public static final String SU_ASESOR = "SU_ASESOR", CAPTADOR = "CAPTADOR", GUARDIA = "GUARDIA", MENOS = "MENOS_CLIENTES";

    public static Decision decidir(Hechos h, Reglas r) { return new Caso(h, r).resuelve(); }

    private static final class Caso {
        final Hechos h; final Reglas r; final List<String> pasos = new ArrayList<>(), faltan, incidencias = new ArrayList<>(); final List<Descartado> no = new ArrayList<>(); Certeza certeza = Certeza.ALTA;
        Caso(Hechos h, Reglas r) { this.h = h; this.r = r; faltan = new ArrayList<>(h.dudas); if (!h.dudas.isEmpty()) certeza = Certeza.MEDIA; }

        Decision resuelve() {
            if (h.solicitud == Solicitud.DIRECCION) return sin(Que.DIRECCION, "DIRECCION", "Dirección", "Inversión, queja o solicitud a gerencia");
            Relacion v = h.relacion;
            if (h.pasaron.isEmpty() || v.firme) switch (v.lazo) {
                case VIGENTE -> {
                    paso("Ya lo atendía " + v.quien.nombre + (v.evidencia == null ? "" : ": " + v.evidencia)); v.otras.forEach(x -> no.add(new Descartado(x, "También lo atendió, pero no es la relación más reciente")));
                    if (!v.quien.conserva) { paso("No recibe clientes ahora; no se le da a otro"); no.add(new Descartado(v.quien.nombre, v.quien.porque)); return sin(Que.OFICINA, "SU_ASESOR_NO_RECIBE", "Oficina", "Ya es cliente de " + v.quien.nombre + ", que no recibe ahora: decide la oficina"); }
                    Persona cap = h.interes.captador; if (cap != null && !cap.id.equals(v.quien.id)) { no.add(new Descartado(cap.nombre, "Captó la propiedad, pero el cliente ya tenía asesor")); incidencias.add("COORDINAR_CAPTADOR"); }
                    certeza = Certeza.ALTA; faltan.clear();      // va antes que la propiedad: no saber cuál pidió no cambia a quién le toca
                    return a(v.quien, SU_ASESOR, "Ya es su cliente");
                }
                case VENCIDO -> { no.add(new Descartado(v.quien.nombre, "Lo atendió antes, pero la relación ya venció")); paso("Lo atendió " + v.quien.nombre + ", pero la relación ya venció: " + v.evidencia); }
                case INSUFICIENTE -> { faltan.add(v.evidencia); return sin(Que.REVISAR, "RELACION_SIN_COMPROBAR", "Oficina", "No se puede saber si ya tenía asesor antes de llegar"); }
                case NINGUNO -> { if (v.evidencia != null) paso(v.evidencia); else paso("Sin asesor previo"); }
            }
            Decision d = casa(); if (d != null) return d;
            if (h.guardia) return turno(); if (r.oficinaTarde) { incidencias.add("AVISAR_OFICINA"); paso("Se avisa a la oficina por si quiere asignarlo hoy; si no, conserva su lugar con la guardia siguiente"); }
            return sin(Que.ESPERAR, "SIGUIENTE_TURNO", "Guardia del siguiente turno", "Después de la guardia, espera al siguiente turno");
        }
        Decision casa() {
            Interes i = h.interes; String k = i.clave;
            if (h.solicitud == Solicitud.OFRECE) { paso("Ofrece su inmueble: no hay captador"); return null; }
            switch (i.que) {
                case NINGUNA -> paso("No ha confirmado interés en una propiedad: las que solo se le mostraron no cuentan");
                case EXTERNA -> paso("La " + k + " es de otra oficina: va con la guardia");
                case AMBIGUA -> { faltan.add(i.evidencia); return sin(Que.REVISAR, "PROPIEDAD_AMBIGUA", "Oficina", "No está claro cuál propiedad le interesa"); }
                case VARIAS -> { paso("Confirmó interés en varias propiedades: " + k + ". Siendo cliente nuevo, va con la guardia"); incidencias.add("VARIAS_PROPIEDADES"); }
                case DESCONOCIDA -> { faltan.add("La clave " + k + " no está en el inventario de Salvia"); return sin(Que.REVISAR, "PROPIEDAD_DESCONOCIDA", "Oficina", "La propiedad que pidió no está en el inventario"); }
                case PROPIA -> {
                    if (i.evidencia != null) paso(i.evidencia); Persona c = i.captador;
                    if (c == null) {
                        if (r.sinCaptadorRevisar) { faltan.add("No se ve quién captó la " + k + ". No significa que sea de otra oficina"); return sin(Que.REVISAR, "CAPTADOR_NO_VISIBLE", "Oficina", "No se sabe quién captó la " + k); }
                        paso("La " + k + " no tiene captador en el directorio");
                    } else if (h.pasaron.contains(c.id)) no.add(new Descartado(c.nombre, "Captó la propiedad, pero ya se le ofreció"));
                    else if (!c.puede) { paso(c.nombre + ", que captó la " + k + ", no está disponible"); no.add(new Descartado(c.nombre, c.porque)); }
                    else if (c.comoCaptador >= r.topeCaptador) { paso(c.nombre + " llegó a su tope de hoy"); no.add(new Descartado(c.nombre, "Llegó a su tope de " + r.topeCaptador + " como captador")); incidencias.add("TOPE_CAPTADOR"); }
                    else { if (!"ACTIVA".equals(i.estado)) incidencias.add("PROPIEDAD_NO_DISPONIBLE"); paso("Confirmó interés en la " + k + ", que captó " + c.nombre); return a(c, CAPTADOR, "Captó el inmueble de interés confirmado"); }
                }
            }
            return null;
        }
        Decision turno() {
            List<Persona> xs = h.turno.get();
            if (xs.isEmpty() && !h.calendario) { faltan.add("Calendario de guardias"); incidencias.add("SIN_CALENDARIO"); paso("No hay calendario de guardias vigente en Salvia"); return sin(Que.REVISAR, "SIN_CALENDARIO", "Oficina", "Sin calendario de guardias: lo asigna la oficina"); }
            List<Persona> si = quedan(xs);
            if (!si.isEmpty()) {
                Persona g = si.stream().min(Comparator.comparingLong(Persona::recibidosHoy).thenComparing(Persona::ultimo, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Persona::id)).orElseThrow();
                si.stream().filter(x -> x != g).forEach(x -> no.add(new Descartado(x.nombre, "También está de guardia, pero ha recibido " + x.recibidosHoy + " hoy"))); paso("Está de guardia y es quien menos clientes ha recibido hoy");
                return new Decision(Que.ASIGNAR, GUARDIA, g.id, g.externo, g.nombre, "Asesor de guardia", g.disponibilidad, certeza, pasos, no, faltan, incidencias, si.stream().map(Persona::externo).filter(Objects::nonNull).toList(), false, VERSION);
            }
            paso(xs.isEmpty() ? "No hay nadie de guardia a esa hora" : "Nadie de guardia puede recibirlo"); List<Persona> todos = h.equipo.get();
            if (todos == null) { faltan.add("Quiénes participan en el reparto por carga"); return sin(Que.REVISAR, "SIN_EQUIPO", "Oficina", "Falta decir quiénes participan en el reparto"); }
            Persona m = quedan(todos).stream().min(Comparator.comparingLong(Persona::abiertos).thenComparing(Persona::id)).orElse(null);
            if (m != null) { paso("Pasa a quien tiene menos clientes abiertos: " + m.abiertos); return a(m, MENOS, "Asesor con menos clientes abiertos"); }
            return sin(Que.OFICINA, "NADIE", "Oficina", "Nadie más puede recibirlo: lo asigna la oficina");
        }
        List<Persona> quedan(List<Persona> xs) {
            var r = new ArrayList<Persona>(); for (Persona x : xs) if (h.pasaron.contains(x.id)) no.add(new Descartado(x.nombre, "Ya se le ofreció")); else if (!x.puede) { if (no.stream().noneMatch(y -> y.quien.equals(x.nombre))) no.add(new Descartado(x.nombre, x.porque)); } else r.add(x); return r;
        }
        void paso(String t) { pasos.add(t); }
        Decision a(Persona p, String regla, String motivo) { return new Decision(Que.ASIGNAR, regla, p.id, p.externo, p.nombre, motivo, p.disponibilidad, certeza, pasos, no, faltan, incidencias, p.externo == null ? List.of() : List.of(p.externo), false, VERSION); }
        Decision sin(Que q, String regla, String quien, String motivo) { return new Decision(q, regla, null, null, quien, motivo, null, faltan.isEmpty() ? certeza : Certeza.BAJA, pasos, no, faltan, incidencias, List.of(), q != Que.ESPERAR, VERSION); }
    }
}
