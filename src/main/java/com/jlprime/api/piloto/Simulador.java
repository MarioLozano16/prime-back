package com.jlprime.api.piloto;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.asignacion.Decisor.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A quién le tocaría el cliente, con las reglas de Motor.asignar. Solo lee: no crea prospectos, no asigna ni avisa. */
@Component
public class Simulador {
    /** quien es el nombre del asesor, «Oficina», «Dirección» o la guardia siguiente. */
    public record Resultado(Long asesorId, String quien, String motivo, String disponibilidad, List<String> pasos) { }
    static final String SUYO = "Ya es su cliente", CAPTO = "Captó el inmueble de interés confirmado";
    private final JdbcTemplate jdbc; private final Repos.Asesores asesores; private final Repos.Propiedades propiedades; private final Repos.Guardias guardias; private final Repos.Eventos eventos; private final Repos.Leads leads; private final Datos d; private final Permiso permiso; private final Relaciones relaciones;
    public Simulador(JdbcTemplate jdbc, Repos.Asesores asesores, Repos.Propiedades propiedades, Repos.Guardias guardias, Repos.Eventos eventos, Repos.Leads leads, Datos d, Permiso permiso, Relaciones relaciones) { this.relaciones = relaciones; this.jdbc = jdbc; this.asesores = asesores; this.propiedades = propiedades; this.guardias = guardias; this.eventos = eventos; this.leads = leads; this.d = d; this.permiso = permiso; }

    private List<Asesor> reales() { return asesores.findAll().stream().filter(a -> !a.prueba).toList(); }
    /** Los asesores no tienen cuenta en Salvia: cuenta si Dirección los marcó como que reciben, no están ausentes ni en pausa por faltas. Null: puede. */
    private String impide(Asesor a) {
        return !a.recibe ? "No recibe clientes ahora" : a.estado.equals("PAUSA") || pausado(a.id) ? "Está en pausa hoy" : d.descansa(a.id, d.reloj.ahora()) ? "Está en un descanso" : Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor_reparto where asesor_id = ? and (participa is false or ausente_desde <= ? and coalesce(ausente_hasta, 'infinity'::date) >= ?))", Boolean.class, a.id, hoy(), hoy())) ? "Está ausente o no participa en el reparto" : null;
    }
    private java.sql.Date hoy() { return java.sql.Date.valueOf(d.reloj.mx().toLocalDate()); }
    /** La pausa del día sale de sus faltas: termina sola al otro día y se quita si Dirección le quita una. No toca lo que ya tiene. */
    boolean pausado(long asesor) { return d.ajuste("faltas_institucionales").equals("si") && jdbc.queryForObject("select count(*) from falta where asesor_id = ? and fecha = ? and cuenta and not quitada", Integer.class, asesor, hoy()) >= d.numero("faltas_pausa"); }
    /** Las personas que 21Online confirmó hoy a su nombre por el WhatsApp de la oficina, aunque después se le haya relevado, sin contar este mismo caso ni las pruebas; más lo del reparto propio de Salvia. */
    private long hoy(long asesor, long caso, boolean captador) {
        return (captador ? eventos.comoCaptador(asesor, d.reloj.hoy()) : eventos.recibidos(asesor, d.reloj.hoy())) + jdbc.queryForObject("select count(distinct c.telefono) from (select caso_id, asesor_id, motivo, turno_en from piloto_canalizacion union all select caso_id, asesor_id, motivo, turno_en from piloto_relevo) k join piloto_caso c on c.id = k.caso_id where k.asesor_id = ? and k.caso_id <> ? and not c.simulado and c.telefono is distinct from ? and k.turno_en >= ? and (not ? or k.motivo = ?)", Long.class, asesor, caso, permiso.telefono(), Piloto.ts(d.reloj.hoy()), captador, CAPTO);
    }
    /** Los que de verdad tiene en 21Online; los asesores no trabajan en Salvia. */
    private long abiertos(Asesor a) { return Math.max(leads.abiertosDe(a.id), a.externoId == null ? 0 : jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Lead' and retirado_en is null and datos->>'AssignedMemberKey' = ? and coalesce(datos->>'Stage', '') not like 'Cerrado%'", Long.class, a.externoId)); }
    private static final String DISPONIBLE = "Recibe clientes; que lo tenga se comprueba en 21Online";

    private record Previo(Lazo lazo, Asesor quien, String evidencia) { static final Previo NADIE = new Previo(Lazo.NINGUNO, null, null); }
    /** Quién ya lo atendía cuando empezó la conversación: en Salvia, 21Online o la lista de la oficina. El prospecto que esta misma conversación creó en 21Online no cuenta. */
    private Previo relacion(Piloto.Caso c) {
        if (c.escenario().equals("NUEVO")) return new Previo(Lazo.NINGUNO, null, "Cliente nuevo simulado: no se toma en cuenta su historial");
        if (c.escenario().equals("EXISTENTE")) return Optional.ofNullable(c.protegido()).flatMap(asesores::findById).map(a -> new Previo(Lazo.VIGENTE, a, "relación simulada")).orElse(Previo.NADIE);
        String t = c.simulado() ? permiso.telefono() : c.telefono(); if (t == null || t.length() < 10) return Previo.NADIE; String diez = t.substring(t.length() - 10);
        Instant ya = d.reloj.ahora(); var aqui = leads.loAtendio(-1, diez, false, -1, ya.minus(Duration.ofDays(d.diasDeCartera(ya)))).flatMap(asesores::findById).filter(a -> !a.prueba && a.recibe);
        if (aqui.isPresent()) return new Previo(Lazo.VIGENTE, aqui.get(), "lo atendió aquí");
        var r = relaciones.antes(t, c.desde(), null, d.diasDeCartera(c.desde()));
        if (!r.conoce()) return jdbc.queryForList("select asesor_id from cartera where right(regexp_replace(telefono, '\\D', '', 'g'), 10) = ? limit 1", Long.class, diez).stream().findFirst().flatMap(asesores::findById).filter(a -> !a.prueba).map(a -> new Previo(Lazo.VIGENTE, a, "está en la lista de la oficina")).orElse(Previo.NADIE);
        if (r.lazo() == Lazo.INSUFICIENTE) return new Previo(r.lazo(), null, r.evidencia());
        return reales().stream().filter(a -> r.miembro() != null && r.miembro().equals(a.externoId)).findFirst().map(a -> new Previo(r.lazo(), a, r.evidencia())).orElse(Previo.NADIE);
    }
    public Optional<Asesor> previo(Piloto.Caso c) { Previo p = relacion(c); return p.lazo == Lazo.VIGENTE ? Optional.of(p.quien) : Optional.empty(); }
    /** Para «cliente existente»: el que pidió por nombre o, si no, quien más propiedades activas captó. */
    public Asesor protector(String nombre) {
        var xs = reales(); if (nombre != null && !nombre.isBlank()) return xs.stream().filter(a -> com.jlprime.api.bot.Lectura.plano(a.nombre).contains(com.jlprime.api.bot.Lectura.plano(nombre.strip()))).findFirst().orElseThrow(() -> new IllegalArgumentException("No hay un asesor con ese nombre"));
        return jdbc.queryForList("select p.captador_id from propiedad p join asesor a on a.id = p.captador_id where p.estado = 'ACTIVA' and not p.prueba and not a.prueba group by 1 order by count(*) desc, 1 limit 1", Long.class).stream().findFirst().flatMap(asesores::findById).or(() -> xs.stream().findFirst()).orElseThrow(() -> new IllegalArgumentException("No hay asesores en el directorio"));
    }
    /** Lo que el cliente dijo que le interesa, en orden. Lo que solo se le mostró no cuenta. */
    public List<Propiedad> confirmadas(Piloto.Caso c) { return Recomendador.lista(c.perfil().get("confirmadas")).stream().map(propiedades::porClave).flatMap(Optional::stream).toList(); }

    /** Basta con que conste en el perfil o en el motivo con que se entregó. */
    static boolean queja(Piloto.Caso c) { return "QUEJA".equalsIgnoreCase(String.valueOf(c.perfil().get("motivo_contacto"))) || c.motivo() != null && c.motivo().startsWith("QUEJA"); }
    public Resultado decidir(Piloto.Caso c) {
        ZonedDateTime t = d.reloj.mx(); String motivo = queja(c) ? "QUEJA" : String.valueOf(c.perfil().get("motivo_contacto")).toUpperCase(); if (motivo.equals("NULL") && c.motivo() != null && c.motivo().startsWith("CAPTACION")) motivo = "VENDER"; String pide = motivo; var antes = new ArrayList<String>(); if (!Horario.abierto(t)) antes.add("La oficina está cerrada: la entrega esperaría al " + Horario.cuandoAbre(t));
        Previo previo = relacion(c); List<Propiedad> si = confirmadas(c); Propiedad p = si.isEmpty() ? null : si.getFirst(); Asesor cap = p == null || p.captadorId == null ? null : asesores.findById(p.captadorId).filter(a -> !a.prueba).orElse(null);
        var otros = si.stream().skip(1).map(x -> x.captadorId).filter(x -> x != null && (cap == null || !x.equals(cap.id))).distinct().map(asesores::findById).flatMap(Optional::stream).map(a -> a.nombre).toList();
        Decision x = Decisor.decidir(new Hechos(Horario.guardias(t), List.of("INVERTIR", "DIRECCION", "QUEJA").contains(pide) ? Solicitud.DIRECCION : List.of("VENDER", "DAR_EN_RENTA").contains(pide) ? Solicitud.OFRECE : Solicitud.NORMAL,
                new Relacion(previo.lazo, previo.quien == null ? null : persona(previo.quien, c.id()), false, previo.evidencia, List.of()), p == null ? Interes.NADA : new Interes(Casa.PROPIA, Recomendador.clave(p), p.estado, cap == null ? null : persona(cap, c.id()), otros.isEmpty() ? null : "Le interesan varias: responde quien captó la primera que confirmó; se avisaría también a " + String.join(", ", otros)),
                Set.of(), d.calendarioCargado(false), () -> turno(t, c.id()), () -> reales().stream().map(a -> persona(a, c.id())).toList(), List.of()), new Reglas(d.numero("captador_tope_dia"), false, d.avisaTarde(t)));
        antes.addAll(x.pasos()); return new Resultado(x.asesorId(), x.quien(), x.motivo(), x.disponibilidad() != null ? x.disponibilidad() : x.que() == Que.DIRECCION ? "No aplica" : x.que() == Que.OFICINA ? "No disponible" : "Pendiente", antes);
    }
    private Persona persona(Asesor a, long caso) {
        String no = impide(a);
        return new Persona(a.id, a.externoId, a.nombre, no == null, a.recibe, no, DISPONIBLE, hoy(a.id, caso, true), hoy(a.id, caso, false), abiertos(a), a.ultimoEn);
    }
    private List<Persona> turno(ZonedDateTime t, long caso) {
        return guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().filter(g -> !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)).map(g -> g.asesorId).distinct().map(asesores::findById).flatMap(Optional::stream).filter(a -> !a.prueba && a.haceGuardia).map(a -> persona(a, caso)).toList();
    }

    /** Quien está de guardia ahora y ha recibido menos hoy, sin los que ya no contestaron. */
    private Optional<Asesor> deGuardia(Set<Long> sinEstos, long caso) {
        ZonedDateTime t = d.reloj.mx();
        return guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().filter(g -> !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)).map(g -> g.asesorId).distinct().filter(x -> !sinEstos.contains(x)).map(asesores::findById).flatMap(Optional::stream)
            .filter(a -> !a.prueba && a.haceGuardia && impide(a) == null).min(Comparator.comparingLong((Asesor a) -> hoy(a.id, caso, false)).thenComparing(a -> a.ultimoEn, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(a -> a.id));
    }
    /** Quién releva: la guardia y, si ya nadie de guardia puede, quien tiene menos clientes abiertos. Vacío: decide una persona. */
    public Optional<Asesor> releva(Set<Long> sinEstos, long caso) {
        if (!d.calendarioCargado(false) || !Horario.guardias(d.reloj.mx())) return Optional.empty();
        return deGuardia(sinEstos, caso).or(() -> reales().stream().filter(a -> !sinEstos.contains(a.id) && impide(a) == null).min(Comparator.comparingLong(this::abiertos).thenComparing(a -> a.id)));
    }
    boolean enTurno(long asesor) { ZonedDateTime t = d.reloj.mx(); return guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().anyMatch(g -> g.asesorId.equals(asesor) && !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)); }
    /** La nota para el expediente: lo que la asesora necesita para no volver a preguntar. Nada de reparto ni de sistemas. */
    public String nota(Piloto.Caso c, List<Map<String, Object>> opciones) { return (c.telefono().equals(permiso.telefono()) ? "PRUEBA INTERNA DE DIRECCIÓN\nNo es un cliente real: no generar citas ni compromisos.\n\n" : "") + "Nuevo prospecto atendido por Centurionsito\n\n" + datos(c, opciones); }
    private String datos(Piloto.Caso c, List<Map<String, Object>> opciones) {
        Map<String, Object> p = c.perfil(); List<Propiedad> si = confirmadas(c); var x = new ArrayList<String>();
        x.add("Cliente: " + (p.get("nombre") != null ? p.get("nombre") : c.contacto() != null ? c.contacto() + " (así aparece en WhatsApp)" : "Sin nombre todavía")); if (!c.simulado()) x.add("Teléfono: +" + c.telefono());
        x.add("Origen: WhatsApp institucional" + (c.origen() != null && c.origen().get("headline") != null ? ", anuncio «" + c.origen().get("headline") + "»" : "")); x.add("Operación: " + operacion(p));
        if (si.isEmpty()) x.add("Propiedades que le interesaron: ninguna confirmada"); else { x.add("Propiedades que le interesaron:"); for (Propiedad q : si) x.add("• ID: " + Recomendador.clave(q) + ", " + q.tipo + " en " + q.zona + ", " + (q.precioOculto ? "precio no público" : Recomendador.precio(q))); }
        x.add(Conversador.resumen(c, c.motivo(), opciones));
        x.add("Nivel de interés: " + interes(c, si)); x.add("Siguiente acción: " + siguiente(c, si));
        String falta = falta(p); if (falta != null) x.add("Falta preguntarle: " + falta);
        return String.join("\n", x);
    }
    private static boolean cita(Piloto.Caso c) { return c.cita() != null && !"CANCELADA".equals(c.cita().get("estado")); }
    static String interes(Piloto.Caso c, List<Propiedad> si) { return cita(c) ? "Alto" : si.isEmpty() ? "Inicial" : "Medio"; }
    static String siguiente(Piloto.Caso c, List<Propiedad> si) { return List.of("VENDER", "DAR_EN_RENTA").contains(String.valueOf(c.perfil().get("motivo_contacto")).toUpperCase()) ? "Preparar estudio de mercado y factibilidad, y agendar visita" : cita(c) ? "Confirmar la visita" : si.isEmpty() ? "Contactar y precisar qué busca" : "Dar información y proponer visita"; }
    static String falta(Map<String, Object> p) {
        if (List.of("VENDER", "DAR_EN_RENTA").contains(String.valueOf(p.get("motivo_contacto")).toUpperCase())) {
            Map<?, ?> x = p.get("propietario") instanceof Map<?, ?> v ? v : Map.of(); var f = new ArrayList<String>(); if (p.get("tipo_inmueble") == null && x.get("distribucion") == null) f.add("qué inmueble es"); if (x.get("ubicacion") == null) f.add("ubicación"); if (x.get("precio_esperado") == null) f.add("precio esperado"); if (p.get("plazo") == null && x.get("urgencia") == null) f.add("plazo"); return f.isEmpty() ? null : String.join(", ", f);
        }
        var f = new ArrayList<String>(); if (p.get("presupuesto") == null && !Boolean.TRUE.equals(p.get("sin_maximo"))) f.add("presupuesto"); if (Recomendador.lista(p.get("zonas")).isEmpty()) f.add("zona"); if (p.get("forma_pago") == null) f.add("forma de pago"); if (p.get("plazo") == null) f.add("plazo"); return f.isEmpty() ? null : String.join(", ", f);
    }
    /** Solo para el teléfono autorizado o el ensayo. Jamás para un cliente. */
    public String diagnostico(Piloto.Caso c, List<Map<String, Object>> opciones, String situacion) {
        Resultado r = decidir(c); String t = (c.simulado() ? "🧪 SIMULACIÓN DE ASIGNACIÓN\n\n" + datos(c, opciones) : "🧪 " + nota(c, opciones)) + "\n\n" + (r.asesorId == null ? "Pasaría a: " : "Asesor propuesto: ") + r.quien + "\nMotivo: " + r.motivo + "\nDisponibilidad: " + r.disponibilidad;
        return corto(t + "\n\nCómo se decidió:\n• " + String.join("\n• ", r.pasos)) + sello(c, situacion);
    }
    static String sello(Piloto.Caso c, String situacion) { return c.simulado() ? SELLO : "\n\nEstado: " + situacion; }
    static final String SELLO = "\n\nEstado: SIMULACIÓN\nNotificaciones enviadas al equipo: 0\nAsignaciones reales realizadas: 0";
    static String corto(String t) { return t.length() <= 3500 ? t : t.substring(0, 3500) + "…"; }
    static String operacion(Map<String, Object> p) {
        return switch (String.valueOf(p.get("motivo_contacto")).toUpperCase()) { case "VENDER" -> "Quiere vender su inmueble"; case "DAR_EN_RENTA" -> "Quiere dar en renta su inmueble"; case "INVERTIR" -> "Inversión"; default -> "VENTA".equals(p.get("operacion")) ? "Compra" : "RENTA".equals(p.get("operacion")) ? "Renta" : "Sin definir"; };
    }
}
