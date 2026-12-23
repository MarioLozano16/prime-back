package com.jlprime.api.bot;

import com.jlprime.api.modelo.Propiedad;
import java.util.*;
import java.util.regex.Pattern;

/** Entiende cómo pide la gente una propiedad: «edificios comerciales», «un hospital», «la de tal calle». El catálogo dice «Edificio» y la calle solo viene en la descripción. */
public final class Busqueda {
    private Busqueda() { }
    /** Lo que se pide → tipos del catálogo que lo cumplen. */
    private static final Map<Pattern, Pattern> TIPOS = new LinkedHashMap<>();
    private static void tipo(String pide, String es) { TIPOS.put(Pattern.compile("\\b(" + pide + ")"), Pattern.compile(es)); }
    static {
        tipo("casa", "casa|villa"); tipo("depa|depto|penthouse|loft", "depart|penthouse|loft"); tipo("terreno|lote|predio", "terreno|lote"); tipo("edificio", "edificio"); tipo("local|plaza", "local"); tipo("oficina|despacho", "oficina");
        tipo("consultorio", "consultorio"); tipo("bodega|nave|industrial", "bodega|nave|productivo"); tipo("hotel|productivo", "productivo|hotel"); tipo("rancho|hacienda", "rancho|hacienda"); tipo("quinta", "quinta"); tipo("villa", "villa");
    }
    private static final Pattern SALUD = Pattern.compile("\\b(hospital(es)?|clinica|sanatorio|medic[oa])"), NEGOCIO = Pattern.compile("comerci|negocio"), GRANDE = Pattern.compile("edificio|local|productivo|oficina|consultorio");
    /** «vocación médica» sí; «a unos pasos del Hospital X» no. */
    private static final Pattern DE_SALUD = Pattern.compile("(medico|medica|clinica|hospital)s?[- ]*(comercial|privad|o hospital|equipad)|vocacion[^.]{0,40}(medic|hospital|clinic)|(opera|funciona|ideal|uso|adaptad|apto|para)[^.]{0,60}(clinic|hospital(?!i)|sanatorio)");

    public static boolean tipo(String pide, Propiedad p) {
        String q = Lectura.plano(pide), t = Lectura.plano(p.tipo); boolean conocido = false;
        for (var e : TIPOS.entrySet()) if (e.getKey().matcher(q).find()) {
            conocido = true; if (!e.getValue().matcher(t).find()) continue;
            if (t.startsWith("terreno") && (NEGOCIO.matcher(q).find() && !t.contains("comercial") || q.contains("habitacional") && !t.contains("habitacional"))) continue;
            if (q.contains("condominio") && t.startsWith("casa") && !t.contains("condominio")) continue;
            return true;
        }
        if (SALUD.matcher(q).find()) return t.contains("consultorio") || GRANDE.matcher(t).find() && DE_SALUD.matcher(Lectura.plano(p.titulo + " " + p.caracteristicas + " " + p.descripcion)).find();
        if (conocido) return false;
        if (NEGOCIO.matcher(q).find()) return GRANDE.matcher(t).find() || t.contains("comercial");
        return q.matches(".*\\b(inmueble|propiedad|cualquier|todo).*") || (t + " " + Lectura.plano(p.titulo)).contains(q.replaceAll("(?<=[^aeiou])es$|s$", ""));
    }
    /** «el corazón de Cuernavaca» es el centro. */
    public static String zona(String z) { return Lectura.plano(z).replaceAll("^(en |el |la |los |las |colonia |col\\.? |fracc(ionamiento|\\.)? |zona )+", "").replaceAll("^(corazon|centro) de cuernavaca$|^cuernavaca corazon$", "cuernavaca centro").strip(); }

    private static final Set<String> VACIAS = Set.of("una", "uno", "unos", "unas", "que", "con", "del", "los", "las", "por", "para", "venta", "renta", "vende", "busca", "busco", "llamado", "llamada", "nombre", "propiedad", "calle", "avenida", "quiero", "tiene", "tienen", "esta", "ese", "esa", "opciones", "mexico", "morelos");
    private static List<String> palabras(String t) { return Arrays.stream(Lectura.plano(t).replace('z', 's').split("[^a-z0-9ñ]+")).filter(x -> x.length() > 2 && !VACIAS.contains(x)).map(x -> x.length() > 4 ? x.replaceAll("(?<=[^aeiou])es$|s$", "") : x).distinct().toList(); }
    /** Las que mencionan ese nombre, calle o frase, la mejor primero. Lo raro (una calle) pesa más que lo común («Cuernavaca»). */
    public static List<Propiedad> porTexto(Collection<Propiedad> todas, String texto) {
        List<String> q = palabras(texto); if (q.isEmpty() || todas.isEmpty()) return List.of();
        var dice = new LinkedHashMap<Propiedad, Set<String>>(); for (Propiedad p : todas) dice.put(p, new HashSet<>(palabras(p.titulo + " " + p.tipo + " " + p.zona + " " + p.caracteristicas + " " + p.descripcion)));
        var peso = new HashMap<String, Double>(); for (String w : q) { long n = dice.values().stream().filter(x -> x.contains(w)).count(); if (n > 0) peso.put(w, Math.log(1 + (double) todas.size() / n)); }
        double total = peso.values().stream().mapToDouble(x -> x).sum(); if (peso.size() * 2 < q.size()) return List.of();       // casi nada de lo que dijo existe
        var punto = new HashMap<Propiedad, Double>(); dice.forEach((p, x) -> { double s = peso.entrySet().stream().filter(e -> x.contains(e.getKey())).mapToDouble(Map.Entry::getValue).sum(); if (s >= total * 0.6) punto.put(p, s); });
        return punto.keySet().stream().sorted(Comparator.comparingDouble((Propiedad p) -> -punto.get(p)).thenComparing(p -> p.id)).toList();
    }
}
