package com.jlprime.api.bot;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.math.*;
import java.text.NumberFormat;
import java.time.Duration;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recibe a cada cliente, une sus canales, lo pone en el reparto y contesta por WhatsApp pidiendo un solo dato a la vez. */
@Service
@Transactional
public class Coordinador {
    /** Ya no se agrega: solo sirve para quitarla de los mensajes viejos que lee la IA. */
    static final String FIRMA = "\n\nCENTURY 21 JL Prime";
    private final Repos.Clientes clientes; private final Repos.Leads leads; private final Repos.Propiedades propiedades;
    private final Repos.Mensajes mensajes; private final Repos.Asesores asesores; private final Repos.Salidas salidas;
    private final Repos.Turnos turnos; private final Motor motor; private final Datos d; private final OpenAi ia; private final Config cfg; private final com.jlprime.api.canal.Redes redes;

    public Coordinador(Repos.Clientes clientes, Repos.Leads leads, Repos.Propiedades propiedades, Repos.Mensajes mensajes, Repos.Asesores asesores,
                       Repos.Salidas salidas, Repos.Turnos turnos, Motor motor, Datos d, OpenAi ia, Config cfg, com.jlprime.api.canal.Redes redes) {
        this.redes = redes;
        this.clientes = clientes; this.leads = leads; this.propiedades = propiedades; this.mensajes = mensajes; this.asesores = asesores;
        this.salidas = salidas; this.turnos = turnos; this.motor = motor; this.d = d; this.ia = ia; this.cfg = cfg;
    }

    private static final java.util.regex.Pattern MX = java.util.regex.Pattern.compile("(?:(?:00)?52(?:1|01|044|045)?|01|044|045)?(\\d{10})");
    /** México a 10 dígitos; otros países con su lada. Un ID de Instagram o Messenger no es un teléfono. */
    public static String telefono(String s) {
        String n = s == null ? "" : s.replaceAll("\\D", "");
        // 52, 521 y los prefijos que ya no se marcan (01, 044, 045), que la gente todavía escribe
        var mx = MX.matcher(n); if (mx.matches()) return mx.group(1);
        return n.length() >= 11 && n.length() <= 14 ? n : null;
    }

    public record Llegada(String canal, String nombre, String telefono, String correo, String texto, String clave, String tipo, String origen, String origenUrl, String red) {
        public Llegada(String canal, String nombre, String telefono, String correo, String texto, String clave, String tipo, String origen, String origenUrl) { this(canal, nombre, telefono, correo, texto, clave, tipo, origen, origenUrl, null); }
        public Llegada(String canal, String nombre, String telefono, String correo, String texto, String clave, String tipo) { this(canal, nombre, telefono, correo, texto, clave, tipo, null, null); }
    }

    public Lead llega(Llegada x) {
        d.cerrojo();
        String tel = telefono(x.telefono), correo = x.correo == null || x.correo.isBlank() ? null : x.correo.strip().toLowerCase();
        if (tel == null && correo == null && x.red == null) throw new IllegalArgumentException("Hace falta un teléfono o un correo válido");
        // Se une por teléfono o correo, nunca por nombre.
        Cliente c = (x.red == null ? Optional.<Cliente>empty() : x.canal.equals("FACEBOOK") ? clientes.findByFacebookId(x.red) : clientes.findByInstagramId(x.red)).or(() -> tel == null ? Optional.<Cliente>empty() : clientes.findByTelefono(tel)).or(() -> correo == null ? Optional.empty() : clientes.findByCorreoIgnoreCase(correo)).orElseGet(Cliente::new);
        if (c.nombre == null) c.nombre = x.nombre == null || x.nombre.isBlank() ? "Sin nombre" : x.nombre.strip().substring(0, Math.min(120, x.nombre.strip().length()));
        if (c.telefono == null) c.telefono = tel;
        if (c.correo == null && (correo == null || clientes.findByCorreoIgnoreCase(correo).isEmpty())) c.correo = correo;
        if (x.red != null) { if (x.canal.equals("FACEBOOK")) c.facebookId = x.red; else c.instagramId = x.red; }
        boolean enLinea = x.canal.equals("WHATSAPP") || x.red != null;
        if (enLinea) { c.ultimoEntranteEn = d.reloj.ahora(); c.ultimoCanal = x.canal; }
        c = clientes.save(c); final Cliente cliente = c;

        Lectura r = Lectura.de(x.texto == null ? "" : x.texto);
        Lead l = leads.abierto(c.id).orElse(null);
        boolean nuevo = l == null;
        if (nuevo) {
            l = new Lead();
            l.clienteId = c.id; l.canal = x.canal; l.llegoEn = l.etapaEn = d.reloj.ahora();
        }
        if (l.tipo.equals("SIN_TIPO") && x.tipo != null && !x.tipo.isBlank()) l.tipo = x.tipo;
        String clave = x.clave != null && !x.clave.isBlank() ? x.clave.strip() : r.clave() != null ? r.clave() : x.origen == null ? null : Lectura.de(x.origen + " " + (x.origenUrl == null ? "" : x.origenUrl)).clave();
        String origen = x.origen != null ? x.origen : Lectura.portal(x.texto == null ? "" : x.texto);
        if (origen != null) { l.origen = origen; l.origenUrl = x.origenUrl; }
        Propiedad p = clave == null ? null : propiedades.porClave(clave).filter(z -> z.prueba == cliente.prueba && !z.estado.equals("BORRADOR")).orElse(null);
        l = leads.saveAndFlush(l);
        if (nuevo) d.evento(l, "LLEGO", "Llegó por " + x.canal + (origen == null ? "" : " · " + origen.substring(0, Math.min(200, origen.length()))), "cliente");
        if (nuevo && !c.prueba && leads.llegaronDesde(d.reloj.ahora().minus(Duration.ofMinutes(15))) > 25) d.alertaDelDia("RAFAGA", "Llegaron más de 25 clientes en 15 minutos. Revisen si es una campaña o algo anormal.");
        boolean hablaPersona = !nuevo && hablaPersona(c.id);
        if (x.texto != null && !x.texto.isBlank()) guardar(l, "CLIENTE", x.texto, x.canal, null, null);
        if (hablaPersona && l.asesorId != null && l.reparto.equals("ATENDIDO") && x.texto != null && !x.texto.isBlank() && !r.baja()) d.reenviar(l, asesores.findById(l.asesorId).orElseThrow(), c, x.texto);
        if (p != null) ligar(l, p);
        String dio = c.telefono == null ? Lectura.telefono(x.texto) : null;      // por redes el teléfono llega escrito en la plática
        if (dio != null) { if (clientes.findByTelefono(dio).isEmpty()) { c.telefono = dio; d.evento(l, "DATO", "Dio su teléfono", "cliente"); } else d.alerta(l, "POSIBLE_DUPLICADO", c.nombre + " dio un teléfono que ya es de otro cliente: revisen si es la misma persona", false); }
        if (r.baja()) { baja(l, c); return l; }
        if (enLinea && ia.listo() && (!c.prueba || c.pruebaIa) && puedeHablar(l, c)) {      // conversa la IA; si no puede, el turno acaba en las reglas fijas
            if (!nuevo && l.reparto.equals("ATENDIDO")) motor.volvio(l);
            turno(l);
            return l;
        }
        reglas(l, c, r, p, enLinea, hablaPersona);
        return l;
    }
    /** Reglas fijas: leen, reparten y contestan sin IA. */
    private void reglas(Lead l, Cliente c, Lectura r, Propiedad p, boolean porWhatsapp, boolean hablaPersona) {
        completar(l, r);
        if (r.queja() || r.gerencia()) {
            salidas.cancelarAutomaticas(l.id, "Atención a clientes");
            if (l.reparto.equals("ATENDIDO")) d.alerta(l, "QUEJA", c.nombre + " tiene una queja o pide a gerencia", true);
            else motor.direccion(l, "QUEJA", c.nombre + " tiene una queja o pide a gerencia");
            return;
        }
        if (l.reparto.equals("PENDIENTE") && l.asignadoEn == null) motor.asignar(l);
        else if (l.reparto.equals("ATENDIDO") && !hablaPersona) motor.volvio(l);
        if (porWhatsapp) contestar(l, c, r, p, hablaPersona);
    }
    /** La IA no pudo: contestan las reglas fijas con lo último que escribió el cliente. */
    public void respaldo(Lead l, Cliente c) {
        List<Mensaje> ms = mensajes.findByClienteIdOrderByEnAscIdAsc(c.id);
        int i = ms.size(); while (i > 0 && ms.get(i - 1).autor.equals("CLIENTE")) i--;
        Lectura r = Lectura.de(String.join("\n", ms.subList(i, ms.size()).stream().map(m -> m.texto).toList()));
        Propiedad p = r.clave() == null ? null : propiedades.porClave(r.clave()).filter(z -> z.prueba == c.prueba && !z.estado.equals("BORRADOR")).orElse(null);
        reglas(l, c, r, p, true, hablaPersona(c.id));
    }
    /** El último mensaje se quedó sin respuesta y ya nadie lo impide: la IA retoma. */
    boolean retomar(Lead l, Cliente c) { if (!ia.listo() || !puedeHablar(l, c)) return false; if (l.reparto.equals("ATENDIDO")) motor.volvio(l); turno(l); return true; }
    private void turno(Lead l) {
        java.time.Instant ahora = d.reloj.ahora();
        Turno t = turnos.findByLeadIdAndEstado(l.id, "PENDIENTE").orElseGet(Turno::new);
        if (t.id != null && t.intentos > 0) return;              // ya está pensando: al terminar verá el mensaje nuevo
        if (t.id == null) { t.leadId = l.id; t.creadoEn = ahora; }
        t.noAntes = ahora.plusMillis(1500);                      // espera por si el cliente sigue escribiendo
        turnos.save(t);
    }
    public boolean puedeHablar(Lead l, Cliente c) { return permitido(l, c) && !"DIRECCION".equals(l.nivel); }
    /** Lo que calla a cualquier respuesta automática. En los casos de prueba no hace falta encender el bot. */
    boolean permitido(Lead l, Cliente c) {
        return (c.ultimoCanal.equals("WHATSAPP") || redes.responde()) && (c.prueba || d.botActivo()) && !l.botPausado && !c.baja && !l.cerrado() && !hablaPersona(c.id);
    }
    /** Todas quedan en su historia. Si pide otra antes de tener asesor, lo suyo es de la guardia; si ya lo tiene, no cambia y al captador de la otra solo se le avisa. */
    public void ligar(Lead l, Propiedad p) {
        if (l.propiedadId == null) { l.propiedadId = p.id; return; }
        if (p.id.equals(l.propiedadId) || motor.otras(l).contains(p.clave)) return; d.evento(l, Motor.OTRA_PROPIEDAD, p.clave, "cliente");
        if (l.asesorId == null || p.captadorId == null || p.captadorId.equals(l.asesorId)) return;
        d.alAsesor(l, asesores.findById(p.captadorId).orElseThrow(), "INFORMATIVO", "aviso_segunda_propiedad", List.of(p.clave), "Un cliente que ya tiene asesor preguntó también por " + p.clave + ".", Map.of());
    }
    public void baja(Lead l, Cliente c) {
        c.baja = true; salidas.cancelarAutomaticas(l.id, "El cliente pidió BAJA");
        d.evento(l, "BAJA", "Pidió no recibir mensajes", "cliente"); d.alerta(l, "BAJA", c.nombre + " pidió BAJA", false);
    }
    public boolean calificar(Lead l, Cliente c, String autor) {
        if (falta(l) != null || !List.of("NUEVO", "CONTACTADO").contains(l.etapa)) return false;
        l.etapa = "CALIFICADO"; l.etapaEn = d.reloj.ahora();
        d.evento(l, "CALIFICADO", resumen(l), autor);
        if (l.asesorId != null) d.alAsesor(l, asesores.findById(l.asesorId).orElseThrow(), "INFORMATIVO", "resumen_cliente", List.of(c.nombre, resumen(l)), c.nombre + ": " + resumen(l), Map.of());
        return true;
    }
    /** Manda y registra una respuesta automática, tal cual: sin enlaces ni firmas añadidas. */
    public void responder(Lead l, Cliente c, String texto) {
        l.saludado = true;
        Salida s = d.alCliente(l, c, "TEXTO", texto, "BOT", null, true);
        guardar(l, "BOT", texto, s.canal, null, s.id);
    }

    public String ultimoDelCliente(Long lead) {
        return leads.findById(lead).map(l -> mensajes.findByClienteIdOrderByEnAscIdAsc(l.clienteId).stream().filter(m -> m.autor.equals("CLIENTE")).reduce((a, b) -> b).map(m -> m.texto.replaceAll("\\s+", " ").strip()).orElse(null)).orElse(null);
    }
    private boolean hablaPersona(Long cliente) { return ultimoDePersona(cliente).isAfter(d.reloj.ahora().minus(Horario.calla(d.reloj.mx()))); }
    private java.time.Instant ultimoDePersona(Long cliente) {
        return mensajes.findByClienteIdOrderByEnAscIdAsc(cliente).stream().filter(m -> m.autor.equals("PERSONA")).map(m -> m.en).max(Comparator.naturalOrder()).orElse(java.time.Instant.EPOCH);
    }
    private void completar(Lead l, Lectura r) {
        if (l.tipo.equals("SIN_TIPO") && r.tipo() != null) l.tipo = r.tipo();
        if (r.zona() != null) l.zona = r.zona();
        if (r.presupuesto() != null) l.presupuesto = r.presupuesto();
        if (r.formaPago() != null) l.formaPago = r.formaPago();
        if (r.plazo() != null) l.plazo = r.plazo();
        if (r.colega()) l.colega = true;
    }
    public Mensaje guardar(Lead l, String autor, String texto, String canal, Long usuario, Long salida) {
        Mensaje m = new Mensaje();
        m.clienteId = l.clienteId; m.leadId = l.id; m.autor = autor; m.texto = texto; m.canal = canal; m.usuarioId = usuario; m.salidaId = salida; m.en = d.reloj.ahora();
        return mensajes.save(m);
    }

    private void contestar(Lead l, Cliente c, Lectura r, Propiedad p, boolean hablaPersona) {
        if (hablaPersona || !puedeHablar(l, c)) return;
        List<String> partes = new ArrayList<>();
        if (!l.saludado) partes.add(d.saludo().orElse("¡Hola! 🏡✨ Soy Centurionsito, el asistente digital de CENTURY 21 JL Prime."));
        if (r.humano() && !l.colega) {
            d.alerta(l, "PIDE_ASESOR", c.nombre + " pide hablar con un asesor", false);
            partes.add("Claro, ya registré su solicitud para que un asesor le escriba por este medio.");
            l.pregunta = null;
        } else if (l.colega) {
            partes.add("Con gusto colaboramos con colegas: compartimos el 50 % de la comisión. Su asesor le confirma los detalles.");
        } else {
            if (p != null) partes.add(p.estado.equals("ACTIVA") ? ficha(p) : "La propiedad " + p.clave + " ya no está disponible. Con gusto le mostramos opciones parecidas.");
            if (r.visita()) {
                d.alerta(l, "PIDE_VISITA", c.nombre + " quiere agendar una visita", false);
                partes.add("Con gusto. Su asesor le confirma día y hora disponibles para la visita.");
            }
            String falta = falta(l);
            boolean busca = l.tipo.equals("COMPRADOR") || l.tipo.equals("ARRENDATARIO");
            if (busca && l.zona != null && l.presupuesto != null && (r.zona() != null || r.presupuesto() != null) && (p == null || !p.estado.equals("ACTIVA"))) opciones(l).ifPresent(partes::add);
            if (falta == null && c.telefono == null && !"telefono".equals(l.pregunta)) { partes.add("¿Me comparte su número de WhatsApp para que su asesor le escriba?"); l.pregunta = "telefono"; }
            else if (falta != null) { partes.add(pregunta(falta)); l.pregunta = falta; }
            else {
                l.pregunta = null;
                if (calificar(l, c, "bot"))
                    partes.add("Muchas gracias, ya tenemos lo necesario. Su asesor le escribe por este medio.");
            }
        }
        if (partes.isEmpty() || partes.size() == 1 && !l.saludado) partes.add("Su asesor le escribe por este medio para atenderle.");
        responder(l, c, String.join("\n\n", partes));
    }

    static String falta(Lead l) {
        if (l.tipo.equals("SIN_TIPO")) return "tipo";
        if (l.zona == null && l.propiedadId == null) return "zona";
        if (l.presupuesto == null) return "presupuesto";
        if (l.plazo == null) return "plazo";
        return l.tipo.equals("COMPRADOR") && l.formaPago == null ? "forma_pago" : null;
    }
    private static String pregunta(String falta) {
        return switch (falta) {
            case "tipo" -> "¿Busca comprar, rentar, vender o dar en renta un inmueble?";
            case "zona" -> "¿En qué zona o colonia?";
            case "presupuesto" -> "¿Qué precio o renta mensual tiene en mente?";
            case "plazo" -> "¿Para cuándo lo necesita?";
            default -> "¿Sería de contado, con crédito bancario, Infonavit o Fovissste?";
        };
    }
    private String resumen(Lead l) {
        return String.join(" · ", java.util.stream.Stream.of(l.tipo.toLowerCase(), l.zona, l.presupuesto == null ? null : dinero(l.presupuesto), l.plazo, l.formaPago).filter(Objects::nonNull).toList());
    }
    private static String dinero(BigDecimal n) { return "$" + NumberFormat.getIntegerInstance(Locale.US).format(n) + " MXN"; }
    private static String ficha(Propiedad p) {
        return p.titulo + " (" + p.clave + ")\n" + p.zona + " · $" + NumberFormat.getIntegerInstance(Locale.US).format(p.precio) + " " + p.moneda + (p.operacion.equals("RENTA") ? " al mes" : "")
                + (p.caracteristicas.isBlank() ? "" : "\n" + p.caracteristicas) + (p.fichaUrl == null ? "" : "\n" + p.fichaUrl) + "\nSujeto a disponibilidad y confirmación del asesor.";
    }
    /** Hasta 3 propiedades propias, en la zona y ±10 % del presupuesto. Si no hay, no se inventa nada. */
    private Optional<String> opciones(Lead l) {
        BigDecimal max = l.presupuesto.multiply(new BigDecimal("1.1")), min = l.presupuesto.multiply(new BigDecimal("0.9"));
        String zona = Lectura.plano(l.zona);
        List<Propiedad> ok = propiedades.opciones(l.tipo.equals("COMPRADOR") ? "VENTA" : "RENTA", min, max, clientes.findById(l.clienteId).orElseThrow().prueba, PageRequest.of(0, 100)).stream().filter(p -> Lectura.plano(p.zona).contains(zona)).limit(3).toList();
        return ok.isEmpty() ? Optional.empty() : Optional.of("Estas opciones van con lo que busca:\n\n" + String.join("\n\n", ok.stream().map(Coordinador::ficha).toList()));
    }
}
