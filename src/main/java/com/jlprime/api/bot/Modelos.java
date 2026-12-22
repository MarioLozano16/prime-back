package com.jlprime.api.bot;

import java.util.regex.Pattern;

/** Elige el modelo con reglas fijas, no lo decide la IA: el económico para lo normal y el avanzado para lo delicado o de análisis. */
public final class Modelos {
    public record Eleccion(boolean avanzado, String motivo) { }
    private static final int ACENTOS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern DELICADO = Pattern.compile("\\b(quejas?|demandas?|demandar|abogad[oa]s?|notari[oa]s?|escrituras?|escriturar|herencia|intestad[oa]|sucesi[oó]n|testamento|embargo|gravamen|divorcio|copropiedad|fideicomiso|contraoferta|permuta|isr|impuestos?|fraude|estafa)\\b", ACENTOS),
            ANALISIS = Pattern.compile("(por qu[eé]|compar|analiz|an[aá]lisis|recom[ie]|prioriz|estrateg|tendencia|riesgo|causa|patr[oó]n|deber[ií]a|conviene|mejorar|cuello)", ACENTOS);
    private Modelos() { }

    public static Eleccion cliente(String dijo, String tipo, boolean fallo, boolean ahorro) {
        if (fallo) return new Eleccion(false, "Segundo intento con el modelo económico");
        String motivo = DELICADO.matcher(dijo).find() ? "Tema delicado" : dijo.length() > 500 ? "Mensaje largo" : dijo.chars().filter(c -> c == '?').count() >= 3 ? "Varias preguntas a la vez" : tipo.equals("INVERSIONISTA") ? "Cliente inversionista" : null;
        return elegir(motivo, "Conversación habitual", ahorro);
    }
    public static Eleccion direccion(String pregunta, boolean ahorro) {
        return elegir(ANALISIS.matcher(pregunta).find() ? "Pide análisis" : pregunta.length() > 250 ? "Consulta larga" : null, "Consulta directa", ahorro);
    }
    private static Eleccion elegir(String motivo, String normal, boolean ahorro) {
        if (motivo == null) return new Eleccion(false, normal);
        return ahorro ? new Eleccion(false, motivo + ", pero se ahorra: queda poco presupuesto") : new Eleccion(true, motivo);
    }
}
