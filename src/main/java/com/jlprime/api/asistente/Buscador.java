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
        public String operacion, tipo, zona, texto, orden; public BigDecimal min, max, construccion, terreno; public Integer recamaras, banos, cajones; public Boolean exclusiva; public List<String> caracteristicas = new ArrayList<>();
        public boolean vacios() { return operacion == null && tipo == null && zona == null && texto == null && min == null && max == null && construccion == null && terreno == null && recamaras == null && banos == null && cajones == null && exclusiva == null && caracteristicas.isEmpty(); }
    }
    /** porConfirmar: pidió algo que la ficha no dice. difiere: por qué es solo una alternativa. */
    public record Hallazgo(Casa casa, List<String> porConfirmar, List<String> difiere) { }
    public record Resultado(List<Hallazgo> exactas, List<Hallazgo> alternativas) { }

    private static final Map<String, Pattern> RASGOS = new LinkedHashMap<>();
    static {
        String[] x = {"alberca", "alberca|piscina", "jardín", "jardin(es)?|area(s)? verdes?", "un nivel", "un(a)? (solo |sola )?(nivel|planta)|una planta", "amueblada", "amueblad[oa]s?|muebles incluidos", "mascotas", "mascotas?|pet friendly", "vigilancia", "vigilancia|seguridad|caseta", "terraza", "terraza", "roof garden", "roof ?garden|azotea", "estudio", "estudio",
            "cuarto de servicio", "cuarto de servicio|habitacion de servicio", "elevador", "elevador", "cisterna", "cisterna", "paneles solares", "panel(es)? solar(es)?", "bodega", "bodega", "condominio", "condominio|privada|cluster", "recámara en planta baja", "recamara en (la )?planta baja|recamara abajo"};
        for (int i = 0; i < x.length; i += 2) RASGOS.put(x[i], Pattern.compile("\\b(" + x[i + 1] + ")\\b"));
    }
    private static final Pattern NIEGA = Pattern.compile("\\b(sin|no|ni)\\b(?: \\w+){0,3} ?$"), PODRIA = Pattern.compile("\\b(espacio|posibilidad|opcion|preparacion|lugar|ideal|potencial|area suficiente)\\b(?: \\w+){0,3} ?$");
    /** Las características que se nombran en una frase, con el nombre de la lista. */
    static List<String> rasgos(String frase) { String t = Lectura.plano(frase); return RASGOS.entrySet().stream().filter(e -> { Matcher m = e.getValue().matcher(t); return m.find() && !NIEGA.matcher(t.substring(0, m.start())).find(); }).map(Map.Entry::getKey).toList(); }
    static Dato rasgo(Casa c, String pide) {
        String q = Lectura.plano(pide).strip(); Pattern p = RASGOS.entrySet().stream().filter(e -> e.getValue().matcher(q).find()).map(Map.Entry::getValue).findFirst().orElseGet(() -> Pattern.compile("\\b" + Pattern.quote(q) + "(s|es)?\\b"));
        if (RASGOS.get("condominio") == p && Lectura.plano(c.p().tipo).contains("condominio")) return Dato.SI;
        String t = Lectura.plano(c.p().titulo + ". " + c.p().descripcion + ". " + c.p().caracteristicas); boolean niega = false;
        for (Matcher m = p.matcher(t); m.find(); ) { String antes = t.substring(Math.max(0, m.start() - 45), m.start()); antes = antes.substring(Math.max(antes.lastIndexOf('.'), antes.lastIndexOf(',')) + 1); if (NIEGA.matcher(antes).find()) niega = true; else if (!PODRIA.matcher(antes).find()) return Dato.SI; }
        if (p == RASGOS.get("alberca") && c.alberca() != null) return c.alberca() ? Dato.SI : Dato.NO;
        return niega ? Dato.NO : Dato.SIN_DATO;
    }
    private static boolean zona(String z, Propiedad p) {
        String q = Busqueda.zona(z), donde = Lectura.plano(p.zona + " " + p.titulo); if (q.isBlank()) return true;
        return Pattern.compile("\\b" + Pattern.quote(q) + "\\b").matcher(donde).find() || Busqueda.zonaParecida(q, p.zona + " " + p.titulo);
    }
    private static final BigDecimal MAS = new BigDecimal("1.15"), MENOS = new BigDecimal("0.85");

    public static Resultado buscar(List<Casa> casas, Filtros f) {
        List<Hallazgo> si = new ArrayList<>(), casi = new ArrayList<>();
        Set<Long> texto = f.texto == null || f.texto.isBlank() ? null : new LinkedHashSet<>(Busqueda.porTexto(casas.stream().map(Casa::p).toList(), f.texto).stream().map(p -> p.id).toList());
        for (Casa c : casas) {
            Propiedad p = c.p(); if (f.operacion != null && !f.operacion.equals(p.operacion) || f.tipo != null && !Busqueda.tipo(f.tipo, p) || texto != null && !texto.contains(p.id)) continue;
            List<String> duda = new ArrayList<>(), no = new ArrayList<>(); boolean lejos = false;
            if (f.zona != null && !zona(f.zona, p)) no.add("está en " + p.zona);
            if (f.max != null && p.precio.compareTo(f.max) > 0) { no.add("pasa de tu presupuesto"); lejos |= p.precio.compareTo(f.max.multiply(MAS)) > 0; }
            if (f.min != null && p.precio.compareTo(f.min) < 0) { no.add("cuesta menos del mínimo"); lejos |= p.precio.compareTo(f.min.multiply(MENOS)) < 0; }
            minimo(f.recamaras, p.recamaras, "recámaras", duda, no); minimo(f.banos, p.banos, "baños", duda, no); minimo(f.cajones, c.cajones(), "lugares de estacionamiento", duda, no); minimo(f.construccion, c.construccion(), "m² de construcción", duda, no); minimo(f.terreno, c.terreno(), "m² de terreno", duda, no);
            if (f.exclusiva != null) { if (c.exclusiva() == null) duda.add("si es exclusiva"); else if (!c.exclusiva().equals(f.exclusiva)) no.add(f.exclusiva ? "no es exclusiva" : "es exclusiva"); }
            for (String x : f.caracteristicas) switch (rasgo(c, x)) { case SI -> { } case NO -> no.add("no tiene " + x); case SIN_DATO -> duda.add(x); }
            if (no.isEmpty()) si.add(new Hallazgo(c, duda, no)); else if (!lejos && no.size() <= 2) casi.add(new Hallazgo(c, duda, no));
        }
        Comparator<Hallazgo> precio = Comparator.comparing(h -> h.casa().p().precio), orden = "PRECIO_MAYOR".equals(f.orden) ? precio.reversed() : "RECIENTES".equals(f.orden) ? Comparator.comparing((Hallazgo h) -> h.casa().alta(), Comparator.nullsFirst(Comparator.naturalOrder())).reversed() : precio;
        if (f.orden == null || f.orden.isBlank()) orden = Comparator.comparingInt((Hallazgo h) -> h.porConfirmar().size()).thenComparing(precio);
        si.sort(orden.thenComparing(h -> h.casa().p().id));
        // Alternativas: primero la zona pedida, luego su municipio, y el precio más cercano a lo que se quiere gastar; no la más barata.
        Set<String> municipios = new HashSet<>(); if (f.zona != null) for (Casa c : casas) if (zona(f.zona, c.p())) municipios.add(municipio(c.p()));
        BigDecimal meta = f.max != null ? f.max : f.min; Comparator<Hallazgo> cerca = meta == null || f.orden != null && !f.orden.isBlank() ? orden : Comparator.comparing(h -> h.casa().p().precio.subtract(meta).abs());
        casi.sort(Comparator.comparingInt((Hallazgo h) -> h.difiere().size() * 2 + h.porConfirmar().size()).thenComparing(h -> f.zona == null || zona(f.zona, h.casa().p()) ? 0 : municipios.contains(municipio(h.casa().p())) ? 1 : 2).thenComparing(cerca).thenComparing(h -> h.casa().p().id));
        return new Resultado(si, casi);
    }
    private static String municipio(Propiedad p) { String z = Lectura.plano(p.zona == null ? "" : p.zona); return z.substring(z.lastIndexOf(',') + 1).strip(); }
    private static void minimo(Number pide, Number hay, String que, List<String> duda, List<String> no) {
        if (pide == null) return; if (hay == null) duda.add(que); else if (new BigDecimal(hay.toString()).compareTo(new BigDecimal(pide.toString())) < 0) no.add("tiene " + Formato.n(new BigDecimal(hay.toString())) + " " + que);
    }
    /** Clave exacta, con o sin el número de oficina. Nunca una parecida. */
    public static Optional<Casa> clave(List<Casa> casas, String clave) {
        String q = clave.strip().toLowerCase(); Comparator<Casa> mejor = Comparator.comparing((Casa c) -> !c.p().clave.equalsIgnoreCase(q)).thenComparing(c -> !c.p().estado.equals("ACTIVA")).thenComparing(c -> c.p().id);
        return casas.stream().filter(c -> c.p().clave.equalsIgnoreCase(q) || c.p().clave.replaceAll("--\\d+$", "").equalsIgnoreCase(q)).min(mejor);
    }
    /** Mismo tipo y operación, hasta 20 % de diferencia en precio; primero la misma zona. */
    public static List<Hallazgo> similares(List<Casa> casas, Casa de) {
        BigDecimal p = de.p().precio; String ciudad = Lectura.plano(de.p().zona);
        return casas.stream().filter(c -> !c.p().id.equals(de.p().id) && c.p().operacion.equals(de.p().operacion) && Busqueda.familia(c.p().tipo).equals(Busqueda.familia(de.p().tipo)) && c.p().precio.subtract(p).abs().compareTo(p.multiply(new BigDecimal("0.2"))) <= 0)
            .sorted(Comparator.comparing((Casa c) -> !Lectura.plano(c.p().zona).equals(ciudad)).thenComparing(c -> c.p().precio.subtract(p).abs()).thenComparing(c -> c.p().id)).map(c -> new Hallazgo(c, List.of(), List.of())).toList();
    }
    /** Lo que se entiende de una frase sin usar IA, sobre los filtros que ya había. */
    public static Filtros leer(String frase, Filtros antes) {
        Filtros f = new Filtros(); if (antes != null) { f.operacion = antes.operacion; f.tipo = antes.tipo; f.zona = antes.zona; f.min = antes.min; f.max = antes.max; f.recamaras = antes.recamaras; f.banos = antes.banos; f.cajones = antes.cajones; f.construccion = antes.construccion; f.terreno = antes.terreno; f.exclusiva = antes.exclusiva; f.texto = antes.texto; f.orden = antes.orden; f.caracteristicas = new ArrayList<>(antes.caracteristicas); }
        String t = Lectura.plano(frase); Lectura l = Lectura.de(frase);
        String op = t.matches("(?s).*\\b(renta|rentar|rento|alquil\\w+|arrend\\w+)\\b.*") ? "RENTA" : t.matches("(?s).*\\b(venta|comprar|compra|vende\\w*)\\b.*") ? "VENTA" : null;
        if (op != null && f.operacion != null && !op.equals(f.operacion)) { f.min = null; f.max = null; }       // un presupuesto de compra no sirve para rentar
        if (op != null) f.operacion = op; if (l.zona() != null) f.zona = l.zona();
        Matcher tipo = Pattern.compile("\\b(casas?|departamentos?|deptos?|depas?|terrenos?|lotes?|locales|local|oficinas?|bodegas?|edificios?|consultorios?|hoteles|hotel|ranchos?|quintas?|villas?)\\b").matcher(t); if (tipo.find()) f.tipo = tipo.group(1);
        BigDecimal dinero = l.presupuesto(); if (dinero == null) { Matcher m = Pattern.compile("\\b(?:hasta|maximo|menos de|tope de|presupuesto(?: de)?|minimo|desde|mas de|a partir de)\\s+(\\d{4,9})\\b(?! ?(?:m2|metros))").matcher(t); if (m.find()) dinero = new BigDecimal(m.group(1)); }       // «hasta 3500000», sin signo ni comas
        if (dinero != null) { if (t.matches("(?s).*\\b(minimo|desde|a partir de|mas de|arriba de)\\b.*")) f.min = dinero; else { f.max = dinero; if (f.min != null && f.min.compareTo(f.max) > 0) f.min = null; } if (f.operacion == null && dinero.compareTo(BigDecimal.valueOf(300_000)) >= 0) f.operacion = "VENTA"; }
        Integer r = cuantos(t, "recamaras?|habitaciones|cuartos|dormitorios"), b = cuantos(t, "banos?"), c = cuantos(t, "(?:lugares|cajones|autos|carros|coches)(?: de estacionamiento)?"); if (r != null) f.recamaras = r; if (b != null) f.banos = b; if (c != null) f.cajones = c;
        for (String x : rasgos(frase)) if (!f.caracteristicas.contains(x)) f.caracteristicas.add(x);
        f.caracteristicas.removeIf(x -> Pattern.compile("\\b(sin|quita|olvida|no importa|ya no) (la |el |lo de )?" + Pattern.quote(Lectura.plano(x))).matcher(t).find());
        if (t.contains("exclusiva") && !t.contains("sin exclusiva")) f.exclusiva = true;
        if (t.matches("(?s).*\\b(mas barat\\w+|economic\\w+|menor precio)\\b.*")) f.orden = "PRECIO_MENOR"; if (t.matches("(?s).*\\b(mas car\\w+|mayor precio)\\b.*")) f.orden = "PRECIO_MAYOR"; if (t.matches("(?s).*\\b(mas nuevas|recientes|recien)\\b.*")) f.orden = "RECIENTES";
        return f;
    }
    private static Integer cuantos(String t, String que) {
        Matcher m = Pattern.compile("\\b(\\d{1,2}|una?|dos|tres|cuatro|cinco|seis)\\s+(?:o mas\\s+)?(?:" + que + ")\\b").matcher(t); if (!m.find()) return null;
        return switch (m.group(1)) { case "un", "una" -> 1; case "dos" -> 2; case "tres" -> 3; case "cuatro" -> 4; case "cinco" -> 5; case "seis" -> 6; default -> Integer.valueOf(m.group(1)); };
    }
}
