package com.jlprime.api.piloto;

import com.jlprime.api.bot.Lectura;
import java.util.*;

/** Los datos que manda un formulario de Meta, en español o en inglés: «Full name: …». Cada etiqueta va en su renglón. */
public final class Formulario {
    private Formulario() { }
    private static final Map<String, String> CAMPOS = new LinkedHashMap<>();
    static {
        String[][] x = {{"telefono", "phone|telefono|celular|whatsapp"}, {"correo", "email|e-mail|correo"}, {"presupuesto", "budget|presupuesto|price range|rango de precio"}, {"operacion", "operation|operacion|que busca|looking for|le interesa"},
            {"zona", "zone|zona|area|colonia|location|ubicacion|city|ciudad"}, {"propiedad", "property|propiedad|inmueble|clave"}, {"campana", "campaign|campana|ad name|anuncio|ad set|form name|formulario"}, {"nombre", "full name|nombre|first name|last name|apellido"}};
        for (String[] p : x) CAMPOS.put(p[0], p[1]);
    }
    /** Vacío si no es un formulario: hacen falta dos etiquetas conocidas. Lo demás queda en «otros». */
    public static Map<String, String> leer(String texto) {
        var r = new LinkedHashMap<String, String>(); int conocidos = 0;
        for (String l : texto.split("\\R")) {
            int i = l.indexOf(':'); if (i < 2 || i > 90 || l.startsWith("http")) continue;
            String k = l.substring(0, i).replace('_', ' ').replaceAll("[*•¿?]", "").strip(), v = l.substring(i + 1).replace("*", "").strip(), p = Lectura.plano(k); if (v.isEmpty() || v.startsWith("//")) continue;
            String campo = CAMPOS.entrySet().stream().filter(e -> p.matches("(.*\\b)?(" + e.getValue() + ")\\b.*")).map(Map.Entry::getKey).findFirst().orElse(null);
            if (campo != null) { conocidos++; r.merge(campo, v, (a, b) -> a.equals(b) ? a : a + " " + b); } else r.merge("otros", k + ": " + v, (a, b) -> a + "; " + b);
        }
        return conocidos >= 2 ? r : Map.of();
    }
}
