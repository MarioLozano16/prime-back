package com.jlprime.api.asistente;

import com.jlprime.api.asistente.Buscador.Filtros;
import com.jlprime.api.bot.Lectura;
import java.util.*;
import java.util.regex.*;

/** Reconoce sin IA lo que siempre se contesta igual: un enlace, «la segunda», «más». No cuesta y no puede inventar. Lo que no es claro lo deja pasar. */
public final class Interprete {
    private Interprete() { }
    /** que: el nombre de una herramienta, o MAS, REINICIAR, SALUDO o DICE (dato trae el texto). */
    public record Orden(String que, Map<String, Object> dato) { }
    private static Orden o(String que, Object... x) { return new Orden(que, Caja.mapa(x)); }
    private static final Pattern ORDINAL = Pattern.compile("\\b(?:la|el|opcion|numero|propiedad)\\s+(primer[ao]?|segund[ao]|tercer[ao]?|cuart[ao]|quint[ao]|ultim[ao]|[1-5])\\b(?! (cita|vez|semana|quincena|recamara|planta|de (enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre)))"),
        NUMERO = Pattern.compile("\\b(?:la|numero|#|y|de)\\s*#?(\\d{5,9}(?:--\\d{1,6})?)\\b(?! (?:pesos|mil|metros|m2))"), SOLO = Pattern.compile("^#?(\\d{5,9}(?:--\\d{1,6})?|gi-[a-z0-9]{5,16})$"),
        LARGA = Pattern.compile("\\b(redact\\w*|escrib\\w*|resum\\w*|explic\\w*|calcul\\w*|traduc\\w*|analiz\\w*|por que|como|descripcion|anuncio|post|publicacion|guion|mensaje|correo|recom\\w+|conviene|opinas|credito|enganche)\\b"),
        TERCERO = Pattern.compile("\\b(enviale|enviaselo|enviasela|mandale|mandaselo|mandasela|escribele|reenviale|reenviaselo|llamale|marcale)\\b|\\b(envia|manda|reenvia|escribe)\\b.*\\b(al? (mi |la |el |un |una |su |este )?(client[ea]|numero|prospecto|\\+?\\d))");

    static List<String> referencias(String texto, Memoria m) {
        String t = Lectura.plano(texto); List<String> r = new ArrayList<>(), ve = m.aLaVista(); Matcher solo = SOLO.matcher(t.strip()); if (solo.find()) return List.of(solo.group(1).toUpperCase());
        Matcher par = Pattern.compile("\\blas (dos|tres|2|3) primeras\\b").matcher(t); if (par.find()) return ve.subList(0, Math.min(ve.size(), par.group(1).matches("dos|2") ? 2 : 3));
        String una = Lectura.de(texto).clave(); if (una != null) r.add(una); for (Matcher x = NUMERO.matcher(t); x.find(); ) if (r.stream().noneMatch(k -> k.equalsIgnoreCase(x.group(1)) || k.startsWith(x.group(1)))) r.add(x.group(1));
        for (Matcher x = ORDINAL.matcher(t.replaceAll("\\b(y|con|contra|vs) (la )?", "$1 la ")); x.find(); ) { int n = lugar(x.group(1), ve.size()); if (n >= 1 && n <= ve.size() && !r.contains(ve.get(n - 1))) r.add(ve.get(n - 1)); }
        return r;
    }
    private static int lugar(String w, int total) { return w.startsWith("prim") ? 1 : w.startsWith("seg") ? 2 : w.startsWith("ter") ? 3 : w.startsWith("cua") ? 4 : w.startsWith("qui") ? 5 : w.startsWith("ult") ? total : Integer.parseInt(w); }

    public static Orden leer(String texto, Memoria m) {
        String t = Lectura.plano(texto).replaceAll("[¡!¿?.,]+", " ").replaceAll("\\s+", " ").strip(); boolean corta = t.length() <= 110;
        if (t.matches("(por favor )?(reinicia\\w*|reset|empe\\w+ de nuevo|empecemos de nuevo|nueva (busqueda|conversacion)|borra\\w* (la |mi )?(memoria|conversacion|busqueda)|olvida (todo|eso|lo anterior))( por favor)?")) return o("REINICIAR");
        if (t.matches("ayuda|help|menu|(en )?que (puedes|sabes) hacer|que haces|como funcionas")) return o("consultar_ayuda"); if (t.matches("(hola|buen dia|buenos dias|buenas tardes|buenas noches|buenas|hey|que tal)( salvia)?( (que tal|como estas))?")) return o("SALUDO");
        if (t.matches("(dame |muestrame |ver |quiero ver |ensename )?(mas|otras|siguientes?|las siguientes)( (resultados|opciones|propiedades|casas))?( por favor)?")) return o("MAS");
        if (TERCERO.matcher(t).find()) return o("DICE", "texto", "No puedo enviar mensajes a otras personas: solo te contesto a ti. Si quieres, te preparo el texto o la ficha para que tú lo envíes.");
        if (!corta || LARGA.matcher(t).find()) return null;
        List<String> refs = referencias(texto, m); if (t.startsWith("compar") && refs.size() >= 2) return o("comparar_propiedades", "claves", refs);
        if (refs.isEmpty() && ORDINAL.matcher(t).find() && t.split(" ").length <= 8) return o("DICE", "texto", m.aLaVista().isEmpty() ? "No tengo una lista reciente a la cual referirme. Dime la clave o qué buscas." : "Solo te mostré " + m.aLaVista().size() + ". ¿Cuál quieres?");
        String que = t.matches(".*\\b(enlace|link|liga|url)\\b.*") ? "obtener_enlace_publico" : t.matches(".*\\b(fotos?|fotografias?|imagen(es)?)\\b.*") ? "obtener_fotografias" : t.matches(".*\\b(capto|captador\\w*|captadora|quien la tiene|quien la trae|de quien es|que asesor)\\b.*") ? "consultar_captador" : t.matches(".*\\b(parecid[ao]s?|similares)\\b.*") ? "buscar_propiedades_similares"
            : t.matches(".*\\bficha\\b.*") ? "preparar_ficha_comercial" : t.matches(".*\\b(detalles?|informacion|info|datos|precio|cuanto (cuesta|vale)|disponible|muestrame|dame|ver|abre)\\b.*") ? "obtener_propiedad" : null;
        if ("buscar_propiedades_similares".equals(que)) {
            String de = refs.size() == 1 ? refs.getFirst() : refs.isEmpty() && t.split(" ").length <= 9 ? m.seleccion : null; if (de != null) return o(que, "clave", de, "mas_economicas", t.matches(".*\\b(mas (barat|economic)\\w+|menos (caras?|precio))\\b.*"));
            if (refs.isEmpty() && t.matches("((busca\\w*|muestrame|dame|ver|quiero|hay) )?((unas|otras|casas|propiedades|opciones) )?(parecid[ao]s?|similares)\\b.*")) return o("DICE", "texto", "¿Parecidas a cuál? Dime la clave" + (m.aLaVista().isEmpty() ? "." : ", o «la segunda» de las que te mostré."));
        }
        if (refs.size() == 1 && !t.matches(".*\\b(parecidas?|similares|busca|buscas)\\b.*")) return que != null ? o(que, "clave", refs.getFirst()) : t.split(" ").length <= 5 ? o("obtener_propiedad", "clave", refs.getFirst()) : null;
        if (refs.isEmpty() && que != null && m.seleccion != null && t.split(" ").length <= 9 && !t.matches(".*\\b(casas|propiedades|departamentos|terrenos|asesores|guardia)\\b.*") && (!que.equals("obtener_propiedad") || t.matches(".*\\b(esa|esta|la misma|ella|su|cuanto|detalles?|precio|disponible)\\b.*"))) return o(que, "clave", m.seleccion);
        if (t.matches(".*\\bquien(es)? (esta|estan|tiene|tienen) (de |la )?guardia( hoy)?") || t.matches("guardias?( de)?( hoy)?")) return o("consultar_guardias"); if (t.matches("(cuando|a que hora) (se )?(actualizo|sincronizo|fue la ultima (actualizacion|sincronizacion)).*|(ultima|estado de la) (sincronizacion|actualizacion).*")) return o("consultar_estado_sincronizacion");
        if (t.matches("cuantas (propiedades|exclusivas)( activas| publicadas)?( hay| tenemos| tiene cada asesor| por asesor)?( activas| publicadas)?")) return o("consultar_inventario"); if (t.matches("cuantos (prospectos|clientes|leads) (llegaron|entraron|hay|hubo)?( )?(hoy|esta semana|este mes)")) return o("consultar_estadisticas", "periodo", t.contains("semana") ? "SEMANA" : t.contains("mes") ? "MES" : "HOY");
        if (t.matches("(cuales son |dame |ver )?mis (proximas )?citas")) return o("consultar_mis_citas", "de", "PROPIAS"); if (t.matches("(cuales son |dame |ver )?mis prospectos")) return o("consultar_mis_prospectos", "de", "PROPIOS"); if (t.matches("(que |cuales )?(propiedades )?(cambiaron|cambios) de precio")) return o("consultar_cambios_de_precio"); if (t.matches("(que |cuales )?(son las )?propiedades nuevas( hay)?")) return o("consultar_nuevas_propiedades");
        return null;
    }
    /** Solo cuando la IA no está disponible: lo que se alcance a entender de una búsqueda. */
    static Filtros busqueda(String texto, Memoria m) { return busqueda(texto, m, List.of()); }
    static Filtros busqueda(String texto, Memoria m, List<Origen.Casa> casas) {
        Filtros solo = Buscador.leer(texto, null, casas); if (solo.vacios()) return null; boolean sigue = m.filtros != null && (solo.tipo == null || Lectura.plano(texto).matches("(?s).*\\b(ahora|mejor|tambien|pero|y si|cambia|que tenga|con)\\b.*") && solo.operacion == null); return sigue ? Buscador.leer(texto, m.filtros, casas) : solo;
    }
}
