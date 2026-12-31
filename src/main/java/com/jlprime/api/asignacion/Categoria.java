package com.jlprime.api.asignacion;

import com.jlprime.api.asignacion.Decisor.*;
import java.time.Duration;
import java.util.*;

/** En qué quedó cada prospecto, para contarlo una sola vez. Con los mismos hechos siempre contesta lo mismo; no lee la base ni usa IA. */
public record Categoria(String principal, List<String> motivos) {
    /**
     * Lo que se espera antes de hablar de «sin responsable»: 21Online puede tardar, el chatbot puede seguir atendiendo y Salvia lee cada 15 minutos.
     * shortcut: es un plazo fijo, no prueba que el reparto falló; ajustarlo con los tiempos medidos en la campaña.
     */
    static final Duration ESPERA = Duration.ofHours(2);
    /** alDia: 21Online se leyó bien después de ese plazo. conocida: la responsable está en el directorio. ligada: 21Online tenía la propiedad al repartir. cambio: ya cambió de responsable. vencida: la tiene quien lo atendió antes, pero esa relación ya venció según JL Prime. */
    record Hechos(Decision x, Boolean acerto, Clase clase, String actual, boolean conocida, boolean coincide, String canal, boolean propiedad, boolean ligada, boolean cambio, boolean cerrado, boolean vencida, Duration edad, boolean alDia, boolean duplicado) { }

    static Categoria de(Hechos h) {
        String p = principal(h); var m = new ArrayList<String>(); boolean whatsapp = h.canal != null && h.canal.equalsIgnoreCase("WhatsApp"), redes = h.canal != null && h.canal.matches("(?i).*(messenger|instagram).*");
        if (h.cambio && !p.equals("INTERVENCION_MANUAL")) m.add("CAMBIO_DE_RESPONSABLE"); if (h.duplicado) m.add("POSIBLE_DUPLICADO");
        if (h.acerto == null && h.x.que() == Que.ASIGNAR && h.coincide) m.add("COINCIDE_CON_LO_QUE_SE_SABE");
        if (h.propiedad && !h.ligada) m.add("PROPIEDAD_DESPUES"); if (h.cerrado) m.add("FUERA_DE_HORARIO");
        boolean suya = Decisor.SU_ASESOR.equals(h.x.regla());
        if (!suya && !h.ligada && whatsapp) m.add("PREVENIBLE_MARKETING"); if (!suya && !h.ligada && redes) m.add("CANAL_SIN_RECONOCIMIENTO");
        // Comprobado, con destino claro y que nadie ha movido. Que se repita no basta, y hoy 21Online no permite hacerlo desde otro sistema.
        if ((p.equals("INCORRECTA") && !h.cambio || p.equals("SIN_RESPONSABLE") && h.x.que() == Decisor.Que.ASIGNAR && h.x.certeza() == Decisor.Certeza.ALTA) && h.x.externo() != null) m.add("AUTOMATIZABLE");
        return new Categoria(p, List.copyOf(m));
    }
    private static String principal(Hechos h) {
        if (h.actual == null) return h.edad.compareTo(ESPERA) < 0 ? "PENDIENTE" : h.alDia ? "SIN_RESPONSABLE" : "SINCRONIZACION";
        if (!h.conocida) return "ASESORA_NO_IDENTIFICADA";
        if (Boolean.TRUE.equals(h.acerto)) return switch (h.x.regla()) { case Decisor.SU_ASESOR -> "CLIENTE_CONSERVADO"; case Decisor.CAPTADOR -> "CAPTADORA"; case Decisor.GUARDIA -> "GUARDIA"; default -> "CORRECTA"; };
        // Lo que explica una regla distinta entre las dos partes no es un error de reparto. La guardia de Salvia puede no ser la de 21Online: ahí solo hay sospecha.
        if (Boolean.FALSE.equals(h.acerto)) return h.vencida || h.clase.clase().equals("DIFERENCIA_POLITICA") && h.ligada ? "EXCEPCION_COMERCIAL" : List.of(Decisor.SU_ASESOR, Decisor.CAPTADOR).contains(h.x.regla()) ? "INCORRECTA" : "POSIBLE_INCORRECTA";
        if (h.cambio) return "INTERVENCION_MANUAL";
        return switch (h.x.regla()) {
            case "CAPTADOR_NO_VISIBLE", "PROPIEDAD_DESCONOCIDA" -> "CAPTADORA_NO_IDENTIFICADA";
            case "SIN_CALENDARIO", "SIN_EQUIPO", "SIGUIENTE_TURNO" -> "GUARDIA_NO_VERIFICABLE";
            case "SU_ASESOR_NO_RECIBE", "NADIE" -> "EXCEPCION_COMERCIAL";
            case Decisor.GUARDIA, Decisor.MENOS -> h.propiedad ? "INSUFICIENTE" : h.coincide ? "PROPIEDAD_NO_IDENTIFICADA" : "POSIBLE_INCORRECTA";
            default -> "INSUFICIENTE";
        };
    }
}
