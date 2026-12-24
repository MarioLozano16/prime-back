package com.jlprime.api.piloto;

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
    private final JdbcTemplate jdbc; private final Repos.Asesores asesores; private final Repos.Propiedades propiedades; private final Repos.Guardias guardias; private final Repos.Eventos eventos; private final Repos.Leads leads; private final Datos d; private final Permiso permiso;
    public Simulador(JdbcTemplate jdbc, Repos.Asesores asesores, Repos.Propiedades propiedades, Repos.Guardias guardias, Repos.Eventos eventos, Repos.Leads leads, Datos d, Permiso permiso) { this.jdbc = jdbc; this.asesores = asesores; this.propiedades = propiedades; this.guardias = guardias; this.eventos = eventos; this.leads = leads; this.d = d; this.permiso = permiso; }

    private List<Asesor> reales() { return asesores.findAll().stream().filter(a -> !a.prueba).toList(); }
    private static boolean activo(Asesor a) { return a.recibe && a.estado.equals("ACTIVO"); }
    /** Mientras nadie esté activado en Salvia, su disponibilidad no se puede saber: se propone y se dice. */
    private boolean sinActivar() { return reales().stream().noneMatch(Simulador::activo); }
    private boolean puede(Asesor a, boolean sin) { return sin ? a.recibe : activo(a); }
    private static String disponible(boolean sin) { return sin ? "Pendiente: las cuentas de asesores siguen apagadas en Salvia; se confirma en 21Online" : "Verificada en Salvia"; }

    /** Quién ya lo atiende: 12 meses en Salvia o la lista de 21Online. */
    public Optional<Asesor> previo(Piloto.Caso c) {
        if (c.escenario().equals("NUEVO")) return Optional.empty();
        if (c.escenario().equals("EXISTENTE")) return Optional.ofNullable(c.protegido()).flatMap(asesores::findById);
        String t = c.simulado() ? permiso.telefono() : c.telefono(); if (t == null || t.length() < 10) return Optional.empty(); String diez = t.substring(t.length() - 10);
        return jdbc.queryForList("select l.asesor_id from lead l join cliente c on c.id = l.cliente_id where right(regexp_replace(c.telefono, '\\D', '', 'g'), 10) = ? and not c.prueba and l.asesor_id is not null and l.atendido_en is not null and l.llego_en > ? order by l.id desc limit 1", Long.class, diez, Piloto.ts(d.reloj.ahora().minus(Duration.ofDays(365)))).stream().findFirst()
            .or(() -> jdbc.queryForList("select asesor_id from cartera where right(regexp_replace(telefono, '\\D', '', 'g'), 10) = ? limit 1", Long.class, diez).stream().findFirst()).flatMap(asesores::findById).filter(a -> !a.prueba);
    }
    /** Para «cliente existente»: el que pidió por nombre o, si no, quien más propiedades activas captó. */
    public Asesor protector(String nombre) {
        var xs = reales(); if (nombre != null && !nombre.isBlank()) return xs.stream().filter(a -> com.jlprime.api.bot.Lectura.plano(a.nombre).contains(com.jlprime.api.bot.Lectura.plano(nombre.strip()))).findFirst().orElseThrow(() -> new IllegalArgumentException("No hay un asesor con ese nombre"));
        return jdbc.queryForList("select p.captador_id from propiedad p join asesor a on a.id = p.captador_id where p.estado = 'ACTIVA' and not p.prueba and not a.prueba group by 1 order by count(*) desc, 1 limit 1", Long.class).stream().findFirst().flatMap(asesores::findById).or(() -> xs.stream().findFirst()).orElseThrow(() -> new IllegalArgumentException("No hay asesores en el directorio"));
    }
    /** Lo que el cliente dijo que le interesa, en orden. Lo que solo se le mostró no cuenta. */
    public List<Propiedad> confirmadas(Piloto.Caso c) { return Recomendador.lista(c.perfil().get("confirmadas")).stream().map(propiedades::porClave).flatMap(Optional::stream).toList(); }

    public Resultado decidir(Piloto.Caso c) {
        var pasos = new ArrayList<String>(); boolean sin = sinActivar(); ZonedDateTime t = d.reloj.mx(); String motivo = String.valueOf(c.perfil().get("motivo_contacto")).toUpperCase();
        if (!Horario.abierto(t)) pasos.add("La oficina está cerrada: la entrega esperaría al " + Horario.cuandoAbre(t));
        if (List.of("INVERTIR", "DIRECCION", "QUEJA").contains(motivo)) { pasos.add("Inversión, queja o gerencia van con Dirección"); return new Resultado(null, "Dirección", "Inversión, queja o solicitud a gerencia", "No aplica", pasos); }

        Asesor suyo = previo(c).orElse(null);
        if (suyo != null) {
            pasos.add("Cliente protegido: ya lo atiende " + suyo.nombre);
            if (puede(suyo, sin)) return new Resultado(suyo.id, suyo.nombre, SUYO + (c.escenario().equals("EXISTENTE") ? " (relación simulada)" : ""), disponible(sin), pasos);
            pasos.add("No recibe clientes ahora; no se le da a otro"); return new Resultado(null, "Oficina", "Ya es cliente de " + suyo.nombre + ", que no recibe ahora: decide la oficina", "No disponible", pasos);
        }
        pasos.add(c.escenario().equals("NUEVO") ? "Cliente nuevo simulado: no se toma en cuenta su historial" : "Sin asesor previo en Salvia ni en la lista importada de 21Online");

        List<Propiedad> si = confirmadas(c); boolean ofrece = List.of("VENDER", "DAR_EN_RENTA").contains(motivo);
        if (ofrece) pasos.add("Ofrece su inmueble: no hay captador");
        else if (si.isEmpty()) pasos.add("No ha confirmado interés en una propiedad: las que solo se le mostraron no cuentan");
        else {
            Propiedad p = si.getFirst(); Asesor cap = p.captadorId == null ? null : asesores.findById(p.captadorId).filter(a -> !a.prueba).orElse(null); String k = Recomendador.clave(p);
            var otros = si.stream().skip(1).map(x -> x.captadorId).filter(x -> x != null && (cap == null || !x.equals(cap.id))).distinct().map(asesores::findById).flatMap(Optional::stream).map(a -> a.nombre).toList();
            if (!otros.isEmpty()) pasos.add("Le interesan varias: responde quien captó la primera que confirmó; se avisaría también a " + String.join(", ", otros));
            if (cap == null) pasos.add("La " + k + " no tiene captador en el directorio");
            else if (!puede(cap, sin)) pasos.add(cap.nombre + ", que captó la " + k + ", no está disponible");
            else if (eventos.comoCaptador(cap.id, d.reloj.hoy()) >= d.numero("captador_tope_dia")) pasos.add(cap.nombre + " llegó a su tope de hoy");
            else { pasos.add("Confirmó interés en la " + k + ", que captó " + cap.nombre); return new Resultado(cap.id, cap.nombre, CAPTO, disponible(sin), pasos); }
        }

        if (!d.calendarioCargado(false)) { pasos.add("No hay calendario de guardias vigente en Salvia"); return new Resultado(null, "Oficina", "Sin calendario de guardias: lo asigna la oficina", "Pendiente: la guardia de hoy está en 21Online", pasos); }
        if (!Horario.guardias(t)) { pasos.add("Fuera del horario de guardia"); return new Resultado(null, "Guardia del siguiente turno", "Después de la guardia, espera al siguiente turno", "Pendiente", pasos); }
        Asesor g = deGuardia(Set.of()).orElse(null);
        if (g != null) { pasos.add("Está de guardia y es quien menos clientes ha recibido hoy"); return new Resultado(g.id, g.nombre, "Asesor de guardia", disponible(sin), pasos); }
        pasos.add("Nadie de guardia puede recibirlo");
        Asesor m = sin ? null : reales().stream().filter(Simulador::activo).min(Comparator.comparingLong((Asesor a) -> leads.abiertosDe(a.id)).thenComparing(a -> a.id)).orElse(null);
        if (m != null) { pasos.add("Pasa a quien tiene menos clientes abiertos"); return new Resultado(m.id, m.nombre, "Asesor con menos clientes abiertos", disponible(false), pasos); }
        return new Resultado(null, "Oficina", "Nadie más puede recibirlo: lo asigna la oficina", "No disponible", pasos);
    }

    /** Quien está de guardia ahora y ha recibido menos hoy, sin los que ya no contestaron. */
    Optional<Asesor> deGuardia(Set<Long> sinEstos) {
        ZonedDateTime t = d.reloj.mx(); boolean sin = sinActivar(); if (!d.calendarioCargado(false) || !Horario.guardias(t)) return Optional.empty(); Instant hoy = d.reloj.hoy();
        return guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().filter(g -> !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)).map(g -> g.asesorId).distinct().filter(x -> !sinEstos.contains(x)).map(asesores::findById).flatMap(Optional::stream)
            .filter(a -> !a.prueba && puede(a, sin)).min(Comparator.comparingLong((Asesor a) -> eventos.recibidos(a.id, hoy)).thenComparing(a -> a.ultimoEn, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(a -> a.id));
    }
    /** La nota para el expediente: lo que la asesora necesita para no volver a preguntar. Nada de reparto ni de sistemas. */
    public String nota(Piloto.Caso c, List<Map<String, Object>> opciones) { return "PRUEBA INTERNA DE DIRECCIÓN\nNo es un cliente real: no generar citas ni compromisos.\n\nNuevo prospecto atendido por Centurionsito\n\n" + datos(c, opciones); }
    private String datos(Piloto.Caso c, List<Map<String, Object>> opciones) {
        Map<String, Object> p = c.perfil(); List<Propiedad> si = confirmadas(c); var x = new ArrayList<String>(); boolean cita = c.cita() != null && !"CANCELADA".equals(c.cita().get("estado"));
        x.add("Cliente: " + (p.get("nombre") != null ? p.get("nombre") : c.contacto() != null ? c.contacto() + " (así aparece en WhatsApp)" : "Sin nombre todavía")); if (!c.simulado()) x.add("Teléfono: +" + c.telefono());
        x.add("Origen: WhatsApp institucional" + (c.origen() != null && c.origen().get("headline") != null ? ", anuncio «" + c.origen().get("headline") + "»" : "")); x.add("Operación: " + operacion(p));
        if (si.isEmpty()) x.add("Propiedades que le interesaron: ninguna confirmada"); else { x.add("Propiedades que le interesaron:"); for (Propiedad q : si) x.add("• ID: " + Recomendador.clave(q) + ", " + q.tipo + " en " + q.zona + ", " + (q.precioOculto ? "precio no público" : Recomendador.precio(q))); }
        x.add(Conversador.resumen(c, c.motivo(), opciones));
        x.add("Nivel de interés: " + (cita ? "Alto" : si.isEmpty() ? "Inicial" : "Medio")); x.add("Siguiente acción: " + (cita ? "Confirmar la visita" : si.isEmpty() ? "Contactar y precisar qué busca" : "Dar información y proponer visita"));
        var falta = new ArrayList<String>(); if (p.get("presupuesto") == null && !Boolean.TRUE.equals(p.get("sin_maximo"))) falta.add("presupuesto"); if (Recomendador.lista(p.get("zonas")).isEmpty()) falta.add("zona"); if (p.get("forma_pago") == null) falta.add("forma de pago"); if (p.get("plazo") == null) falta.add("para cuándo"); if (!falta.isEmpty()) x.add("Falta preguntarle: " + String.join(", ", falta));
        return String.join("\n", x);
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
