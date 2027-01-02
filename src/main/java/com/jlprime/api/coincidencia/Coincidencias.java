package com.jlprime.api.coincidencia;

import com.jlprime.api.asistente.*;
import com.jlprime.api.asistente.Buscador.*;
import com.jlprime.api.asistente.Origen.Casa;
import com.jlprime.api.bot.Lectura;
import com.jlprime.api.modelo.Propiedad;
import com.jlprime.api.piloto.Recomendador;
import com.jlprime.api.reparto.Reloj;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** Qué propiedades quedan con lo que pidió cada cliente, y al revés. Solo sugiere: no escribe a nadie ni cambia asignaciones. «Compatible» no quiere decir interesado. */
@Component
public class Coincidencias {
    /** faltan: lo que la ficha no dice. preguntar: lo que el cliente no ha dicho. cambio: ya se había revisado, con otro precio o pidiendo otra cosa. */
    public record Coincidencia(long leadId, String cliente, String asesora, String busca, List<String> preguntar, Instant preferencia, String vigencia, boolean supuesto, long propiedadId, String clave, String titulo, String zona, BigDecimal precio, String moneda, String operacion,
                               List<String> razones, List<String> noCumple, List<String> faltan, String estado, String quien, Instant revisadaEn, boolean cambio) { }
    public record DelCliente(String busca, List<String> preguntar, Instant preferencia, String vigencia, boolean supuesto, int total, int porRevisar, List<Coincidencia> cumplen, List<Coincidencia> casi) { }
    public record DeLaPropiedad(int total, int porRevisar, int antiguas, List<Coincidencia> cumplen, List<Coincidencia> casi) { }
    public record Pendientes(long porRevisar, long clientes, long propiedades, Instant calculadoEn) { }

    private record Busca(long lead, String cliente, Long asesor, String asesora, Long interes, Filtros f, boolean supuesto, List<String> preguntar, Instant cuando) { }
    private record Revision(String estado, String huella, String quien, Instant en) { }
    private record Par(long lead, Long asesor, long propiedad, String huella) { }
    private record Cruce(Instant en, List<Par> pares) { }
    private static final int MUESTRA = 50, CASI = 5; private static final Duration RECIENTE = Duration.ofDays(30), ANTIGUA = Duration.ofDays(90), DURA = Duration.ofMinutes(10);
    private final JdbcTemplate jdbc; private final OrigenSalvia origen; private final Reloj reloj; private final ObjectMapper json; private final Map<Boolean, Cruce> cruces = new java.util.concurrent.ConcurrentHashMap<>();
    public Coincidencias(JdbcTemplate jdbc, OrigenSalvia origen, Reloj reloj, ObjectMapper json) { this.jdbc = jdbc; this.origen = origen; this.reloj = reloj; this.json = json; }

    public DelCliente delCliente(long lead, boolean prueba) {
        List<Casa> casas = origen.casas(prueba); Busca b = buscan(casas, prueba, lead, null).stream().findFirst().orElse(null); if (b == null) return new DelCliente(null, List.of(), null, null, false, 0, 0, List.of(), List.of());
        Map<Long, Revision> vistas = revisiones("lead_id", lead, "propiedad_id"); List<Coincidencia> si = new ArrayList<>(), casi = new ArrayList<>();
        for (Hallazgo h : ordenadas(casas.stream().map(c -> evalua(b, c)).filter(Objects::nonNull), b)) (h.difiere().isEmpty() ? si : casi).add(vista(b, h, vistas.get(h.casa().p().id)));
        return new DelCliente(Formato.filtros(b.f), b.preguntar, b.cuando, vigencia(b), b.supuesto, si.size(), pendientes(si), corta(si, MUESTRA), corta(casi, CASI));
    }
    /** asesor: solo sus clientes; vacío, los de todos. */
    public DeLaPropiedad deLaPropiedad(long id, boolean prueba, Long asesor) {
        List<Casa> casas = origen.casas(prueba); Casa c = casas.stream().filter(x -> x.p().id == id).findFirst().orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe"));
        Map<Long, Revision> vistas = revisiones("propiedad_id", id, "lead_id"); List<Coincidencia> si = new ArrayList<>(), casi = new ArrayList<>();
        Map<String, Object> visto = new HashMap<>(); for (Busca b : buscan(casas, prueba, null, asesor)) { Hallazgo h = evalua(b, c, visto); if (h != null) (h.difiere().isEmpty() ? si : casi).add(vista(b, h, vistas.get(b.lead))); }
        Comparator<Coincidencia> orden = Comparator.comparing((Coincidencia x) -> x.vigencia.equals("ANTIGUA")).thenComparing(x -> x.faltan.size() + x.preguntar.size()).thenComparing(Coincidencia::preferencia, Comparator.reverseOrder()).thenComparing(Coincidencia::leadId); si.sort(orden); casi.sort(orden);
        int antiguas = (int) si.stream().filter(x -> x.vigencia.equals("ANTIGUA")).count(); return new DeLaPropiedad(si.size() - antiguas, pendientes(si), antiguas, corta(si, MUESTRA), corta(casi, CASI));
    }
    /** El cruce completo se guarda diez minutos; lo revisado se descuenta al momento. */
    public Pendientes pendientes(boolean prueba, Long asesor) {
        Cruce x = cruces.get(prueba); if (x == null || Duration.between(x.en, reloj.ahora()).abs().compareTo(DURA) > 0) cruces.put(prueba, x = cruza(prueba));
        Map<String, String> vistas = new HashMap<>(); jdbc.query("select lead_id, propiedad_id, huella from coincidencia", r -> { vistas.put(r.getLong(1) + "-" + r.getLong(2), r.getString(3)); });
        List<Par> ps = x.pares.stream().filter(p -> (asesor == null || asesor.equals(p.asesor)) && !p.huella.equals(vistas.get(p.lead + "-" + p.propiedad))).toList();
        return new Pendientes(ps.size(), ps.stream().map(Par::lead).distinct().count(), ps.stream().map(Par::propiedad).distinct().count(), x.en);
    }
    private Cruce cruza(boolean prueba) {
        List<Casa> casas = origen.casas(prueba), hay = casas.stream().filter(Coincidencias::sirve).toList(); List<Par> r = new ArrayList<>(); Map<String, Object> visto = new HashMap<>();
        for (Busca b : buscan(casas, prueba, null, null)) if (!vigencia(b).equals("ANTIGUA")) for (Casa c : hay) { Hallazgo h = evalua(b, c, visto); if (h != null && h.difiere().isEmpty()) r.add(new Par(b.lead, b.asesor, c.p().id, huella(b, c.p()))); }
        return new Cruce(reloj.ahora(), r);
    }
    public void revisar(long lead, long propiedad, String estado, String quien, boolean prueba) {
        if (estado.equals("POR_REVISAR")) { jdbc.update("delete from coincidencia where lead_id = ? and propiedad_id = ?", lead, propiedad); return; }
        List<Casa> casas = origen.casas(prueba); Casa c = casas.stream().filter(x -> x.p().id == propiedad).findFirst().orElseThrow(() -> new IllegalArgumentException("Esa propiedad no existe"));
        Busca b = buscan(casas, prueba, lead, null).stream().findFirst().filter(x -> evalua(x, c) != null).orElseThrow(() -> new IllegalArgumentException("Esa propiedad ya no coincide con lo que busca"));
        jdbc.update("insert into coincidencia(lead_id, propiedad_id, estado, huella, quien, en) values (?,?,?,?,?,?) on conflict (lead_id, propiedad_id) do update set estado = excluded.estado, huella = excluded.huella, quien = excluded.quien, en = excluded.en", lead, propiedad, estado, huella(b, c.p()), quien, Timestamp.from(reloj.ahora()));
    }

    private static boolean sirve(Casa c) { return c.p().estado.equals("ACTIVA") && !Recomendador.contradice(c.p()); }
    /** Como mucho una diferencia. La propiedad por la que ya preguntó no es una sugerencia. */
    private static Hallazgo evalua(Busca b, Casa c) { return evalua(b, c, new HashMap<>()); }
    private static Hallazgo evalua(Busca b, Casa c, Map<String, Object> visto) {
        if (b.f.operacion == null || b.f.zona == null && b.f.max == null || c.p().id.equals(b.interes) || !b.f.operacion.equals(c.p().operacion) || !(Boolean) visto.computeIfAbsent(c.p().id + "|sirve", k -> sirve(c))) return null;
        Hallazgo h = Buscador.evalua(c, b.f, Set.of(), visto); return h == null || h.difiere().size() > 1 ? null : h;
    }
    private static List<Hallazgo> ordenadas(Stream<Hallazgo> hs, Busca b) {
        BigDecimal meta = b.supuesto ? b.f.max.add(b.f.min).divide(BigDecimal.TWO) : b.f.max; return hs.sorted(Comparator.comparingInt((Hallazgo h) -> h.porConfirmar().size()).thenComparing(h -> -h.gustos()).thenComparing(h -> meta == null ? BigDecimal.ZERO : h.casa().p().precio.subtract(meta).abs()).thenComparing(h -> h.casa().p().id)).toList();
    }
    private Coincidencia vista(Busca b, Hallazgo h, Revision r) {
        Propiedad p = h.casa().p(); boolean vale = r != null && r.huella.equals(huella(b, p));
        return new Coincidencia(b.lead, b.cliente, b.asesora, Formato.filtros(b.f), b.preguntar, b.cuando, vigencia(b), b.supuesto, p.id, p.clave, p.titulo, p.zona, p.precio, p.moneda, p.operacion, dicho(h.razones(), b), dicho(h.difiere(), b), h.porConfirmar(), vale ? r.estado : "POR_REVISAR", vale ? r.quien : null, vale ? r.en : null, r != null && !vale);
    }
    private static List<String> dicho(List<String> xs, Busca b) {
        return xs.stream().map(x -> !b.supuesto ? x.replace("tu presupuesto", "su presupuesto") : switch (x) { case "dentro de tu presupuesto" -> "precio parecido al de la propiedad por la que preguntó"; case "pasa de tu presupuesto" -> "cuesta más que la propiedad por la que preguntó"; case "cuesta menos del mínimo" -> "cuesta bastante menos que la propiedad por la que preguntó"; default -> x; }).toList();
    }
    private static int pendientes(List<Coincidencia> xs) { return (int) xs.stream().filter(x -> x.estado.equals("POR_REVISAR") && !x.vigencia.equals("ANTIGUA")).count(); }
    private static <T> List<T> corta(List<T> xs, int n) { return xs.subList(0, Math.min(n, xs.size())); }
    private String vigencia(Busca b) { Duration d = Duration.between(b.cuando, reloj.ahora()); return d.compareTo(RECIENTE) <= 0 ? "RECIENTE" : d.compareTo(ANTIGUA) <= 0 ? "POR_CONFIRMAR" : "ANTIGUA"; }
    private static String huella(Busca b, Propiedad p) { Filtros f = b.f; return Stream.of(p.precio.stripTrailingZeros().toPlainString(), p.moneda, f.operacion, f.tipo, f.zona, n(f.min), n(f.max), f.moneda, f.recamaras, n(f.banos), f.cajones, f.caracteristicas, f.deseables).map(String::valueOf).collect(Collectors.joining("|")); }
    private static String n(Number x) { return x == null ? null : new BigDecimal(x.toString()).stripTrailingZeros().toPlainString(); }

    private Map<Long, Revision> revisiones(String por, long id, String otro) {
        Map<Long, Revision> m = new HashMap<>(); jdbc.query("select " + otro + ", estado, huella, quien, en from coincidencia where " + por + " = ?", r -> { m.put(r.getLong(1), new Revision(r.getString(2), r.getString(3), r.getString(4), r.getTimestamp(5).toInstant())); }, id); return m;
    }
    /** Quien busca comprar o rentar y sigue abierto. La fecha es la de la última vez que dijo qué quiere, no la del último movimiento. */
    private List<Busca> buscan(List<Casa> casas, boolean prueba, Long lead, Long asesor) {
        Map<Long, Propiedad> por = casas.stream().collect(Collectors.toMap(c -> c.p().id, Casa::p)); Map<String, Map.Entry<JsonNode, Instant>> perfiles = new HashMap<>();
        if (!prueba) jdbc.query("select right(regexp_replace(telefono, '\\D', '', 'g'), 10), perfil::text, creado_en from piloto_caso where not simulado order by id", r -> { perfiles.put(r.getString(1), Map.entry(json.readTree(r.getString(2)), r.getTimestamp(3).toInstant())); });
        return jdbc.query("""
            select l.id, l.tipo, l.zona, l.presupuesto, l.pregunta, l.necesidades, l.propiedad_id, l.asesor_id, l.llego_en, k.nombre, right(regexp_replace(coalesce(k.telefono, ''), '\\D', '', 'g'), 10), a.nombre, e.en
            from lead l join cliente k on k.id = l.cliente_id left join asesor a on a.id = l.asesor_id left join (select lead_id, max(en) en from lead_evento where tipo in ('DATOS', 'CALIFICADO') and (cast(? as bigint) is null or lead_id = ?) group by 1) e on e.lead_id = l.id
            where k.prueba = ? and not l.colega and not k.baja and l.etapa not in ('GANADO','PERDIDO','OTRO') and l.tipo not in ('VENDEDOR','ARRENDADOR') and (cast(? as bigint) is null or l.id = ?) and (cast(? as bigint) is null or l.asesor_id = ?)""", (r, i) -> {
            Instant llego = r.getTimestamp(9).toInstant(), dijo = r.getTimestamp(13) == null ? llego : r.getTimestamp(13).toInstant(); Long interes = r.getObject(7) == null ? null : r.getLong(7);
            return busca(r.getLong(1), r.getString(2), r.getString(3), r.getBigDecimal(4), r.getString(5), r.getString(6), interes == null ? null : por.get(interes), (Long) r.getObject(8), r.getString(10), r.getString(12), dijo, perfiles.get(r.getString(11)));
        }, lead, lead, prueba, lead, lead, asesor, asesor);
    }
    private static Busca busca(long id, String tipo, String zona, BigDecimal presupuesto, String pregunta, String necesidades, Propiedad interes, Long asesor, String cliente, String asesora, Instant dijo, Map.Entry<JsonNode, Instant> piloto) {
        Filtros f = necesidades == null || necesidades.isBlank() ? new Filtros() : Buscador.leer(necesidades, null), q = pregunta == null || pregunta.isBlank() ? new Filtros() : Buscador.leer(pregunta, null);
        if (f.tipo == null) f.tipo = q.tipo; if (f.zona == null) f.zona = q.zona; if (f.operacion == null) f.operacion = q.operacion; if (f.max == null && f.min == null) { f.max = q.max; f.min = q.min; f.moneda = q.moneda; f.flexible = q.flexible; } f.orden = null; f.texto = null; f.exclusiva = null;
        if (piloto != null) { perfil(f, piloto.getKey()); if (piloto.getValue().isAfter(dijo)) dijo = piloto.getValue(); }
        if (zona != null && !zona.isBlank()) f.zona = zona.strip(); if (presupuesto != null && presupuesto.signum() > 0) { if (f.max == null || f.max.compareTo(presupuesto) != 0) f.moneda = null; f.max = presupuesto; f.min = null; }
        if (tipo.equals("COMPRADOR") || tipo.equals("INVERSIONISTA")) f.operacion = "VENTA"; else if (tipo.equals("ARRENDATARIO")) f.operacion = "RENTA"; else if (f.operacion == null && interes != null) f.operacion = interes.operacion;
        List<String> falta = new ArrayList<>(); if (f.operacion == null) falta.add("si busca comprar o rentar"); if (f.max == null) falta.add("su presupuesto"); if (f.zona == null) falta.add("la zona"); if (f.tipo == null) falta.add("qué tipo de propiedad"); if (f.recamaras == null && !"TERRENO".equals(com.jlprime.api.bot.Busqueda.familia(f.tipo == null ? "" : f.tipo))) falta.add("cuántas recámaras");
        // Lo que no ha dicho se supone por la propiedad que le interesó, y así se avisa.
        boolean supuesto = false; if (interes != null && interes.operacion.equals(f.operacion)) { if (f.tipo == null) f.tipo = interes.tipo; if (f.zona == null) f.zona = municipio(interes); if (f.max == null && f.min == null) { supuesto = true; f.moneda = interes.moneda; f.min = interes.precio.multiply(new BigDecimal("0.8")); f.max = interes.precio.multiply(new BigDecimal("1.2")); } }
        return new Busca(id, cliente, asesor, asesora, interes == null ? null : interes.id, f, supuesto, falta, dijo);
    }
    private static String municipio(Propiedad p) { String[] xs = p.zona.replaceAll("(?i),\\s*(morelos|m[eé]xico)\\s*$", "").split(","); return xs[xs.length - 1].strip(); }
    private static void perfil(Filtros f, JsonNode p) {
        if (p.path("operacion").isString()) f.operacion = p.path("operacion").asString(); if (p.path("tipo_inmueble").isString()) f.tipo = p.path("tipo_inmueble").asString(); if (p.path("zonas").isArray() && !p.path("zonas").isEmpty()) f.zona = p.path("zonas").valueStream().map(x -> x.asString("")).collect(Collectors.joining(" o "));
        if (p.path("presupuesto").isNumber()) { f.max = p.path("presupuesto").decimalValue(); f.min = null; f.moneda = "USD".equals(p.path("moneda").asString("")) ? "USD" : null; f.flexible = p.path("acepta_exceder").asBoolean(false); }
        if (p.path("recamaras").isNumber()) f.recamaras = p.path("recamaras").asInt(); if (p.path("banos").isNumber()) f.banos = p.path("banos").asInt(); if (p.path("estacionamientos").isNumber()) f.cajones = p.path("estacionamientos").asInt();
        p.path("indispensables").forEach(x -> { if (!f.caracteristicas.contains(x.asString(""))) f.caracteristicas.add(x.asString("")); }); p.path("deseables").forEach(x -> { if (!f.deseables.contains(x.asString(""))) f.deseables.add(x.asString("")); });
    }
}
