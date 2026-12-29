package com.jlprime.api.asistente;

import com.jlprime.api.asistente.Buscador.*;
import com.jlprime.api.asistente.Origen.Casa;
import com.jlprime.api.modelo.Propiedad;
import com.jlprime.api.reparto.Horario;
import java.math.*;
import java.text.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Los textos para WhatsApp: negritas con un asterisco, sin tablas y con pocos emojis. Solo pone lo que consta. */
public final class Formato {
    private Formato() { }
    private static final Locale MX = Locale.of("es", "MX");
    static final Map<String, String> ESTADOS = Map.of("ACTIVA", "publicada", "BORRADOR", "sin publicar", "EN_CONTRATO", "en contrato", "PENDIENTE", "apartada o en pausa", "CERRADA", "vendida o rentada", "CANCELADA", "retirada");
    static String n(BigDecimal x) { return new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US)).format(x); }
    static String dinero(BigDecimal x, String moneda) { return "$" + n(x) + " " + moneda; }
    static String momento(Instant t) { return t == null ? "sin dato" : DateTimeFormatter.ofPattern("d 'de' MMMM, H:mm", MX).format(t.atZone(Horario.ZONA)); }
    static String dia(LocalDate f) { return DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", MX).format(f); }
    static String corta(String s, int max) { return s.length() <= max ? s : s.substring(0, max - 1).stripTrailing() + "…"; }
    static String medidas(Casa c) {
        List<String> x = new ArrayList<>(); Propiedad p = c.p(); if (p.recamaras != null) x.add(p.recamaras + " rec."); if (p.banos != null) x.add(n(p.banos) + " baños"); if (c.construccion() != null) x.add(n(c.construccion()) + " m² const."); if (c.terreno() != null) x.add(n(c.terreno()) + " m² terreno"); if (c.cajones() != null) x.add(c.cajones() + " autos");
        return String.join(" · ", x);
    }
    static String renglon(int n, Hallazgo h, Set<String> puede) {
        Propiedad p = h.casa().p(); StringBuilder s = new StringBuilder("*" + n + ". " + p.titulo + "*\n📍 " + p.zona); if (puede.contains("inventario.precios")) s.append("\n💰 ").append(dinero(p.precio, p.moneda)).append(p.precioOculto ? " (oculto al público)" : ""); String m = medidas(h.casa()); if (!m.isEmpty()) s.append("\n").append(m);
        if (!p.estado.equals("ACTIVA")) s.append("\nEstado: ").append(ESTADOS.getOrDefault(p.estado, p.estado)); if (!h.difiere().isEmpty()) s.append("\n↔️ ").append(mayuscula(String.join("; ", h.difiere()))); if (!h.porConfirmar().isEmpty()) s.append("\n❔ Por confirmar: ").append(String.join(", ", h.porConfirmar())).append(". La ficha no lo indica"); if (!h.razones().isEmpty()) s.append("\n✔️ ").append(mayuscula(String.join("; ", h.razones())));
        s.append("\nClave ").append(p.clave); if (puede.contains("inventario.enlaces")) s.append(p.fichaUrl == null ? "\nSin enlace público" : "\n" + p.fichaUrl); return s.toString();
    }
    /** Para el equipo: solo los campos que la persona tiene permitidos. */
    static String detalle(Casa c, Set<String> puede) {
        Propiedad p = c.p(); StringBuilder s = new StringBuilder("🏠 *" + p.titulo + "*\nClave " + p.clave + " · " + ESTADOS.getOrDefault(p.estado, p.estado) + "\n📍 " + p.zona);
        if (puede.contains("inventario.direccion")) s.append("\nDirección: ").append(c.direccion() == null || c.direccion().isBlank() ? "no consta" : c.direccion());
        if (puede.contains("inventario.precios")) s.append("\n💰 ").append(dinero(p.precio, p.moneda)).append(p.precioOculto ? " (oculto al público)" : ""); String m = medidas(c); if (!m.isEmpty()) s.append("\n").append(m);
        s.append("\nAlberca: ").append(switch (Buscador.rasgo(c, "alberca")) { case SI -> "sí"; case NO -> "no"; case SIN_DATO -> "no especificada"; });
        if (c.exclusiva() != null) s.append("\n").append(c.exclusiva() ? "Exclusiva" : "Sin exclusiva"); if (puede.contains("asesores.captadores")) s.append("\nCaptó: ").append(c.captador() == null ? "no consta" : c.captador());
        if (puede.contains("inventario.captacion")) s.append("\nAlta: ").append(c.alta() == null ? "no consta" : c.alta().toString()); if (!p.descripcion.isBlank()) s.append("\n\n").append(corta(p.descripcion.replaceAll("\\s+", " ").strip(), 500));
        if (puede.contains("inventario.enlaces")) s.append("\n\n").append(p.fichaUrl == null ? "Sin enlace público registrado." : "🔗 " + p.fichaUrl); return s.toString();
    }
    /** Para reenviar a un cliente: nada interno, aunque quien la pide sí pueda verlo. */
    static String ficha(Casa c, List<String> fotos) {
        Propiedad p = c.p(); StringBuilder s = new StringBuilder("🏡 *" + p.titulo + "*\n📍 " + p.zona + "\n💰 " + (p.precioOculto ? "Precio a consultar" : dinero(p.precio, p.moneda))); String m = medidas(c); if (!m.isEmpty()) s.append("\n📐 ").append(m);
        if (!p.descripcion.isBlank()) s.append("\n\n").append(corta(limpia(p.descripcion), 700)); if (p.fichaUrl != null) s.append("\n\n🔗 ").append(p.fichaUrl); if (!fotos.isEmpty()) s.append("\n📷 ").append(String.join("\n", fotos));
        return s.append("\n\nInformación sujeta a cambios y disponibilidad.\n*CENTURY 21 JL Prime*").toString();
    }
    /** La descripción pública a veces trae datos de contacto o de comisión: a un cliente no le van. */
    static String limpia(String t) { return String.join(" ", Arrays.stream(t.replaceAll("\\s+", " ").strip().split("(?<=[.!?])\\s+")).filter(x -> !com.jlprime.api.bot.Lectura.plano(x).matches(".*(\\b(comision\\w*|comparto|propietari[oa]s?|duen[oa]s?|captad\\w+|asesor\\w*|colegas?|interno|llam\\w+|whatsapp)\\b|(\\d[ .-]?){10}|@).*")).toList()); }
    static String comparar(List<Casa> xs, Set<String> puede) {
        StringBuilder s = new StringBuilder("⚖️ *Comparación*"); for (int i = 0; i < xs.size(); i++) { Casa c = xs.get(i); s.append("\n\n*").append(i + 1).append(". ").append(c.p().titulo).append("* (").append(c.p().clave).append(")\n📍 ").append(c.p().zona); if (puede.contains("inventario.precios")) s.append("\n💰 ").append(dinero(c.p().precio, c.p().moneda)); String m = medidas(c); s.append("\n").append(m.isEmpty() ? "Sin medidas registradas" : m).append("\nAlberca: ").append(switch (Buscador.rasgo(c, "alberca")) { case SI -> "sí"; case NO -> "no"; case SIN_DATO -> "no especificada"; }); }
        if (puede.contains("inventario.precios") && xs.stream().map(c -> c.p().operacion + c.p().moneda).distinct().count() == 1) { Casa a = xs.stream().min(Comparator.comparing(c -> c.p().precio)).orElseThrow(), b = xs.stream().max(Comparator.comparing(c -> c.p().precio)).orElseThrow(); BigDecimal dif = b.p().precio.subtract(a.p().precio); if (dif.signum() > 0) s.append("\n\nLa ").append(a.p().clave).append(" cuesta ").append(dinero(dif, a.p().moneda)).append(" menos que la ").append(b.p().clave).append("."); }
        return s.toString();
    }
    public static String filtros(Filtros f) {
        List<String> x = new ArrayList<>(); if (f.tipo != null) x.add(f.tipo); if (f.operacion != null) x.add(f.operacion.equals("RENTA") ? "en renta" : "en venta"); if (f.zona != null) x.add("en " + f.zona); if (f.min != null) x.add("desde $" + n(f.min)); if (f.max != null) x.add((f.flexible ? "alrededor de $" : "hasta $") + n(f.max) + (f.moneda == null ? "" : " " + f.moneda)); if (f.recamaras != null) x.add(f.recamaras + "+ recámaras"); if (f.banos != null) x.add(f.banos + "+ baños"); if (f.cajones != null) x.add(f.cajones + "+ autos");
        if (f.construccion != null) x.add(n(f.construccion) + "+ m² de construcción"); if (f.terreno != null) x.add(n(f.terreno) + "+ m² de terreno"); if (f.exclusiva != null) x.add(f.exclusiva ? "exclusivas" : "sin exclusiva"); x.addAll(f.caracteristicas); if (!f.deseables.isEmpty()) x.add("de preferencia con " + String.join(" y ", f.deseables)); if (f.texto != null) x.add("«" + f.texto + "»"); return String.join(", ", x);
    }
    static String mayuscula(String s) { return s.isEmpty() ? s : s.substring(0, 1).toUpperCase() + s.substring(1); }
}
