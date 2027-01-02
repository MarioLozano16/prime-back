package com.jlprime.api.bot;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.regex.*;

/** Lee lo que dijo el cliente con reglas fijas. Lo que no está claro se queda en null: nunca se adivina. */
public record Lectura(String tipo, String zona, BigDecimal presupuesto, String formaPago, String plazo, String clave, boolean baja, boolean queja, boolean gerencia, boolean colega, boolean visita, boolean humano) {
    private static final String[] ZONAS = {"Cuernavaca", "Jiutepec", "Temixco", "Emiliano Zapata", "Xochitepec", "Yautepec", "Tepoztlán", "Cuautla", "Huitzilac", "Oaxtepec",
        "Burgos", "Lomas de Cocoyoc", "Tabachines", "Vista Hermosa", "Reforma", "Delicias", "Sumiya", "Palmira", "Tlaltenango", "Rancho Cortés", "Acapantzingo", "Ahuatepec", "Las Palmas", "Lomas de Cortés", "Buenavista", "Chapultepec"};
    private static final Pattern DINERO = Pattern.compile("(\\$)?\\s*(\\d{1,3}(?:[, ]\\d{3})+|\\d+(?:\\.\\d+)?)\\s*(millones|millon|mdp|mil|k\\b)?(?:\\s+(?:de\\s+)?pesos)?");
    private static final Pattern CLAVE = Pattern.compile("(?i)\\b(?:clave|id|propiedad)\\s*:?\\s*#?\\s*([a-z0-9-]{4,20})\\b");

    /** El número de la propiedad dentro de un enlace de la oficina o de Century 21. */
    private static final Pattern ENLACE = Pattern.compile("(?i)https?://[^\\s]*(?:century21|c21)[^\\s]*?/(?:propiedad/|p/)?(\\d{4,12})(?:[_/?-]|\\b)");

    private static final Pattern NUESTRA = Pattern.compile("(?i)\\b(\\d{4,12}--\\d{1,6}|GI-[A-Z0-9]{5,16})\\b"), LIGA = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s<>\"']+");
    private static final java.util.Map<String, Object[]> PORTALES = java.util.Map.of("inmuebles24.com", new Object[]{"Inmuebles24", Pattern.compile("-(\\d{6,12})\\.html")},
            "mercadolibre.com.mx", new Object[]{"Mercado Libre", Pattern.compile("(?i)(MLM-?\\d{6,12})")}, "easybroker.com", new Object[]{"EasyBroker", Pattern.compile("(?i)(EB-[A-Z0-9]{4,10})")});
    /** El portal y el número de anuncio que dice la dirección. La liga se lee, nunca se abre. */
    public static String portal(String texto) {
        for (Matcher m = LIGA.matcher(texto); m.find(); ) try {
            java.net.URI u = java.net.URI.create(m.group().toLowerCase().startsWith("www.") ? "https://" + m.group() : m.group()); String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
            for (var p : PORTALES.entrySet()) if (h.equals(p.getKey()) || h.endsWith("." + p.getKey())) { Matcher n = ((Pattern) p.getValue()[1]).matcher(String.valueOf(u.getPath())); return p.getValue()[0] + (n.find() ? ", anuncio " + n.group(1).toUpperCase() : ""); }
        } catch (IllegalArgumentException e) { }      // una liga mal escrita no dice nada
        return null;
    }

    /** Todas las claves que nombra, en orden y sin repetir. */
    public static java.util.Set<String> claves(String texto) { var r = new java.util.LinkedHashSet<String>(); for (Pattern p : new Pattern[]{CLAVE, NUESTRA, ENLACE}) for (Matcher m = p.matcher(texto); m.find(); ) if (m.group(1).matches(".*\\d.*")) r.add(m.group(1)); return r; }

    /** Cantidades de 1,000 en adelante. todas=false: solo las escritas como dinero ($, comas, pesos, mil, millones). */
    public static java.util.Set<BigDecimal> montos(String original, boolean todas) {
        String t = plano(original); java.util.Set<BigDecimal> r = new java.util.HashSet<>();
        for (Matcher m = DINERO.matcher(t); m.find(); ) {
            BigDecimal n = new BigDecimal(m.group(2).replaceAll("[, ]", "")); String u = m.group(3);
            if (u != null) n = n.multiply(BigDecimal.valueOf(u.equals("mil") || u.equals("k") ? 1000 : 1_000_000));
            if ((todas || u != null || m.group(1) != null || m.group().contains("pesos") || m.group(2).contains(",")) && n.compareTo(BigDecimal.valueOf(1000)) >= 0) r.add(n.stripTrailingZeros());
        }
        return r;
    }
    private static final Pattern TELEFONO = Pattern.compile("(?<![\\d$])(?:\\+?52[ .-]?1?[ .-]?)?(\\d(?:[ .()-]{0,2}\\d){9})(?!\\d)");
    /** Un teléfono mexicano de 10 dígitos escrito en la plática, no dentro de una liga. */
    static String telefono(String s) { if (s == null) return null; Matcher m = TELEFONO.matcher(LIGA.matcher(s).replaceAll(" ")); return m.find() ? Coordinador.telefono(m.group(1)) : null; }
    public static String plano(String s) { return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(); }

    private static final Pattern CORTESIA = Pattern.compile("\\b(hola|buen[oa]s? (dias?|tardes|noches)|por favor|porfa(vor)?|favor|(muchas )?gracias)\\b");
    public static Lectura de(String original) {
        String t = plano(original).strip(), solo = CORTESIA.matcher(t.replaceAll("[^\\p{L}\\p{N}\\s]", " ")).replaceAll(" ").replaceAll("\\s+", " ").strip();
        // «Ya no me manden casas en Jiutepec» es un cambio de búsqueda: solo cuenta si ahí termina o si habla de mensajes.
        boolean baja = solo.matches("(quiero (la |mi |darme de )?)?(baja|stop|cancelar suscripcion)|(ya )?no me (escriban|envien|manden|contacten|molesten)( mas| nada)*|dejen de (escribirme|enviarme|mandarme|molestarme)")
                || t.matches("(?s).*(\\b(dejen?|deja) de (escribirme|contactarme|molestarme)\\b|\\b(quit|borr|elimin|sac)[ae]n?me de (su|la|esta|tu) (lista|base)\\b|\\bno (quiero|deseo) (recibir|mas|recibir mas) (sus |estos )?mensajes\\b|\\bno ((quiero|deseo) que me |me (vuelvan? a )?)(escriban?|escribir|contacten?|contactar|molesten?|molestar)( mas)?[\\s.!,]*(por favor|gracias)?[\\s.!]*$|\\bno me (manden?|envien?) (mas )?(mensajes|whatsapps?|publicidad)\\b).*")
                || t.matches("(?s).*\\b(darme de baja|denme de baja|deme de baja|ya no me escriban|dejen de escribirme|(no me (envien|manden)|dejen de (enviarme|mandarme)|no quiero recibir) (mas )?(mensajes|whatsapps?|informacion|publicidad))\\b.*");
        boolean queja = t.matches("(?s).*\\b(queja|quejarme|denuncia|denunciar|me robaron|me enganaron|demanda|profeco|fraude|estafa|pesimo servicio|mal servicio)\\b.*");
        boolean gerencia = t.matches("(?s).*\\b(gerente|el dueno de la inmobiliaria|director|encargado)\\b.*");
        boolean colega = t.matches("(?s).*\\b(soy (asesor|asesora|broker|colega|agente inmobiliari[oa])|comparten? comision|compartes comision)\\b.*");
        String tipo = null;
        if (t.matches("(?s).*\\b(invertir|inversion|inversionista)\\b.*")) tipo = "INVERSIONISTA";
        else if (t.matches("(?s).*\\b(vender|vendo|poner en venta) (mi|una|un|la|el)\\b.*")) tipo = "VENDEDOR";
        else if (t.matches("(?s).*\\b(rentar mi|dar en renta|poner en renta|rento mi)\\b.*")) tipo = "ARRENDADOR";
        else if (t.matches("(?s).*\\b(comprar|compra|compro|en venta|adquirir)\\b.*")) tipo = "COMPRADOR";
        else if (t.matches("(?s).*\\b(rentar|renta|rento|arrendar|alquilar)\\b.*")) tipo = "ARRENDATARIO";
        String zona = null;
        for (String z : ZONAS) if (Pattern.compile("\\b" + plano(z) + "\\b").matcher(t).find()) { zona = z; if (!z.equals("Cuernavaca")) break; }
        BigDecimal dinero = null;
        for (Matcher m = DINERO.matcher(t); m.find() && dinero == null; ) {
            BigDecimal n = new BigDecimal(m.group(2).replaceAll("[, ]", ""));
            String u = m.group(3);
            if (u != null) n = n.multiply(BigDecimal.valueOf(u.startsWith("mil") && !u.startsWith("millon") || u.equals("k") ? 1000 : 1_000_000));
            boolean telefono = u == null && m.group(1) == null && m.group(2).matches("\\d{8,}");
            if (!telefono && (u != null || m.group(1) != null || m.group().contains("pesos") || m.group(2).contains(",")) && n.compareTo(BigDecimal.valueOf(1000)) >= 0) dinero = n;
        }
        String pago = t.contains("infonavit") ? "Infonavit" : t.contains("fovissste") ? "Fovissste" : t.contains("contado") ? "Contado"
                : t.matches("(?s).*\\b(credito|hipotecario|banco)\\b.*") ? "Crédito bancario" : null;
        Matcher p = Pattern.compile("\\b(de inmediato|inmediatamente|lo antes posible|ya mismo|urgente|este mes|proximo mes|este ano|proximo ano|sin prisa|en (?:unos? )?(?:\\d+|un|dos|tres|cuatro|seis) (?:dias|semanas|mes|meses|ano|anos))\\b").matcher(t);
        Matcher c = CLAVE.matcher(original);
        String clave = c.find() && c.group(1).matches(".*\\d.*") ? c.group(1) : null;
        if (clave == null) { Matcher e = NUESTRA.matcher(original); if (e.find()) clave = e.group(1); }
        if (clave == null) { Matcher e = ENLACE.matcher(original); if (e.find()) clave = e.group(1); }
        return new Lectura(tipo, zona, dinero, pago, p.find() ? p.group(1) : null, clave, baja, queja, gerencia, colega,
                t.matches("(?s).*\\b(visitar|visita|verla|verlo|conocerla|conocerlo|recorrido|agendar|cita)\\b.*"), t.matches("(?s).*\\b(hablar con|comunicar(me)? con|que me (llame|atienda|contacte)|llamenme|quiero) (un|una|el|mi)? ?(asesor|asesora|persona|humano|agente|ejecutivo)\\b.*"));
    }
}
