package com.jlprime.api.asistente;

import com.jlprime.api.c21.Cloudinary;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Los datos reales, solo con SELECT. */
@Component
public class OrigenSalvia implements Origen {
    private static final Pattern CONSTRUCCION = Pattern.compile("Construcción: ([\\d,.]*\\d) m²"), TERRENO = Pattern.compile("Terreno: ([\\d,.]*\\d) m²"), CAJONES = Pattern.compile("Estacionamientos: (\\d+)");
    private final Repos.Propiedades propiedades; private final JdbcTemplate jdbc; private final Cloudinary fotos; private final Reloj reloj;
    public OrigenSalvia(Repos.Propiedades propiedades, JdbcTemplate jdbc, Cloudinary fotos, Reloj reloj) { this.propiedades = propiedades; this.jdbc = jdbc; this.fotos = fotos; this.reloj = reloj; }
    @Override public boolean ficticio() { return false; }

    private record Extra(Boolean alberca, Boolean exclusiva, String direccion, LocalDate alta, BigDecimal construccion, BigDecimal terreno) { }
    private static final Extra NADA = new Extra(null, null, null, null, null, null);
    @Override public List<Casa> casas() { return casas(false); }
    /** Las ficticias de la demostración nunca toman datos de 21Online. */
    public List<Casa> casas(boolean prueba) {
        Map<Long, String> gente = new HashMap<>(); jdbc.query("select id, nombre from asesor where prueba = ?", rs -> { gente.put(rs.getLong(1), rs.getString(2)); }, prueba);
        Map<String, Extra> mas = new HashMap<>();
        jdbc.query("select lower(llave), datos->>'PoolPrivateYN', datos->>'ListingAgreement', datos->>'UnparsedAddress', coalesce(datos->>'OnMarketDate', datos->>'OriginalEntryTimestamp'), case when coalesce(datos->>'LivingAreaUnits', 'Square Meters') = 'Square Meters' then datos->>'LivingArea' end, case when coalesce(datos->>'LotSizeUnits', 'Square Meters') = 'Square Meters' then datos->>'LotSizeArea' end from espejo21 where tipo = 'Property' and retirado_en is null", rs -> {
            String pool = rs.getString(2), trato = rs.getString(3); mas.put(rs.getString(1), new Extra(pool == null ? null : Boolean.valueOf(pool), trato == null || trato.isBlank() ? null : trato.toLowerCase().contains("exclusiv") && !trato.toLowerCase().contains("non"), rs.getString(4), fecha(rs.getString(5)), positivo(rs.getString(6)), positivo(rs.getString(7)))); });
        return propiedades.findAll().stream().filter(p -> p.prueba == prueba).map(p -> {
            Extra e = prueba ? NADA : mas.getOrDefault(p.clave.replaceAll("--\\d+$", "").toLowerCase(), NADA); BigDecimal caj = n(CAJONES, p.caracteristicas), con = n(CONSTRUCCION, p.caracteristicas), ter = n(TERRENO, p.caracteristicas); if (con == null) con = e.construccion; if (ter == null) ter = e.terreno; if (con == null && ter == null && "TERRENO".equals(com.jlprime.api.bot.Busqueda.familia(p.tipo))) ter = p.superficieM2;
            return new Casa(p, p.captadorId == null ? null : gente.get(p.captadorId), con, ter, caj == null ? null : caj.intValue(), e.alberca, e.exclusiva, e.direccion, e.alta); }).toList();
    }
    static BigDecimal n(Pattern p, String t) { Matcher m = p.matcher(t); try { return m.find() ? new BigDecimal(m.group(1).replace(",", "")) : null; } catch (NumberFormatException e) { return null; } }
    private static BigDecimal positivo(String t) { try { return t == null || new BigDecimal(t).signum() <= 0 ? null : new BigDecimal(t); } catch (NumberFormatException e) { return null; } }
    private static LocalDate fecha(String t) { try { return t == null || t.length() < 10 ? null : LocalDate.parse(t.substring(0, 10)); } catch (java.time.format.DateTimeParseException e) { return null; } }
    @Override public List<String> fotos(Casa c, int n) { return fotos.paraEnviar(c.p().id, n); }
    @Override public List<Persona> asesores() { return jdbc.query("select id, nombre, puesto, telefono, correo, estado, recibe from asesor where not prueba order by nombre", (r, i) -> new Persona(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getBoolean(7))); }
    @Override public List<Turno> guardias(LocalDate a, LocalDate b) { return jdbc.query("select a.nombre, g.fecha, g.inicio, g.fin from guardia g join asesor a on a.id = g.asesor_id where not a.prueba and g.fecha between ? and ? order by g.fecha, a.nombre", (r, i) -> new Turno(r.getString(1), r.getObject(2, LocalDate.class), r.getObject(3, LocalTime.class), r.getObject(4, LocalTime.class)), a, b); }
    @Override public List<Turno> guardiasDe(Long asesor, LocalDate a, LocalDate b) { return jdbc.query("select a.nombre, g.fecha, g.inicio, g.fin from guardia g join asesor a on a.id = g.asesor_id where a.id = ? and g.fecha between ? and ? order by g.fecha, g.inicio", (r, i) -> new Turno(r.getString(1), r.getObject(2, LocalDate.class), r.getObject(3, LocalTime.class), r.getObject(4, LocalTime.class)), asesor, a, b); }
    @Override public String gi(Casa c) { return jdbc.queryForList("select upper(clave) from propiedad_clave where propiedad_id = ? and clave ~ '^gi-[0-9]{5,9}$' and verificada_en is not null order by en desc limit 1", String.class, c.p().id).stream().findFirst().orElse(null); }
    @Override public String whatsapp() { return jdbc.queryForList("select valor from ajuste where clave = 'whatsapp_institucional' and valor <> '-'", String.class).stream().findFirst().orElse(null); }
    /** Las de Salvia y las del calendario de 21Online de quien lo tiene conectado. */
    @Override public List<Visita> citas(Long asesor, Instant a, Instant b) {
        return jdbc.query("select * from (select c.inicio, k.nombre, p.titulo, c.lugar, c.estado, a.nombre asesor from cita c join lead l on l.id = c.lead_id join cliente k on k.id = l.cliente_id left join propiedad p on p.id = c.propiedad_id left join asesor a on a.id = c.asesor_id where not k.prueba and c.estado <> 'CANCELADA' and c.inicio between ? and ? and (cast(? as bigint) is null or c.asesor_id = ?) "
                + "union all select c.inicio, c.titulo, null, null, 'EN 21ONLINE', a.nombre from cita21 c join asesor a on a.id = c.asesor_id where not a.prueba and c.inicio between ? and ? and (cast(? as bigint) is null or c.asesor_id = ?)) x order by inicio limit 40",
                (r, i) -> new Visita(r.getTimestamp(1).toInstant(), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)), ts(a), ts(b), asesor, asesor, ts(a), ts(b), asesor, asesor);
    }
    static final String SIN_LIGA = "Tu asesor no está ligado a 21Online en Salvia, así que no puedo ver tus clientes. Pide a Dirección que lo ligue; no quiere decir que no tengas.", SIN_LECTURA = "Todavía no se leen los prospectos de 21Online: no puedo darte una cifra confiable.";
    /** El responsable que manda es el de 21Online, no el que guarda Salvia. asesor null: toda la oficina, y solo lo pide quien ya demostró ese permiso. Sin liga o sin lectura se dice; nunca se contesta cero ni «los de todos». */
    private String miembro(Long asesor) {
        if (prospectosAl() == null) throw new IllegalArgumentException(SIN_LECTURA); if (asesor == null) return null;
        return jdbc.queryForList("select externo_id from asesor where id = ? and externo_id is not null", String.class, asesor).stream().findFirst().orElseThrow(() -> new IllegalArgumentException(SIN_LIGA));
    }
    private static final String DE21 = " from espejo21 e left join lead l on l.externo_id = e.llave left join cliente k on k.id = l.cliente_id left join espejo21 m on m.tipo = 'Member' and m.llave = e.datos->>'AssignedMemberKey' where e.tipo = 'Lead' and e.retirado_en is null and (cast(? as text) is null or e.datos->>'AssignedMemberKey' = ?) ",
        ENTRO = "(e.datos->>'OriginalEntryTimestamp')::timestamptz", ABIERTO = "coalesce(e.datos->>'Stage', '') not like 'Cerrado%'";
    @Override public List<Prospecto> prospectos(Long asesor, Instant desde, int max) {
        String yo = miembro(asesor);
        return jdbc.query("select l.id, coalesce(nullif(btrim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), ''), k.nombre, 'Sin nombre'), coalesce(nullif(e.datos->>'Stage', ''), 'Nuevo'), l.tipo, l.zona, l.presupuesto, m.datos->>'MemberFullName', " + ENTRO + " entro, l.resumen" + DE21 + "and " + ABIERTO + " and (cast(? as timestamptz) is null or " + ENTRO + " >= ?) order by entro desc nulls last limit ?",
                (r, i) -> new Prospecto(r.getObject(1, Long.class), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getBigDecimal(6), r.getString(7), r.getTimestamp(8) == null ? null : r.getTimestamp(8).toInstant(), r.getString(9)), yo, yo, ts(desde), ts(desde), max);
    }
    @Override public List<Paso> historial(Long id) { return jdbc.query("select tipo || case when detalle = '' then '' else ': ' || detalle end, en, autor from lead_evento where lead_id = ? order by id desc limit 10", (r, i) -> new Paso(r.getString(1), r.getTimestamp(2).toInstant(), r.getString(3)), id); }
    @Override public Map<String, Object> cifras(Long asesor, Instant desde) {
        String yo = miembro(asesor), cerro = "coalesce(l.etapa_en, nullif(e.datos->>'ModificationTimestamp', '')::timestamptz) >= ?";
        Map<String, Object> m = new LinkedHashMap<>(jdbc.queryForMap("select count(*) filter (where " + ENTRO + " >= ?) prospectos_nuevos, count(*) filter (where " + ABIERTO + ") prospectos_abiertos, count(*) filter (where lower(e.datos->>'Stage') = 'cerrado ganado' and " + cerro + ") ganados, count(*) filter (where lower(e.datos->>'Stage') = 'cerrado perdido' and " + cerro + ") perdidos, count(*) filter (where nullif(e.datos->>'AssignedMemberKey', '') is null and " + ABIERTO + ") sin_asesor" + DE21, ts(desde), ts(desde), ts(desde), yo, yo)); if (asesor != null) m.remove("sin_asesor");
        m.putAll(jdbc.queryForMap("select count(*) citas_en_salvia, count(*) filter (where c.estado = 'CONFIRMADA') citas_confirmadas from cita c join lead l on l.id = c.lead_id join cliente k on k.id = l.cliente_id where not k.prueba and c.estado <> 'CANCELADA' and c.inicio >= ? and (cast(? as bigint) is null or c.asesor_id = ?)", ts(desde), asesor, asesor)); return m;
    }
    @Override public Instant prospectosAl() { Timestamp t = jdbc.queryForObject("select max(visto_en) from espejo21 where tipo = 'Lead'", Timestamp.class); return t == null ? null : t.toInstant(); }
    @Override public List<Movimiento> movimientos(String que, Instant desde) { return jdbc.query("select clave, que, antes, despues, en from propiedad_historia where que = ? and en >= ? order by id desc limit 100", (r, i) -> new Movimiento(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getTimestamp(5).toInstant()), que, ts(desde)); }
    @Override public Instant movimientosDesde() { Timestamp t = jdbc.queryForObject("select min(en) from propiedad_historia", Timestamp.class); return t == null ? null : t.toInstant(); }
    @Override public Instant actualizado() { Timestamp t = jdbc.queryForObject("select max(visto_en) from espejo21 where tipo = 'Property' and retirado_en is null", Timestamp.class); return t == null ? null : t.toInstant(); }
    private static Timestamp ts(Instant t) { return t == null ? null : Timestamp.from(t); }
}
