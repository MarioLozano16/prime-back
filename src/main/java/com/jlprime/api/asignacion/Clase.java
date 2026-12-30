package com.jlprime.api.asignacion;

import com.jlprime.api.asignacion.Decisor.*;

/** Por qué un prospecto llegó con quien llegó. Que 21Online siga su propia configuración no es un error suyo, aunque JL Prime quiera otra cosa. */
public record Clase(String clase, String porque) {
    /**
     * primero: a quién se lo dio 21Online. ligada: 21Online ya tenía la propiedad al repartir. mensajeria: entró por WhatsApp, Messenger o Instagram.
     * nuevo: ya regía «su asesora; si no, la captadora; de respaldo, la guardia».
     */
    static Clase de(Decision x, Boolean acerto, String primero, boolean ligada, boolean mensajeria, boolean nuevo, Persona captador) {
        if (primero == null) return new Clase("INTERVENCION", "Todavía no tiene asesora en 21Online. Puede estar en espera o con el chatbot: la API no lo dice" + (nuevo ? "" : ". También pasa cuando no hay guardia en turno ni en las siguientes 24 horas"));
        if (acerto == null) return x.que() == Que.OFICINA || x.que() == Que.DIRECCION || x.regla().equals("PROPIEDAD_AMBIGUA") ? new Clase("INTERVENCION", x.motivo()) : new Clase("SIN_INFORMACION", x.faltan().isEmpty() ? x.motivo() : x.faltan().getFirst());
        if (acerto) return new Clase(switch (x.regla()) { case Decisor.SU_ASESOR -> "CORRECTA_CLIENTE"; case Decisor.CAPTADOR -> "CORRECTA_CAPTADOR"; case Decisor.GUARDIA -> "CORRECTA_GUARDIA"; default -> "CORRECTA_CARGA"; }, x.motivo());
        boolean contacto = mensajeria && !nuevo;      // con la regla «Contacto» activa, todo mensaje nuevo va a la guardia
        return switch (x.regla()) {
            case Decisor.SU_ASESOR -> contacto ? politica("La regla «Contacto» de 21Online manda a la guardia sin ver si ya tenía asesora") : aclarar("21Online debía dárselo a su asesora");
            case Decisor.CAPTADOR -> !ligada ? politica("21Online no tenía la propiedad ligada al repartirlo; solo Salvia sabe cuál pidió") : contacto ? politica("La regla «Contacto» de 21Online manda a la guardia aunque haya propiedad") : aclarar("21Online tenía la propiedad ligada. Puede que allá la captadora no estuviera disponible");
            case Decisor.GUARDIA -> captador != null && primero.equals(captador.externo()) ? politica("21Online se lo dio a quien captó la propiedad. En JL Prime no le tocaba: " + x.descartados().stream().filter(d -> d.quien().equals(captador.nombre())).map(Descartado::porque).findFirst().orElse("va con la guardia"))
                : !ligada && !mensajeria && !nuevo ? politica("Sin propiedad ligada, 21Online se lo da a quien tiene menos prospectos, no a la guardia") : aclarar("No coincide con la guardia capturada en Salvia: puede ser distinta a la de 21Online");
            default -> politica("Sin guardia en turno, 21Online busca a quien empiece en las siguientes 24 horas" + (nuevo ? " y, si tampoco hay, a quien tiene menos leads" : "") + "; JL Prime lo da a quien tiene menos clientes");
        };
    }
    private static Clase politica(String t) { return new Clase("DIFERENCIA_POLITICA", t); }
    private static Clase aclarar(String t) { return new Clase("POR_ACLARAR", t + ". Vean «¿Por qué se asignó así?» en 21Online"); }
}
