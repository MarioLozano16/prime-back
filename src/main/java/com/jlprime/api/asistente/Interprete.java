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
    private static final Pattern ENLACE = Pattern.compile("https?://\\S+"), GI = Pattern.compile("\\bgi ?-? ?(\\d{5,9})\\b"), ORDINAL = Pattern.compile("\\b(?:la|el|opcion|numero|propiedad)\\s+(primer[ao]?|segund[ao]|tercer[ao]?|cuart[ao]|quint[ao]|ultim[ao]|[1-5])\\b(?! (cita|vez|semana|quincena|recamara|planta|de (enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre)))"),
        NUMERO = Pattern.compile("\\b(?:la|numero|#|y|de)\\s*#?(\\d{5,9}(?:--\\d{1,6})?)\\b(?! (?:pesos|mil|metros|m2))"), SOLO = Pattern.compile("^#?(\\d{5,9}(?:--\\d{1,6})?|gi-[a-z0-9]{5,16})$"),
        LARGA = Pattern.compile("\\b(redact\\w*|escrib\\w*|resum\\w*|explic\\w*|calcul\\w*|traduc\\w*|analiz\\w*|por que|como|descripcion|anuncio|post|publicacion|guion|mensaje|correo|recom\\w+|conviene|opinas|credito|enganche)\\b"),
        TERCERO = Pattern.compile("\\b(enviale|enviaselo|enviasela|mandale|mandaselo|mandasela|escribele|reenviale|reenviaselo|llamale|marcale)\\b|\\b(envia|manda|reenvia|escribe)\\b.*\\b(al? (mi |la |el |un |una |su |este )?(client[ea]|numero|prospecto|\\+?\\d))");

    /** Pedir un cambio no es consultar ni buscar. */
    private static final Pattern CAMBIO = Pattern.compile("(por favor )?(cambia|modifica|actualiza|edita|corrige|elimina|borra|asigna|reasigna|transfiere)(le|lo|la|r)?\\b.*\\b(precio|propiedad|prospecto|cliente|lead|cita|guardia|asesor|expediente|\\d{5,9})\\b.*");
    static List<String> referencias(String texto, Memoria m) {
        String t = Lectura.plano(texto); List<String> r = new ArrayList<>(), ve = m.aLaVista(); Matcher liga = ENLACE.matcher(texto); if (liga.find()) return List.of(liga.group()); Matcher solo = SOLO.matcher(t.strip()); if (solo.find()) return List.of(solo.group(1).toUpperCase());
        Matcher par = Pattern.compile("\\blas (dos|tres|2|3) primeras\\b").matcher(t); if (par.find()) return ve.subList(0, Math.min(ve.size(), par.group(1).matches("dos|2") ? 2 : 3));
        Matcher g = GI.matcher(t); if (g.find()) return List.of("GI-" + g.group(1)); String una = Lectura.de(texto).clave(); if (una != null) r.add(una); for (Matcher x = NUMERO.matcher(t); x.find(); ) if (r.stream().noneMatch(k -> k.equalsIgnoreCase(x.group(1)) || k.startsWith(x.group(1)))) r.add(x.group(1));
        for (Matcher x = ORDINAL.matcher(t.replaceAll("\\b(y|con|contra|vs) (la )?", "$1 la ")); x.find(); ) { int n = lugar(x.group(1), ve.size()); if (n >= 1 && n <= ve.size() && !r.contains(ve.get(n - 1))) r.add(ve.get(n - 1)); }
        return r;
    }
    private static int lugar(String w, int total) { return w.startsWith("prim") ? 1 : w.startsWith("seg") ? 2 : w.startsWith("ter") ? 3 : w.startsWith("cua") ? 4 : w.startsWith("qui") ? 5 : w.startsWith("ult") ? total : Integer.parseInt(w); }

    public static Orden leer(String texto, Memoria m) {
        String t = Lectura.plano(texto).replaceAll("[¡!¿?.,]+", " ").replaceAll("\\s+", " ").strip().replaceFirst("^(oye |hola )?(centurionsito|centurion|salvia) (?=\\S)", ""); boolean corta = t.length() <= 110;
        if (t.matches("(por favor )?(reinicia\\w*|reset|empe\\w+ de nuevo|empecemos de nuevo|nueva (busqueda|conversacion)|borra\\w* (la |mi )?(memoria|conversacion|busqueda)|olvida (todo|eso|lo anterior))( por favor)?")) return o("REINICIAR");
        if (t.matches("ayuda|help|menu|(en )?que (puedes|sabes) hacer|que haces|como funcionas")) return o("consultar_ayuda"); if (t.matches("(hola|buen dia|buenos dias|buenas tardes|buenas noches|buenas|hey|que tal)( (salvia|centurionsito|centurion))?( (que tal|como estas))?")) return o("SALUDO");
        if (t.matches("(dame |muestrame |ver |quiero ver |ensename )?(mas|otras|siguientes?|las siguientes)( (resultados|opciones|propiedades|casas))?( por favor)?")) return o("MAS");
        // Aceptar o rechazar un prospecto se hace con los botones de su ficha: aquí no se adivina de cuál habla.
        if (t.matches("(si |ok )?(acepto|aceptado|lo acepto|acepto (el|al) (lead|prospecto|cliente)|no disponible|no estoy disponible|no lo acepto|rechazo( el (lead|prospecto))?)")) return o("DICE", "texto", "¿Es sobre un prospecto que te llegó en una ficha? Usa los botones de esa ficha: «Acepto el lead» o «No disponible». Por aquí no se registró nada.");
        if (t.matches("no puedo atender (a )?(este|ese|el|al|esta|esa) (prospecto|cliente|lead|clienta)")) return o("DICE", "texto", "Si te llegó su ficha, usa su botón «No disponible». Si no, dime el nombre del cliente y el motivo, y lo registro para que Dirección lo revise.");
        if (t.matches("(quiero |necesito |voy a )?(reportar|registrar|levantar) (una )?(incidencia|falla|problema)")) return o("DICE", "texto", "Claro. Cuéntame en un solo mensaje qué pasó, cuándo y con qué propiedad o sistema, y la registro.");
        if (t.matches("(necesito|quiero|voy a|puedo|me permiten)( a)? (salir|ir) a comer.{0,60}|(voy a|necesito) salir (un rato|un momento|una hora|media hora).{0,60}")) return o("registrar_solicitud", "tipo", "SALIDA", "detalle", texto.strip());
        if (t.matches("(hoy |manana )?(no podre|no voy a poder|no puedo) (asistir|ir|llegar)( hoy| manana| a la oficina| a la guardia)?.{0,80}|(estare|voy a estar) ausente.{0,80}")) return o("registrar_solicitud", "tipo", "AUSENCIA", "detalle", texto.strip());
        if (t.matches("(necesito|quiero) (ayuda|apoyo) con (un|una|mi|el|la) client[ea].{0,90}")) return o("registrar_solicitud", "tipo", "AYUDA", "detalle", texto.strip());
        Matcher quita = Pattern.compile("(cancela|quita|borra)(r)? (la |el )?(solicitud|recordatorio|tarea)?( numero| n º| no)? ?#?(\\d{1,6})").matcher(t); if (quita.matches() && quita.group(4) != null) return o("cancelar_solicitud", "numero", Long.valueOf(quita.group(6)));
        if (CAMBIO.matcher(t).matches()) return null;      // la IA lo anota como solicitud para Dirección
        if (TERCERO.matcher(t).find()) return o("DICE", "texto", "No puedo enviar mensajes a otras personas: solo te contesto a ti. Si quieres, te preparo el texto o la ficha para que tú lo envíes.");
        if (t.matches("(cuando (me toca|tengo) (la |mi )?guardia|(cuales son |dame |ver )?mis guardias)( esta semana| este mes)?")) return o("consultar_mis_guardias"); if (t.matches("(cuales son |dame |ver )?mis (propiedades captadas|captaciones|propiedades)")) return o("consultar_mis_captaciones");
        if (t.matches("(a quien|a quienes) no (le|les) he (contestado|respondido)|(que |cuales )?(clientes|prospectos|seguimientos|pendientes)? ?(tengo )?(pendientes|atrasados)|que tengo pendiente( hoy)?|mis pendientes")) return o("consultar_pendientes", "de", "PROPIOS"); if (t.matches("(cuantos (prospectos|clientes) tengo|como voy( este mes)?|mis (cifras|indicadores|numeros))")) return o("consultar_mis_indicadores", "dias", t.contains("este mes") ? java.time.LocalDate.now(com.jlprime.api.reparto.Horario.ZONA).getDayOfMonth() : null);
        if (t.matches("(que |cuales |cuantos )?(clientes|prospectos|leads) (estan |hay |siguen |tienen |quedaron )?(sin|no tienen) (asesor|asignar|responsable)")) return o("consultar_pendientes", "de", "SIN_ASESOR");
        if (t.matches("(quien|quienes) (todavia )?no (ha|han) (contestado|respondido)|clientes sin (contestar|respuesta)")) return o("consultar_pendientes", "de", "TODOS"); if (t.matches("(que|cuales) (clientes|prospectos|leads) (se )?(podrian|pueden|podriamos|estamos por) (perderse|perder)( hoy)?|(que|cuales) (clientes|prospectos|leads) (necesitan|requieren|esperan) (una )?(respuesta|atencion)( urgente)?( hoy)?|(oportunidades|clientes) en riesgo")) return o("consultar_atencion_hoy", "sobre", "CLIENTES");
        if (t.matches("(que problemas|hay problemas|que pasa) (hay )?con las guardias( hoy| esta semana)?|(faltan|hay huecos en las|huecos de) guardias?( esta semana)?")) return o("consultar_atencion_hoy", "sobre", "GUARDIAS");
        if (t.matches("como (esta funcionando|va|esta|anda) la oficina( hoy)?")) return o("consultar_resumen_oficina", "periodo", "HOY");
        if (t.matches("(que|cual es lo que) (requiere|necesita) (mi )?atencion( hoy)?|que (tenemos|hay) pendiente( de resolver)?( hoy)?|que es urgente( hoy)?")) return o("consultar_atencion_hoy");
        if (t.matches("(dame |preparame |prepara )?(el )?(resumen|reporte)( ejecutivo)? (de )?(hoy|ayer|la semana|esta semana|del mes|el mes|este mes)|comparame este mes con el anterior")) return o("consultar_resumen_oficina", "periodo", t.contains("ayer") ? "AYER" : t.contains("semana") ? "SEMANA" : t.contains("mes") ? "MES" : "HOY");
        if (t.matches("(cuanto (gastamos|estamos gastando|llevamos gastado) (en|de) (ia|inteligencia artificial)|(esta|sigue) funcionando (salvia|la sincronizacion)( de century 21| con 21online)?|como esta (salvia|funcionando centurionsito comercial)|estado de salvia)")) return o("consultar_estado_salvia"); if (t.matches("(ver |dame |cuales son )?mis (solicitudes|recordatorios|tareas)")) return o("consultar_solicitudes", "de", "PROPIAS");
        if (!corta || LARGA.matcher(t).find()) return null;
        List<String> refs = referencias(texto, m); if (t.startsWith("compar") && refs.size() >= 2) return o("comparar_propiedades", "claves", refs);
        if (refs.isEmpty() && ORDINAL.matcher(t).find() && t.split(" ").length <= 8) return o("DICE", "texto", m.aLaVista().isEmpty() ? "No tengo una lista reciente a la cual referirme. Dime la clave o qué buscas." : "Solo te mostré " + m.aLaVista().size() + ". ¿Cuál quieres?");
        String que = t.matches(".*\\b(clave gi|gi verificada|enlace de whatsapp|link de whatsapp|liga de whatsapp|qr)\\b.*") ? "consultar_clave_verificada" : t.matches(".*\\b(enlace|link|liga|url)\\b.*") ? "obtener_enlace_publico" : t.matches(".*\\b(fotos?|fotografias?|imagen(es)?)\\b.*") ? "obtener_fotografias" : t.matches(".*\\b(capto|captador\\w*|captadora|quien la tiene|quien la trae|de quien es|que asesor)\\b.*") ? "consultar_captador" : t.matches(".*\\b(parecid[ao]s?|similares)\\b.*") ? "buscar_propiedades_similares"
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
        if (CAMBIO.matcher(Lectura.plano(texto)).matches()) return null; Filtros solo = Buscador.leer(texto, null, casas); if (solo.vacios()) return null; boolean sigue = m.filtros != null && (solo.tipo == null || Lectura.plano(texto).matches("(?s).*\\b(ahora|mejor|tambien|pero|y si|cambia|que tenga|con)\\b.*") && solo.operacion == null); return sigue ? Buscador.leer(texto, m.filtros, casas) : solo;
    }
}
