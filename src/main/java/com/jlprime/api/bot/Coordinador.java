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
    private static final String FIRMA = "\n\nCENTURY 21 JL Prime";
    private final Repos.Clientes clientes; private final Repos.Leads leads; private final Repos.Propiedades propiedades;
    private final Repos.Mensajes mensajes; private final Repos.Asesores asesores; private final Repos.Salidas salidas;
    private final Motor motor; private final Datos d; private final Ia ia; private final Config cfg;

    public Coordinador(Repos.Clientes clientes, Repos.Leads leads, Repos.Propiedades propiedades, Repos.Mensajes mensajes, Repos.Asesores asesores,
                       Repos.Salidas salidas, Motor motor, Datos d, Ia ia, Config cfg) {
        this.clientes = clientes; this.leads = leads; this.propiedades = propiedades; this.mensajes = mensajes; this.asesores = asesores;
        this.salidas = salidas; this.motor = motor; this.d = d; this.ia = ia; this.cfg = cfg;
    }

    /** México a 10 dígitos; otros países con su lada. Un ID de Instagram o Messenger no es un teléfono. */
    public static String telefono(String s) {
        String n = s == null ? "" : s.replaceAll("\\D", "");
        if (n.length() == 10) return n;
        if (n.length() == 12 && n.startsWith("52")) return n.substring(2);
        if (n.length() == 13 && n.startsWith("521")) return n.substring(3);
        return n.length() >= 11 && n.length() <= 14 ? n : null;
    }

    public record Llegada(String canal, String nombre, String telefono, String correo, String texto, String clave, String tipo) { }

    public Lead llega(Llegada x, Optional<Ia.Datos> leido) {
        d.cerrojo();
        String tel = telefono(x.telefono), correo = x.correo == null || x.correo.isBlank() ? null : x.correo.strip().toLowerCase();
        if (tel == null && correo == null) throw new IllegalArgumentException("Hace falta un teléfono o un correo válido");
        // Se une por teléfono o correo, nunca por nombre.
        Cliente c = (tel == null ? Optional.<Cliente>empty() : clientes.findByTelefono(tel)).or(() -> correo == null ? Optional.empty() : clientes.findByCorreoIgnoreCase(correo)).orElseGet(Cliente::new);
        if (c.nombre == null) c.nombre = x.nombre == null || x.nombre.isBlank() ? "Sin nombre" : x.nombre.strip().substring(0, Math.min(120, x.nombre.strip().length()));
        if (c.telefono == null) c.telefono = tel;
        if (c.correo == null && (correo == null || clientes.findByCorreoIgnoreCase(correo).isEmpty())) c.correo = correo;
        boolean porWhatsapp = x.canal.equals("WHATSAPP");
        if (porWhatsapp) c.ultimoEntranteEn = d.reloj.ahora();
        c = clientes.save(c);

        Lectura r = Lectura.de(x.texto == null ? "" : x.texto);
        Lead l = leads.abierto(c.id).orElse(null);
        boolean nuevo = l == null;
        if (nuevo) {
            l = new Lead();
            l.clienteId = c.id; l.canal = x.canal; l.llegoEn = l.etapaEn = d.reloj.ahora();
        }
        completar(l, r, leido, x.tipo);
        String clave = x.clave != null && !x.clave.isBlank() ? x.clave.strip() : r.clave();
        Propiedad p = clave == null ? null : propiedades.findByClaveIgnoreCase(clave).orElse(null);
        Long otra = p != null && l.propiedadId != null && !p.id.equals(l.propiedadId) ? p.captadorId : null;
        if (l.propiedadId == null && p != null) l.propiedadId = p.id;
        l = leads.saveAndFlush(l);
        if (nuevo) d.evento(l, "LLEGO", "Llegó por " + x.canal, "cliente");
        boolean hablaPersona = !nuevo && ultimoDePersona(c.id).isAfter(d.reloj.ahora().minus(Duration.ofHours(24)));
        if (x.texto != null && !x.texto.isBlank()) guardar(l, "CLIENTE", x.texto, x.canal, null, null);
        if (otra != null) {                                      // segunda propiedad: el primero se queda, al otro captador se le avisa
            Asesor cap = asesores.findById(otra).orElseThrow();
            if (!cap.id.equals(l.asesorId)) d.alAsesor(l, cap, "INFORMATIVO", "aviso_segunda_propiedad", List.of(p.clave), "Un cliente que ya tiene asesor preguntó también por " + p.clave + ".", Map.of());
        }

        if (r.baja()) { c.baja = true; salidas.cancelarAutomaticas(l.id, "El cliente pidió BAJA"); d.evento(l, "BAJA", "Pidió no recibir mensajes", "cliente"); d.alerta(l, "BAJA", c.nombre + " pidió BAJA", false); return l; }
        if (r.queja() || r.gerencia()) {
            salidas.cancelarAutomaticas(l.id, "Atención a clientes");
            if (l.reparto.equals("ATENDIDO")) d.alerta(l, "QUEJA", c.nombre + " tiene una queja o pide a gerencia", true);
            else motor.direccion(l, "QUEJA", c.nombre + " tiene una queja o pide a gerencia");
            return l;
        }
        if (nuevo) motor.asignar(l);
        else if (l.reparto.equals("ATENDIDO") && !hablaPersona) motor.volvio(l);
        if (porWhatsapp) contestar(l, c, r, p, hablaPersona);
        return l;
    }

    private java.time.Instant ultimoDePersona(Long cliente) {
        return mensajes.findByClienteIdOrderByEnAscIdAsc(cliente).stream().filter(m -> m.autor.equals("PERSONA")).map(m -> m.en).max(Comparator.naturalOrder()).orElse(java.time.Instant.EPOCH);
    }
    private void completar(Lead l, Lectura r, Optional<Ia.Datos> ia, String tipo) {
        if (l.tipo.equals("SIN_TIPO")) { String t = tipo != null && !tipo.isBlank() ? tipo : r.tipo() != null ? r.tipo() : ia.map(Ia.Datos::tipo).orElse(null); if (t != null) l.tipo = t; }
        if (r.zona() != null) l.zona = r.zona(); else if (l.zona == null) l.zona = ia.map(Ia.Datos::zona).orElse(null);
        if (r.presupuesto() != null) l.presupuesto = r.presupuesto(); else if (l.presupuesto == null) l.presupuesto = ia.map(Ia.Datos::presupuesto).orElse(null);
        if (r.formaPago() != null) l.formaPago = r.formaPago(); else if (l.formaPago == null) l.formaPago = ia.map(Ia.Datos::formaPago).orElse(null);
        if (r.plazo() != null) l.plazo = r.plazo(); else if (l.plazo == null) l.plazo = ia.map(Ia.Datos::plazo).orElse(null);
        if (r.colega()) l.colega = true;
    }
    public Mensaje guardar(Lead l, String autor, String texto, String canal, Long usuario, Long salida) {
        Mensaje m = new Mensaje();
        m.clienteId = l.clienteId; m.leadId = l.id; m.autor = autor; m.texto = texto; m.canal = canal; m.usuarioId = usuario; m.salidaId = salida; m.en = d.reloj.ahora();
        return mensajes.save(m);
    }

    private void contestar(Lead l, Cliente c, Lectura r, Propiedad p, boolean hablaPersona) {
        if (!d.botActivo() || l.botPausado || c.baja || hablaPersona || Horario.cerrado(d.reloj.mx().toLocalDate()) || l.nivel != null && l.nivel.equals("DIRECCION")) return;
        List<String> partes = new ArrayList<>();
        if (!l.saludado) partes.add("¡Hola! 🏡✨ Gracias por escribir a CENTURY 21 JL Prime.");
        if (r.humano() && !l.colega) {
            d.alerta(l, "PIDE_ASESOR", c.nombre + " pide hablar con un asesor", false);
            partes.add("Claro, ya avisamos a su asesor para que le escriba por este medio.");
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
            if (falta != null) { partes.add(pregunta(falta)); l.pregunta = falta; }
            else {
                l.pregunta = null;
                if (List.of("NUEVO", "CONTACTADO").contains(l.etapa) && !l.tipo.equals("SIN_TIPO")) {
                    l.etapa = "CALIFICADO"; l.etapaEn = d.reloj.ahora();
                    d.evento(l, "CALIFICADO", resumen(l), "bot");
                    if (l.asesorId != null) d.alAsesor(l, asesores.findById(l.asesorId).orElseThrow(), "INFORMATIVO", "resumen_cliente", List.of(c.nombre, resumen(l)), c.nombre + ": " + resumen(l), Map.of());
                    partes.add("Muchas gracias, ya tenemos lo necesario. Su asesor le escribe por este medio.");
                }
            }
        }
        if (partes.isEmpty() || partes.size() == 1 && !l.saludado) partes.add("Su asesor le escribe por este medio para atenderle.");
        if (!l.saludado) partes.add("Aviso de privacidad: " + cfg.avisoPrivacidad());
        l.saludado = true;
        String texto = String.join("\n\n", partes) + FIRMA;
        Salida s = d.alCliente(l, c, "TEXTO", texto, "BOT", null, true);
        guardar(l, "BOT", texto, "WHATSAPP", null, s.id);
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
        List<Propiedad> ok = propiedades.opciones(l.tipo.equals("COMPRADOR") ? "VENTA" : "RENTA", min, max, PageRequest.of(0, 100)).stream().filter(p -> Lectura.plano(p.zona).contains(zona)).limit(3).toList();
        return ok.isEmpty() ? Optional.empty() : Optional.of("Estas opciones van con lo que busca:\n\n" + String.join("\n\n", ok.stream().map(Coordinador::ficha).toList()));
    }
}
