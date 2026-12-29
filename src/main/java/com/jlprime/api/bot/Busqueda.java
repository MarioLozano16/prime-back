package com.jlprime.api.bot;

import com.jlprime.api.modelo.Propiedad;
import java.util.*;
import java.util.regex.Pattern;

/** Entiende cómo pide la gente una propiedad: «edificios comerciales», «un hospital», «la de tal calle». El catálogo dice «Edificio» y la calle solo viene en la descripción. */
public final class Busqueda {
    private Busqueda() { }
    /** Lo que se pide → tipos del catálogo que lo cumplen. */
    private static final Map<Pattern, Pattern> TIPOS = new LinkedHashMap<>();
    private static void tipo(String pide, String es) { TIPOS.put(palabra(pide), Pattern.compile(es)); }
    /** La palabra entera, en singular o plural: «hospital» no es «hospitalidad» ni «local» es «localizado». */
    private static Pattern palabra(String p) { return Pattern.compile("\\b(" + p + ")(s|es)?\\b"); }
    static {
        tipo("casa", "casa|villa"); tipo("departamento|depa|depto|penthouse|loft", "depart|penthouse|loft"); tipo("terreno|lote|predio", "terreno|lote"); tipo("edificio", "edificio"); tipo("local|plaza", "local"); tipo("oficina|despacho", "oficina");
        tipo("consultorio", "consultorio"); tipo("bodega|nave|industrial", "bodega|nave"); tipo("hotel|hostal|posada", "hotel"); tipo("productivo", "productivo"); tipo("rancho|hacienda", "rancho|hacienda"); tipo("quinta", "quinta"); tipo("villa", "villa");
    }
    private static final Pattern SALUD = palabra("hospital|clinica|sanatorio|medic[oa]"), NEGOCIO = Pattern.compile("comerci|negocio"), GRANDE = Pattern.compile("edificio|local|productivo|oficina|consultorio");
    /** El catálogo los llama «Inmueble productivo» o «Edificio»: para qué sirven lo dice el texto. Lo que se pide → cómo lo nombra una ficha. */
    private static final Map<Pattern, Pattern> USOS = Map.of(SALUD, palabra("hospital|hospitalari[oa]|clinica|sanatorio|medic[oa]|quirofano|servicios de salud"), palabra("hotel|hostal|posada"), palabra("hotel|hostal|posada|hospedaje"), palabra("bodega|nave|industrial"), palabra("bodega|nave industrial|industrial"));
    /** Lo que va antes de la palabra dice si el inmueble lo es, si podría serlo o si solo le queda cerca o lo incluye. Manda la señal más próxima. */
    private static final Pattern LO_ES = Pattern.compile("\\b(vocacion|opera|operando|funciona|funcionando|actualmente|infraestructura|especializad[oa]|equipad[oa]|uso|giro|se trata de|es una?)\\b"), PODRIA = Pattern.compile("\\b(ideal|apt[oa]|perfect[oa]|potencial|adapta\\w*|convertir\\w*|puede|podria|permite|opcion|posibilidad)\\b"),
        AJENO = Pattern.compile("\\b(cerca|cercan[oa]s?|cercania|frente|junto|pasos?|minutos?|min|metros|mts|km|proxim[oa]s?|vecin[oa]s?|rodead[oa]|lado|esquina|entre|llegar|acceso|corredor|zona|con|incluye|tiene|cuarto de|area de|no)\\b"), GIRO = Pattern.compile("^[- ]*(comercial|privad|equipad)");
    private static int ultima(Pattern p, String t) { int n = -1; for (var m = p.matcher(t); m.find(); ) n = m.end(); return n; }
    /** 2 si la ficha dice que lo es, 1 si dice que podría serlo, 0 si no o solo lo menciona. */
    private static int uso(Pattern que, Propiedad p) {
        int mejor = 0; String[] partes = (Lectura.plano(p.titulo) + ".\n" + Lectura.plano(p.descripcion) + ".\n" + Lectura.plano(p.caracteristicas)).split("[.;\\n]+");
        for (int i = 0; i < partes.length; i++) for (var m = que.matcher(partes[i]); m.find(); ) {
            String antes = partes[i].substring(Math.max(0, m.start() - 80), m.start()); int es = ultima(LO_ES, antes), podria = ultima(PODRIA, antes), ajeno = ultima(AJENO, antes);
            int n = ajeno > Math.max(es, podria) ? 0 : es > podria ? 2 : podria >= 0 ? 1 : i == 0 || GIRO.matcher(partes[i].substring(m.end())).find() || i == 1 && antes.isBlank() ? 2 : antes.matches(".*\\bpara\\b.*") ? 1 : 0; mejor = Math.max(mejor, n);
        }
        return mejor;
    }
    private static final List<String> VOCABULARIO = List.of("casa", "departamento", "terreno", "edificio", "local", "oficina", "consultorio", "bodega", "industrial", "hotel", "rancho", "quinta", "villa", "hacienda", "hostal", "posada", "hospital", "clinica", "comercial", "condominio", "habitacional", "residencial", "propiedad", "inmueble");
    private static String corrige(String t) { return Arrays.stream(Lectura.plano(t).split("[^a-z0-9ñ]+")).map(w -> { String u = w.length() > 5 ? w.replaceAll("(?<=[^aeiou])es$|s$", "") : w; return u.length() < 5 || VOCABULARIO.contains(u) ? w : VOCABULARIO.stream().filter(v -> v.length() > 4 && parecida(sonido(u), sonido(v))).findFirst().orElse(w); }).reduce((a, b) -> a + " " + b).orElse(""); }
    /** Lo que se pide de una casa no sirve para buscar un hospital. */
    public static String familia(String tipo) {
        if (tipo == null) return null; String q = corrige(tipo);
        return q.matches(".*\\b(terreno|lote|predio).*") ? "TERRENO" : q.matches(".*\\b(casa|depa|depto|penthouse|loft|quinta|villa|condominio|residencial).*") ? "VIVIENDA" : "COMERCIAL";
    }
    public static boolean nombraTipo(String texto) { String q = corrige(texto); return TIPOS.keySet().stream().anyMatch(t -> t.matcher(q).find()); }
    public static boolean tipo(String pide, Propiedad p) { return nivel(pide, p) > 0; }
    /** 2: es lo que pide. 1: no lo es, pero su ficha dice que podría adaptarse. 0: no cumple. */
    public static int nivel(String pide, Propiedad p) {
        String q = corrige(pide), t = Lectura.plano(p.tipo); boolean conocido = false;
        for (var e : TIPOS.entrySet()) if (e.getKey().matcher(q).find()) {
            conocido = true; if (!e.getValue().matcher(t).find()) continue;
            if (t.startsWith("terreno") && (NEGOCIO.matcher(q).find() && !t.contains("comercial") || q.contains("habitacional") && !t.contains("habitacional"))) continue;
            if (q.contains("condominio") && t.startsWith("casa") && !t.contains("condominio")) continue;
            return 2;
        }
        for (var e : USOS.entrySet()) if (e.getKey().matcher(q).find()) { int n = GRANDE.matcher(t).find() ? uso(e.getValue(), p) : 0; return n == 0 && e.getKey() == SALUD && t.contains("consultorio") ? 1 : n; }
        if (conocido) return 0;
        if (NEGOCIO.matcher(q).find()) return GRANDE.matcher(t).find() || t.contains("comercial") ? 2 : 0;
        if (q.matches(".*\\b(inmueble|propiedad|cualquier|todo).*")) return 2;
        String w = q.replaceAll("(?<=[^aeiou])es$|s$", ""); if (w.isBlank()) return 0; Pattern x = palabra(Pattern.quote(w)); return x.matcher(t).find() ? 2 : uso(x, p);
    }
    /** Como suena: «ospital», «Dias», «Akapansingo». */
    private static String sonido(String w) { return w.replace("qu", "k").replaceAll("c(?=[ei])", "s").replace("ch", "#").replace('c', 'k').replace('z', 's').replace('v', 'b').replace("ll", "y").replace("h", "").replaceAll("(.)\\1", "$1"); }
    private static boolean parecida(String a, String b) {
        if (a.equals(b)) return true; int n = Math.min(a.length(), b.length()), max = n >= 8 ? 2 : n >= 5 ? 1 : 0; if (max == 0 || Math.abs(a.length() - b.length()) > max || a.matches(".*\\d.*")) return false;
        int[] f = new int[b.length() + 1]; for (int j = 0; j < f.length; j++) f[j] = j;
        for (int i = 1; i <= a.length(); i++) { int d = f[0]; f[0] = i; for (int j = 1; j < f.length; j++) { int u = f[j]; f[j] = Math.min(Math.min(f[j], f[j - 1]) + 1, d + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); d = u; } } return f[b.length()] <= max;
    }
    /** La zona mal escrita: todas sus palabras se parecen a las de la ficha. */
    public static boolean zonaParecida(String z, String texto) { var t = palabras(texto); var q = palabras(z); return !q.isEmpty() && q.stream().allMatch(w -> t.stream().anyMatch(y -> parecida(w, y))); }
    /** «el corazón de Cuernavaca» es el centro. */
    public static String zona(String z) { return Lectura.plano(z).replaceAll("^(en |el |la |los |las |colonia |col\\.? |fracc(ionamiento|\\.)? |zona )+", "").replaceAll("^(corazon|centro) de cuernavaca$|^cuernavaca corazon$", "cuernavaca centro").strip(); }

    private static final Set<String> VACIAS = Set.of("una", "uno", "unos", "unas", "que", "con", "del", "los", "las", "por", "para", "venta", "renta", "vende", "busca", "busco", "llamado", "llamada", "nombre", "propiedad", "calle", "avenida", "quiero", "tiene", "tienen", "esta", "ese", "esa", "opciones", "mexico", "morelos");
    private static List<String> palabras(String t) { return Arrays.stream(Lectura.plano(t).split("[^a-z0-9ñ]+")).filter(x -> x.length() > 2 && !VACIAS.contains(x)).map(x -> x.length() > 4 ? x.replaceAll("(?<=[^aeiou])es$|s$", "") : x).map(Busqueda::sonido).distinct().toList(); }
    /** Las que mencionan ese nombre, calle o frase, la mejor primero. Lo raro (una calle) pesa más que lo común («Cuernavaca»). */
    public static List<Propiedad> porTexto(Collection<Propiedad> todas, String texto) {
        List<String> q = palabras(texto); if (q.isEmpty() || todas.isEmpty()) return List.of();
        var dice = new LinkedHashMap<Propiedad, Set<String>>(); for (Propiedad p : todas) dice.put(p, new HashSet<>(palabras(p.titulo + " " + p.tipo + " " + p.zona + " " + p.caracteristicas + " " + p.descripcion)));
        var todasPalabras = new HashSet<String>(); dice.values().forEach(todasPalabras::addAll);
        for (String w : q) if (!todasPalabras.contains(w)) dice.values().forEach(x -> { if (x.stream().anyMatch(y -> parecida(w, y))) x.add(w); });       // mal escrita
        var peso = new HashMap<String, Double>(); for (String w : q) { long n = dice.values().stream().filter(x -> x.contains(w)).count(); if (n > 0) peso.put(w, Math.log(1 + (double) todas.size() / n)); }
        double total = peso.values().stream().mapToDouble(x -> x).sum(); if (peso.size() * 2 < q.size()) return List.of();       // casi nada de lo que dijo existe
        var punto = new HashMap<Propiedad, Double>(); dice.forEach((p, x) -> { double s = peso.entrySet().stream().filter(e -> x.contains(e.getKey())).mapToDouble(Map.Entry::getValue).sum(); if (s >= total * 0.6) punto.put(p, s); });
        return punto.keySet().stream().sorted(Comparator.comparingDouble((Propiedad p) -> -punto.get(p)).thenComparing(p -> p.id)).toList();
    }
}
