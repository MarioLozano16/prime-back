package com.jlprime.api.asistente;

import com.jlprime.api.asistente.Origen.Casa;
import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.Propiedad;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;

/** Busca en el inventario con reglas fijas. Distingue lo que cumple, lo que no y lo que la ficha no dice: eso último nunca se da por hecho. */
public final class Buscador {
    private Buscador() { }
    public enum Dato { SI, NO, SIN_DATO }
    /** Campos públicos: así se guardan en la memoria. Null es «no lo pidió». */
    public static class Filtros {
        public String operacion, tipo, zona, texto, orden, moneda; public BigDecimal min, max, construccion, terreno; public Integer recamaras, banos, cajones; public Boolean exclusiva; public List<String> caracteristicas = new ArrayList<>(), deseables = new ArrayList<>();
        /** flexible: acepta pasar hasta 10 % del tope. cerca: también sirve el mismo municipio. inversion: lo quiere para invertir. */
        public boolean flexible, cerca, inversion;
        public boolean vacios() { return operacion == null && tipo == null && zona == null && texto == null && min == null && max == null && construccion == null && terreno == null && recamaras == null && banos == null && cajones == null && exclusiva == null && caracteristicas.isEmpty() && deseables.isEmpty(); }
    }
    /** porConfirmar: pidió algo que la ficha no dice. difiere: por qué es solo una alternativa. razones: por qué se propone. gustos: cuántas preferencias cumple. */
    public record Hallazgo(Casa casa, List<String> porConfirmar, List<String> difiere, List<String> razones, int gustos) {
        public Hallazgo(Casa casa, List<String> porConfirmar, List<String> difiere) { this(casa, porConfirmar, difiere, List.of(), 0); }
    }
    public record Resultado(List<Hallazgo> exactas, List<Hallazgo> alternativas) { }

    private static final Map<String, Pattern> RASGOS = new LinkedHashMap<>();
    static {
        String[] x = {"alberca", "alberca|piscina", "jardín", "jardin|jardines(?! del? )|area(s)? verdes?", "un nivel", "un(a)? (solo |sola )?(nivel|planta)(?! (alta|baja))", "amueblada", "amueblad[oa]s?|muebles incluidos", "mascotas", "mascotas?|pet friendly", "vigilancia", "vigilancia|seguridad|caseta", "terraza", "terraza", "roof garden", "roof ?garden|azotea", "estudio", "estudio",
            "cuarto de servicio", "cuarto de servicio|habitacion de servicio", "elevador", "elevador", "cisterna", "cisterna", "paneles solares", "panel(es)? solar(es)?", "bodega", "bodega", "condominio", "condominio|privada|cluster", "recámara en planta baja", "recamara en (la )?planta baja|recamara abajo"};
        for (int i = 0; i < x.length; i += 2) RASGOS.put(x[i], Pattern.compile("\\b(" + x[i + 1] + ")\\b"));
    }
    private static final Pattern NIEGA = Pattern.compile("\\b(sin|no|ni)\\b(?: \\w+){0,3} ?$"), PODRIA = Pattern.compile("\\b(espacio|posibilidad|opcion|preparacion|lugar|ideal|potencial|area suficiente)\\b(?: \\w+){0,3} ?$"), NIVELES = Pattern.compile("\\b((dos|tres|cuatro|[2-4]) (niveles|plantas)|planta alta|segund[oa] (nivel|planta))\\b");
    /** Las características que se nombran en una frase, con el nombre de la lista. */
    static List<String> rasgos(String frase) { String t = Lectura.plano(frase); return RASGOS.entrySet().stream().filter(e -> { Matcher m = e.getValue().matcher(t); return m.find() && !NIEGA.matcher(t.substring(0, m.start())).find(); }).map(Map.Entry::getKey).toList(); }
    public static Dato rasgo(Casa c, String pide) {
        String q = Lectura.plano(pide).strip(); Pattern p = RASGOS.entrySet().stream().filter(e -> e.getValue().matcher(q).find()).map(Map.Entry::getValue).findFirst().orElseGet(() -> Pattern.compile("\\b" + Pattern.quote(q) + "(s|es)?\\b"));
        if (RASGOS.get("condominio") == p && Lectura.plano(c.p().tipo).contains("condominio")) return Dato.SI;
        String t = Lectura.plano(c.p().titulo + ". " + c.p().descripcion + ". " + c.p().caracteristicas); boolean niega = false;
        for (Matcher m = p.matcher(t); m.find(); ) { String antes = t.substring(Math.max(0, m.start() - 45), m.start()); antes = antes.substring(Math.max(antes.lastIndexOf('.'), antes.lastIndexOf(',')) + 1); if (NIEGA.matcher(antes).find()) niega = true; else if (!PODRIA.matcher(antes).find()) return Dato.SI; }
        if (p == RASGOS.get("alberca") && c.alberca() != null) return c.alberca() ? Dato.SI : Dato.NO;
        return niega || p == RASGOS.get("un nivel") && NIVELES.matcher(t).find() ? Dato.NO : Dato.SIN_DATO;
    }
    private static boolean zona(String z, Propiedad p) { return unaZona(z, p) || Arrays.stream(z.split("\\s+(o|y)\\s+|[/;]")).anyMatch(x -> !x.isBlank() && !x.equals(z) && unaZona(x, p)); }
    private static boolean unaZona(String z, Propiedad p) {
        String q = Busqueda.zona(z), donde = Lectura.plano(p.zona + " " + p.titulo); if (q.isBlank()) return true;
        return Pattern.compile("\\b" + Pattern.quote(q) + "\\b").matcher(donde).find() || Busqueda.zonaParecida(q, p.zona + " " + p.titulo);
    }
    private static final BigDecimal MAS = new BigDecimal("1.15"), MENOS = new BigDecimal("0.85"), FLEXIBLE = new BigDecimal("1.1");

    /** Null si no viene al caso: otra operación, otro tipo, un precio lejano u otra moneda, que nunca se comparan. «municipios»: los que se aceptan si pidió «cerca». */
    public static Hallazgo evalua(Casa c, Filtros f, Set<String> municipios) { return evalua(c, f, municipios, new HashMap<>()); }
    /** «visto» guarda lo que ya se leyó de cada ficha: al cruzar todo con todos se pregunta miles de veces lo mismo. */
    public static Hallazgo evalua(Casa c, Filtros f, Set<String> municipios, Map<String, Object> visto) {
        Propiedad p = c.p(); if (f.operacion != null && !f.operacion.equals(p.operacion) || (f.max != null || f.min != null) && !p.moneda.equals(moneda(f))) return null;
        if (f.max != null && p.precio.compareTo(f.max.multiply(MAS)) > 0 || f.min != null && p.precio.compareTo(f.min.multiply(MENOS)) < 0) return null;
        int nivel = f.tipo == null ? 2 : (Integer) visto.computeIfAbsent(p.id + "|tipo|" + f.tipo, k -> Busqueda.nivel(f.tipo, p)); if (nivel == 0) return null;
        List<String> duda = new ArrayList<>(), no = new ArrayList<>(), si = new ArrayList<>(); int gustos = 0; if (nivel == 1) duda.add("si se puede adaptar a " + f.tipo);
        if (f.zona != null) { if ((Boolean) visto.computeIfAbsent(p.id + "|zona|" + f.zona, k -> zona(f.zona, p))) si.add("está en " + p.zona); else if (f.cerca && municipios.contains(municipio(p))) si.add("está en " + p.zona + ", el mismo municipio que " + f.zona + "; la distancia no está medida"); else no.add("está en " + p.zona); }
        if (f.max != null) { if (p.precio.compareTo(f.max) <= 0) si.add("dentro de tu presupuesto"); else if (f.flexible && p.precio.compareTo(f.max.multiply(FLEXIBLE)) <= 0) si.add("pasa un poco de tu presupuesto, que es flexible"); else no.add("pasa de tu presupuesto"); }
        if (f.min != null && p.precio.compareTo(f.min) < 0) no.add("cuesta menos del mínimo");
        minimo(f.recamaras, p.recamaras, "recámaras", duda, no, si); minimo(f.banos, p.banos, "baños", duda, no, si); minimo(f.cajones, c.cajones(), "lugares de estacionamiento", duda, no, si); minimo(f.construccion, c.construccion(), "m² de construcción", duda, no, si); minimo(f.terreno, c.terreno(), "m² de terreno", duda, no, si);
        if (f.exclusiva != null) { if (c.exclusiva() == null) duda.add("si es exclusiva"); else if (!c.exclusiva().equals(f.exclusiva)) no.add(f.exclusiva ? "no es exclusiva" : "es exclusiva"); }
        for (String x : f.caracteristicas) switch ((Dato) visto.computeIfAbsent(p.id + "|rasgo|" + x, k -> rasgo(c, x))) { case SI -> si.add("cumple: " + x); case NO -> no.add("no tiene " + x); case SIN_DATO -> duda.add(x); }
        for (String x : f.deseables) switch ((Dato) visto.computeIfAbsent(p.id + "|rasgo|" + x, k -> rasgo(c, x))) { case SI -> { gustos++; si.add("además: " + x); } case NO -> si.add("sin " + x + ", que era preferencia"); case SIN_DATO -> duda.add(x + " (preferencia)"); }
        return new Hallazgo(c, duda, no, si, gustos);
    }
    static String moneda(Filtros f) { return f.moneda == null ? "MXN" : f.moneda; }
    public static Resultado buscar(List<Casa> casas, Filtros f) {
        List<Hallazgo> si = new ArrayList<>(), casi = new ArrayList<>(); Set<String> municipios = new HashSet<>(); if (f.zona != null) for (Casa c : casas) if (zona(f.zona, c.p())) municipios.add(municipio(c.p()));
        Set<Long> texto = f.texto == null || f.texto.isBlank() ? null : new LinkedHashSet<>(Busqueda.porTexto(casas.stream().map(Casa::p).toList(), f.texto).stream().map(p -> p.id).toList());
        for (Casa c : casas) { Hallazgo h = texto != null && !texto.contains(c.p().id) ? null : evalua(c, f, municipios); if (h == null) continue; if (h.difiere().isEmpty()) si.add(h); else if (h.difiere().size() <= 2) casi.add(h); }
        // Sin un orden pedido: lo más seguro, lo que más gusta, la zona exacta y lo más cercano a lo que quiere gastar; no lo más barato.
        boolean pidio = f.orden != null && !f.orden.isBlank(); Comparator<Hallazgo> precio = Comparator.comparing(h -> h.casa().p().precio), orden = "PRECIO_MAYOR".equals(f.orden) ? precio.reversed() : "RECIENTES".equals(f.orden) ? Comparator.comparing((Hallazgo h) -> h.casa().alta(), Comparator.nullsFirst(Comparator.naturalOrder())).reversed() : precio;
        BigDecimal meta = f.max != null ? f.max : f.min; Comparator<Hallazgo> cerca = meta == null || pidio ? orden : Comparator.comparing(h -> h.casa().p().precio.subtract(meta).abs());
        Comparator<Hallazgo> lugar = Comparator.comparingInt(h -> f.zona == null || zona(f.zona, h.casa().p()) ? 0 : municipios.contains(municipio(h.casa().p())) ? 1 : 2);
        si.sort((pidio ? orden : Comparator.comparingInt((Hallazgo h) -> h.porConfirmar().size()).thenComparing(h -> -h.gustos()).thenComparing(lugar).thenComparing(cerca)).thenComparing(h -> h.casa().p().id));
        // Alternativas: primero la zona pedida, luego su municipio, y el precio más cercano a lo que se quiere gastar; no la más barata.
        casi.sort(Comparator.comparingInt((Hallazgo h) -> h.difiere().size() * 2 + h.porConfirmar().size()).thenComparing(lugar).thenComparing(cerca).thenComparing(h -> h.casa().p().id));
        return new Resultado(si, casi);
    }
    /** Cuando nada cumple: qué condición lo impide. Cuántas habría si se quitara esa sola, de la que más estorba a la que menos. */
    public static List<Map.Entry<String, Integer>> estorba(List<Casa> casas, Filtros f) {
        List<Map.Entry<String, Integer>> r = new ArrayList<>(); Object[] era = {f.zona, f.tipo, f.max, f.min, f.recamaras, f.banos, f.cajones, f.construccion, f.terreno, f.exclusiva}; String[] que = {"la zona", "el tipo", "el presupuesto", "el precio mínimo", "las recámaras", "los baños", "el estacionamiento", "los m² de construcción", "los m² de terreno", "la exclusividad"};
        for (int i = 0; i < era.length; i++) if (era[i] != null) { pon(f, i, null); cuenta(casas, f, que[i], r); pon(f, i, era[i]); }
        for (String x : List.copyOf(f.caracteristicas)) { List<String> todas = f.caracteristicas; f.caracteristicas = new ArrayList<>(todas); f.caracteristicas.remove(x); cuenta(casas, f, x, r); f.caracteristicas = todas; }
        r.sort(Map.Entry.<String, Integer>comparingByValue().reversed()); return r;
    }
    private static void cuenta(List<Casa> casas, Filtros f, String que, List<Map.Entry<String, Integer>> r) { int n = buscar(casas, f).exactas().size(); if (n > 0) r.add(Map.entry(que, n)); }
    private static void pon(Filtros f, int i, Object v) { switch (i) { case 0 -> f.zona = (String) v; case 1 -> f.tipo = (String) v; case 2 -> f.max = (BigDecimal) v; case 3 -> f.min = (BigDecimal) v; case 4 -> f.recamaras = (Integer) v; case 5 -> f.banos = (Integer) v; case 6 -> f.cajones = (Integer) v; case 7 -> f.construccion = (BigDecimal) v; case 8 -> f.terreno = (BigDecimal) v; default -> f.exclusiva = (Boolean) v; } }
    /** El sitio de la oficina escribe «Cuernavaca, Morelos»: el estado no es el municipio. */
    public static String municipio(Propiedad p) { String z = Lectura.plano(p.zona == null ? "" : p.zona).replaceAll(",\\s*(morelos|mexico)\\s*$", ""); return z.substring(z.lastIndexOf(',') + 1).strip(); }
    private static void minimo(Number pide, Number hay, String que, List<String> duda, List<String> no, List<String> si) {
        if (pide == null) return; if (hay == null) { duda.add(que); return; } String t = "tiene " + Formato.n(new BigDecimal(hay.toString())) + " " + que; (new BigDecimal(hay.toString()).compareTo(new BigDecimal(pide.toString())) < 0 ? no : si).add(t);
    }
    /** Clave exacta, con o sin el número de oficina. Nunca una parecida. */
    public static Optional<Casa> clave(List<Casa> casas, String clave) {
        String q = clave.strip().toLowerCase(); Comparator<Casa> mejor = Comparator.comparing((Casa c) -> !c.p().clave.equalsIgnoreCase(q)).thenComparing(c -> !c.p().estado.equals("ACTIVA")).thenComparing(c -> c.p().id);
        return casas.stream().filter(c -> c.p().clave.equalsIgnoreCase(q) || c.p().clave.replaceAll("--\\d+$", "").equalsIgnoreCase(q)).min(mejor);
    }
    /** Lo que se puede ofrecer del mismo tipo, operación y moneda: hasta 20 % de diferencia en precio o, si las quiere más económicas, hasta 40 % menos. Primero la misma zona. */
    public static List<Hallazgo> similares(List<Casa> casas, Casa de, boolean masEconomicas) {
        Propiedad a = de.p(); BigDecimal p = a.precio, tope = p.multiply(new BigDecimal(masEconomicas ? "0.4" : "0.2")); String colonia = Lectura.plano(a.zona), municipio = municipio(a); String familia = Busqueda.familia(a.tipo);
        return casas.stream().filter(c -> !c.p().id.equals(a.id) && c.p().estado.equals("ACTIVA") && c.p().operacion.equals(a.operacion) && c.p().moneda.equals(a.moneda) && Busqueda.familia(c.p().tipo).equals(familia) && c.p().precio.subtract(p).abs().compareTo(tope) <= 0 && (!masEconomicas || c.p().precio.compareTo(p) < 0))
            .sorted(Comparator.comparingInt((Casa c) -> Lectura.plano(c.p().zona).equals(colonia) ? 0 : municipio(c.p()).equals(municipio) ? 1 : 2).thenComparing(c -> !c.p().tipo.equalsIgnoreCase(a.tipo)).thenComparing(c -> a.recamaras == null || c.p().recamaras == null ? 1 : Math.abs(a.recamaras - c.p().recamaras)).thenComparing(c -> c.p().precio.subtract(p).abs()).thenComparing(c -> c.p().id))
            .map(c -> { int dif = c.p().precio.compareTo(p); return new Hallazgo(c, List.of(), List.of(), List.of(Lectura.plano(c.p().zona).equals(colonia) ? "misma zona" : municipio(c.p()).equals(municipio) ? "mismo municipio" : "otro municipio", dif == 0 ? "mismo precio" : "cuesta " + Formato.dinero(c.p().precio.subtract(p).abs(), a.moneda) + (dif < 0 ? " menos" : " más")), 0); }).toList();
    }
    /** La colonia del inventario que se nombra tal cual; la más larga si son varias. */
    private static String colonia(String t, List<Casa> casas) {
        return casas.stream().map(c -> c.p().zona.split(",")[0].strip()).distinct().filter(z -> z.length() > 3 && Pattern.compile("\\b" + Pattern.quote(Lectura.plano(z)) + "\\b").matcher(t).find()).max(Comparator.comparingInt(String::length)).orElse(null);
    }
    private static final Pattern GUSTO = Pattern.compile("\\b(de preferencia|preferentemente|preferible(mente)?|ojala|si se puede|si es posible|de ser posible|me gustaria|le gustaria|idealmente|opcional(mente)?)\\b([^.;]*)"), CIFRA = Pattern.compile("\\b(alrededor de|cerca de|como|unos|aproximadamente|mas o menos) (los )?\\$? ?\\d|\\b(presupuesto|precio) flexible|\\bpuedo subir|\\bpodria subir");
    /** Lo que se entiende de una frase sin usar IA, sobre los filtros que ya había. */
    public static Filtros leer(String frase, Filtros antes) { return leer(frase, antes, List.of()); }
    public static Filtros leer(String frase, Filtros antes, List<Casa> casas) {
        Filtros f = new Filtros(); if (antes != null) { f.operacion = antes.operacion; f.tipo = antes.tipo; f.zona = antes.zona; f.min = antes.min; f.max = antes.max; f.recamaras = antes.recamaras; f.banos = antes.banos; f.cajones = antes.cajones; f.construccion = antes.construccion; f.terreno = antes.terreno; f.exclusiva = antes.exclusiva; f.texto = antes.texto; f.orden = antes.orden; f.caracteristicas = new ArrayList<>(antes.caracteristicas); f.deseables = new ArrayList<>(antes.deseables); f.moneda = antes.moneda; f.flexible = antes.flexible; f.cerca = antes.cerca; f.inversion = antes.inversion; }
        String t = Lectura.plano(frase); Lectura l = Lectura.de(frase);
        String op = t.matches("(?s).*\\b(renta|rentar|rento|alquil\\w+|arrend\\w+)\\b.*") ? "RENTA" : t.matches("(?s).*\\b(venta|comprar|compra|vende\\w*)\\b.*") ? "VENTA" : null;
        if (op != null && f.operacion != null && !op.equals(f.operacion)) { f.min = null; f.max = null; f.flexible = false; }       // un presupuesto de compra no sirve para rentar
        if (op != null) f.operacion = op; String zona = l.zona() == null || l.zona().equals("Cuernavaca") ? colonia(t, casas) : null; if (zona == null) zona = l.zona(); if (zona != null) { f.zona = zona; f.cerca = t.matches("(?s).*\\b(cerca|cercan[oa]s?|rumbo|alrededores)\\b(?! de (los )?\\$?\\d).*"); }
        Matcher tipo = Pattern.compile("\\b(casas?|departamentos?|deptos?|depas?|terrenos?|lotes?|locales|local|oficinas?|bodegas?|edificios?|consultorios?|hoteles|hotel|ranchos?|quintas?|villas?)\\b").matcher(t); if (tipo.find()) f.tipo = tipo.group(1);
        if (t.matches("(?s).*\\b(para (invertir|inversion)|como inversion|inversionista)\\b.*")) { f.inversion = true; if (f.operacion == null) f.operacion = "VENTA"; }
        BigDecimal dinero = l.presupuesto(); if (dinero == null) { Matcher m = Pattern.compile("\\b(?:hasta|maximo|menos de|tope de|presupuesto(?: de)?|minimo|desde|mas de|a partir de)\\s+(\\d{4,9})\\b(?! ?(?:m2|metros))").matcher(t); if (m.find()) dinero = new BigDecimal(m.group(1)); }       // «hasta 3500000», sin signo ni comas
        if (dinero != null) { f.moneda = t.matches("(?s).*\\b(dolares|usd|dlls?)\\b.*") ? "USD" : null; f.flexible = CIFRA.matcher(t).find(); if (t.matches("(?s).*\\b(minimo|desde|a partir de|mas de|arriba de)\\b.*")) f.min = dinero; else { f.max = dinero; if (f.min != null && f.min.compareTo(f.max) > 0) f.min = null; } if (f.operacion == null && dinero.compareTo(BigDecimal.valueOf(300_000)) >= 0) f.operacion = "VENTA"; }
        Integer r = cuantos(t, "recamaras?|habitacion(?:es)?|cuartos|dormitorios?"), b = cuantos(t, "banos?"), c = cuantos(t, "(?:lugares|cajones|autos?|carros?|coches?|estacionamientos?)(?: de estacionamiento)?"); if (r != null) f.recamaras = r; if (b != null) f.banos = b; if (c != null) f.cajones = c;
        Matcher g = GUSTO.matcher(t); List<String> gusta = new ArrayList<>(); String firme = t; while (g.find()) { gusta.addAll(rasgos(g.group())); firme = firme.replace(g.group(), "."); } List<String> pide = rasgos(firme);
        for (String x : pide) { f.deseables.remove(x); if (!f.caracteristicas.contains(x)) f.caracteristicas.add(x); } for (String x : gusta) if (!pide.contains(x)) { f.caracteristicas.remove(x); if (!f.deseables.contains(x)) f.deseables.add(x); }
        for (List<String> xs : List.of(f.caracteristicas, f.deseables)) xs.removeIf(x -> Pattern.compile("\\b(sin|quita|olvida|no importa|ya no) (la |el |lo de )?" + Pattern.quote(Lectura.plano(x))).matcher(t).find());
        if (t.contains("exclusiva") && !t.contains("sin exclusiva")) f.exclusiva = true;
        if (t.matches("(?s).*\\b(mas barat\\w+|economic\\w+|menor precio)\\b.*")) f.orden = "PRECIO_MENOR"; if (t.matches("(?s).*\\b(mas car\\w+|mayor precio)\\b.*")) f.orden = "PRECIO_MAYOR"; if (t.matches("(?s).*\\b(mas nuevas|recientes|recien)\\b.*")) f.orden = "RECIENTES";
        return f;
    }
    private static Integer cuantos(String t, String que) {
        Matcher m = Pattern.compile("\\b(\\d{1,2}|una?|dos|tres|cuatro|cinco|seis)\\s+(?:o mas\\s+)?(?:" + que + ")\\b").matcher(t); if (!m.find()) return null;
        return switch (m.group(1)) { case "un", "una" -> 1; case "dos" -> 2; case "tres" -> 3; case "cuatro" -> 4; case "cinco" -> 5; case "seis" -> 6; default -> Integer.valueOf(m.group(1)); };
    }
}
