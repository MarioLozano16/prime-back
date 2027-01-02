package com.jlprime.api.piloto;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/** Elige del inventario propio lo que cumple de verdad. Aquí se decide qué se puede ofrecer, no en la IA. */
@Component
public class Recomendador {
    public static final int RONDAS = 3, POR_RONDA = 3;
    public record Eleccion(List<Propiedad> propiedades, int enOtrasZonas, int arriba, BigDecimal desde, boolean adaptables, int porAdaptar) { }
    private final Repos.Propiedades propiedades;
    public Recomendador(Repos.Propiedades propiedades) { this.propiedades = propiedades; }

    /** Por qué no se puede ofrecer; null si se puede. */
    public static String impedimento(Propiedad p) {
        if (p.prueba) return "Es ficticia"; if (!p.estado.equals("ACTIVA")) return "Ya no está disponible"; if (p.precioOculto || p.precio == null) return "No tiene precio público";
        if (p.fichaUrl == null || !p.fichaUrl.startsWith("https://")) return "No tiene liga pública";
        double n = p.precio.doubleValue(); boolean renta = p.operacion.equals("RENTA");
        if (renta ? n < 1_500 || n > 500_000 : n < (p.moneda.equals("USD") ? 10_000 : 150_000) || n > 1_000_000_000) return "El precio parece equivocado";
        if (contradice(p)) return "Su ficha se contradice: dice que ya no está";
        return null;
    }
    /** Sigue activa, pero su ficha dice que ya no está. */
    public static boolean contradice(Propiedad p) { return Lectura.plano(p.titulo + " " + p.caracteristicas).matches("(?s).*\\b(vendid[oa]|rentad[oa]|apartad[oa]|suspendid[oa]|cancelad[oa])\\b.*"); }
    static BigDecimal numero(Object o) { if (o == null) return null; try { return new BigDecimal(o.toString()); } catch (NumberFormatException e) { return null; } }
    @SuppressWarnings("unchecked") static List<String> lista(Object o) { return o instanceof List<?> l ? (List<String>) l : o == null ? List.of() : List.of(o.toString()); }

    /** Hasta tres. El máximo del cliente se respeta; solo con su permiso se sube hasta 10 %. */
    public Eleccion elegir(Map<String, Object> q, Set<Long> vistas) { return elegir(q, vistas, null); }
    /** menosQue: solo lo que cuesta menos que esa, en su misma moneda. El máximo del cliente sigue mandando. */
    public Eleccion elegir(Map<String, Object> q, Set<Long> vistas, Propiedad menosQue) {
        BigDecimal tope = numero(q.get("presupuesto")), max = tope == null ? BigDecimal.valueOf(1_000_000_000_000L) : Boolean.TRUE.equals(q.get("acepta_exceder")) ? tope.multiply(new BigDecimal("1.1")) : tope;
        String moneda = String.valueOf(q.getOrDefault("moneda", "MXN")), tipo = q.get("tipo_inmueble") == null ? null : q.get("tipo_inmueble").toString();
        List<String> zonas = lista(q.get("zonas")).stream().map(Busqueda::zona).toList(), no = lista(q.get("descarta")).stream().map(Lectura::plano).toList(), gustos = Stream.concat(lista(q.get("indispensables")).stream(), lista(q.get("deseables")).stream()).map(Lectura::plano).toList();
        List<Propiedad> candidatas = propiedades.opciones(q.get("operacion").toString(), BigDecimal.ZERO, BigDecimal.valueOf(1_000_000_000_000L), false, PageRequest.of(0, 500)).stream()
            .filter(p -> impedimento(p) == null && !vistas.contains(p.id) && (tope == null || p.moneda.equals(moneda)) && (menosQue == null || p.moneda.equals(menosQue.moneda) && p.precio.compareTo(menosQue.precio) < 0))
            .filter(p -> cabe(q.get("recamaras"), p.recamaras == null ? null : BigDecimal.valueOf(p.recamaras)) && cabe(q.get("banos"), p.banos) && cabe(q.get("superficie_m2"), p.superficieM2) && cajones(q.get("estacionamientos"), p))
            .filter(p -> no.stream().noneMatch(x -> x.length() > 3 && Lectura.plano(p.titulo + " " + p.zona).contains(x))).toList();
        // Si hay lo que pide, no se mezcla con lo que solo podría adaptarse.
        boolean adapta = Boolean.TRUE.equals(q.get("acepta_adaptables")); int nivel = tipo == null ? 2 : candidatas.stream().mapToInt(p -> Busqueda.nivel(tipo, p)).max().orElse(0); List<Propiedad> cumplen = tipo == null ? candidatas : nivel == 0 ? List.of() : candidatas.stream().filter(p -> adapta ? Busqueda.nivel(tipo, p) > 0 : Busqueda.nivel(tipo, p) == nivel).toList();
        List<Propiedad> ok = cumplen.stream().filter(p -> p.precio.compareTo(max) <= 0).toList(), caras = cumplen.stream().filter(p -> p.precio.compareTo(max) > 0 && (zonas.isEmpty() || Boolean.TRUE.equals(q.get("acepta_otras_zonas")) || zonas.stream().anyMatch(z -> Lectura.plano(p.zona + " " + p.titulo + " " + p.descripcion).contains(z)))).toList();
        List<Propiedad> aqui = zonas.isEmpty() || Boolean.TRUE.equals(q.get("acepta_otras_zonas")) ? ok : ok.stream().filter(p -> zonas.stream().anyMatch(z -> Lectura.plano(p.zona + " " + p.titulo).contains(z))).toList();
        if (aqui.isEmpty()) aqui = ok.stream().filter(p -> zonas.stream().anyMatch(z -> Lectura.plano(p.descripcion).contains(z))).toList();
        if (aqui.isEmpty()) aqui = ok.stream().filter(p -> zonas.stream().anyMatch(z -> Busqueda.zonaParecida(z, p.zona + " " + p.titulo))).toList();
        List<Propiedad> r = aqui.stream().sorted(Comparator.comparingInt((Propiedad p) -> tipo == null ? 0 : -Busqueda.nivel(tipo, p)).thenComparingLong(p -> -zonas.stream().filter(z -> Lectura.plano(p.zona + " " + p.titulo).contains(z)).count()).thenComparing(p -> zonas.isEmpty() && !Lectura.plano(p.zona).contains("cuernavaca")).thenComparingLong(p -> -coincide(p, gustos)).thenComparing(p -> p.precio, Comparator.reverseOrder()).thenComparing(p -> p.id)).limit(POR_RONDA).toList();
        return new Eleccion(r, ok.size() - aqui.size(), caras.size(), caras.stream().map(p -> p.precio).min(Comparator.naturalOrder()).orElse(null), tipo != null && r.stream().anyMatch(p -> Busqueda.nivel(tipo, p) == 1), nivel == 2 && !adapta && tipo != null ? (int) candidatas.stream().filter(p -> Busqueda.nivel(tipo, p) == 1 && p.precio.compareTo(max) <= 0).count() : 0);
    }
    /** Lo que la ficha no dice no se da por cumplido. */
    private static boolean cabe(Object pide, BigDecimal tiene) { BigDecimal n = numero(pide); return n == null || tiene != null && tiene.compareTo(n) >= 0; }
    /** 21Online no manda los cajones: si la ficha no los dice no se descarta, pero si dice menos no cumple. */
    private static boolean cajones(Object pide, Propiedad p) { BigDecimal n = numero(pide); if (n == null) return true; for (Matcher m = MEDIDA.matcher(p.caracteristicas); m.find(); ) if (m.group(1).startsWith("E")) return numero(m.group(2)).compareTo(n) >= 0; return true; }
    private static long coincide(Propiedad p, List<String> gustos) { String t = Lectura.plano(p.titulo + " " + p.caracteristicas + " " + p.descripcion); return gustos.stream().filter(g -> Arrays.stream(g.split("\\W+")).filter(x -> x.length() > 3).anyMatch(t::contains)).count(); }

    static String cifra(BigDecimal n) { return n.stripTrailingZeros().scale() <= 0 ? NumberFormat.getIntegerInstance(Locale.US).format(n) : n.stripTrailingZeros().toPlainString(); }
    public static String precio(Propiedad p) { return "$" + cifra(p.precio) + " " + p.moneda + (p.operacion.equals("RENTA") ? " al mes" : ""); }
    /** Solo lo que está en la ficha. */
    public static List<String> cualidades(Propiedad p) {
        var r = new ArrayList<String>(); boolean rec = p.recamaras != null && p.recamaras > 0, ban = p.banos != null && p.banos.signum() > 0;
        if (rec || ban) r.add((rec ? p.recamaras + (p.recamaras == 1 ? " recámara" : " recámaras") : "") + (rec && ban ? " y " : "") + (ban ? cifra(p.banos) + (p.banos.compareTo(BigDecimal.ONE) == 0 ? " baño" : " baños") : ""));
        if (p.superficieM2 != null && p.superficieM2.signum() > 0) r.add(cifra(p.superficieM2) + " m²");
        for (String x : p.caracteristicas.split("[·|;,\\n]")) { String t = Filtro.sinContacto(x).strip(); if (r.size() < 5 && !Filtro.privado(t) && t.length() > 3 && t.length() <= 60 && !Lectura.plano(t).matches(".*(recamara|bano|m2|m²|\\[|http).*")) r.add(t.substring(0, 1).toUpperCase() + t.substring(1)); }
        return r;
    }
    /** Como la conoce el cliente: sin el número de la oficina. */
    public static String clave(Propiedad p) { return p.clave.replaceAll("--\\d+$", ""); }
    static String nombre(Propiedad p) { return (Lectura.plano(p.tipo).equals("") ? "Propiedad" : p.tipo) + " en " + lugar(p); }
    /** La colonia, sin el municipio. */
    static String lugar(Propiedad p) { return p.zona.split(",")[0].strip(); }
    private static final Pattern MEDIDA = Pattern.compile("(Construcción|Terreno|Estacionamientos): ([\\d.,]*\\d)");
    /** Recámaras, baños y superficies, como están en la ficha. */
    static List<String> medidas(Propiedad p) {
        var r = new ArrayList<String>(); if (p.recamaras != null && p.recamaras > 0) r.add(p.recamaras + (p.recamaras == 1 ? " recámara" : " recámaras")); if (p.banos != null && p.banos.signum() > 0) r.add(cifra(p.banos) + (p.banos.compareTo(BigDecimal.ONE) == 0 ? " baño" : " baños"));
        boolean m2 = false; Matcher m = MEDIDA.matcher(p.caracteristicas); while (m.find()) { boolean uno = m.group(2).equals("1"); r.add(switch (m.group(1)) { case "Terreno" -> m.group(2) + " m² de terreno"; case "Construcción" -> m.group(2) + " m² de construcción"; default -> m.group(2) + (uno ? " estacionamiento" : " estacionamientos"); }); m2 |= !m.group(1).startsWith("E"); }
        if (!m2 && p.superficieM2 != null && p.superficieM2.signum() > 0) r.add(cifra(p.superficieM2) + " m²"); return r;
    }
    private static final Pattern VALOR = Pattern.compile("jardin|alberca|jacuzzi|asador|terraza|roof|vista|un solo nivel|una sola planta|vigilancia|seguridad|privada|cocina|vestidor|estudio|bodega|cisterna|panel(es)? solar|palapa|ilumina|ventila|amplio|amplia|remodelad|avenida|frente|esquina|elevador|uso de suelo|cuarto de servicio|balcon|chimenea|gimnasio|casa club");
    /** Dos cualidades de su propia ficha, primero las que tocan lo que pidió. Si la ficha no dice nada, no se inventan. */
    static List<String> destaca(Propiedad p, List<String> gustos) {
        List<String> g = gustos.stream().map(Lectura::plano).flatMap(x -> Arrays.stream(x.split("\\W+"))).filter(x -> x.length() > 3).toList(); var hay = new LinkedHashMap<String, Long>();
        for (String x : (Filtro.publico(p.caracteristicas.replaceAll("[·|;,]", "\n")) + "\n" + Filtro.publico(p.descripcion)).split("(?<=[.!?])\\s+|\\n")) {
            String t = Filtro.sinContacto(x).replaceAll("^[^\\p{L}\\d¡¿]+|[\\s.]+$", "").replaceAll("\\s+", " "), l = Lectura.plano(t); if (t.length() < 6 || t.length() > 170 || Filtro.privado(t) || t.equals(t.toUpperCase()) || l.matches(".*(http|\\[|\\$|vendid|precio|\\bm2\\b|m²).*") || MEDIDA.matcher(t).find()) continue;
            long v = VALOR.matcher(l).results().map(MatchResult::group).distinct().count() + 3 * g.stream().filter(l::contains).count(); if (v > 0) hay.putIfAbsent(t.substring(0, 1).toUpperCase() + t.substring(1), v);
        }
        return hay.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(2).map(Map.Entry::getKey).toList();
    }
    static String considerar(Propiedad p) { return p.operacion.equals("RENTA") ? "Los requisitos y el depósito los confirma el asesor. Sujeta a disponibilidad." : "El precio no incluye impuestos, derechos, honorarios notariales ni gastos de escrituración. Sujeta a disponibilidad."; }
    /** Una propiedad con su detalle, cuando la pide. */
    public static String mensaje(Propiedad p, int numero) {
        List<String> m = medidas(p), d = destaca(p, List.of());
        return "*%02d · %s*\n*%s*\n%s%s\n*A considerar*\n%s\n\nFotos y detalles: %s\nClave %s.".formatted(numero, nombre(p), precio(p), m.isEmpty() ? "" : String.join(" · ", m) + "\n", d.isEmpty() ? "" : "\n*Destaca por*\n• " + String.join("\n• ", d) + "\n", considerar(p), p.fichaUrl, clave(p));
    }
}
