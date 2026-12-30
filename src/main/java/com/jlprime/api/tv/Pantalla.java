package com.jlprime.api.tv;

import com.jlprime.api.asignacion.Control;
import com.jlprime.api.c21.*;
import com.jlprime.api.reparto.*;
import com.jlprime.api.web.Prospectos21;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * La pantalla de la oficina. Todo sale de la copia de la API oficial de 21Online (espejo21): abrir más televisiones no hace más consultas allá.
 * A la televisión solo llega lo que se dibuja: nombres abreviados y nunca teléfonos, correos ni montos.
 */
@Component
public class Pantalla {
    private static final int POR_ETAPA = 20, RECIENTES = 10, AVISOS = 5; static final Duration VIGENTE = Duration.ofMinutes(10), MIRANDO = Duration.ofMinutes(2);
    private static final Map<String, String> IDS = Map.of("NUEVO", "nuevo", "CONTACTADO", "contactado", "CALIFICADO", "calificado", "VISITA", "visita", "PROPUESTA", "propuesta", "NEGOCIACION", "negociacion", "GANADO", "cerrado_ganado", "PERDIDO", "cerrado_perdido");
    private static final List<String> TODAS = List.of("nuevo", "contactado", "calificado", "visita", "propuesta", "negociacion", "cerrado_ganado", "cerrado_perdido", "otro");
    private static final Pattern PRIVADO = Pattern.compile("@|(?:\\d[\\s().-]*){6,}");
    private static final String MX = "at time zone 'America/Mexico_City'", ENTRO = fecha("l.datos->>'OriginalEntryTimestamp'"), GANO = "translate(lower(trim(c.despues)), 'áéíóú', 'aeiou') = 'cerrado ganado'";
    /** Cada prospecto con su asesora real, su propiedad y la última vez que se le vio cambiar de etapa. */
    private static final String CON = " from espejo21 l left join espejo21 m on m.tipo = 'Member' and m.llave = l.datos->>'AssignedMemberKey' left join espejo21 p on p.tipo = 'Property' and p.llave = l.datos->>'InterestListingKey' left join lateral (select max(c.visto_en) en from espejo21_cambio c where c.tipo = 'Lead' and c.llave = l.llave and c.campo = 'ETAPA') c on true where l.tipo = 'Lead' and l.retirado_en is null",
        QUE = "l.llave, l.datos->>'Stage' etapa, l.datos->>'FirstName' nombre, l.datos->>'LastName' apellido, l.datos->>'ContactMedium' medio, l.datos->>'AssignedMemberKey' quien, m.datos->>'MemberFullName' asesora, p.datos->>'OperationType' operacion, p.datos->>'PropertySubType' subtipo, coalesce(nullif(p.datos->>'SubdivisionName', ''), p.datos->>'City') zona, " + ENTRO + " entro, l.visto_desde, c.en movio";

    public record Prospecto(String id, String nombre, String origen, String asesor, String operacion, String zona, Instant entrada) { }
    public record Resultado(String titulo, String asesor) { }
    public record Cierres(List<Resultado> recientes) { }
    public record Captaciones(long total, List<Resultado> recientes) { }
    public record Datos(Map<String, Long> conteos, Map<String, List<Prospecto>> prospectos, Cierres cierres, Captaciones captaciones) { }
    /** Algo que acaba de pasar. id no cambia aunque se reinicie el servidor o se vuelva a leer todo: la pantalla lo anuncia una vez. */
    public record Aviso(String id, String tipo, Instant en, Prospecto prospecto, Resultado cierre) { }
    /** datos vacío: la pantalla ya tiene esa versión. al: de cuándo es la última lectura buena de 21Online. */
    public record Vista(String version, boolean enVivo, Instant al, Datos datos, List<Aviso> avisos) { }
    private record Armada(String version, Instant bien, Datos datos, List<Aviso> avisos) { }
    private record Fila(String etapa, Instant orden, Prospecto p, Resultado r) { }

    private final JdbcTemplate jdbc; private final Reloj reloj; private final Espejo21 espejo; private final Control control; private final String captaciones;
    private volatile Instant vista; private String de; private Armada armada;
    public Pantalla(JdbcTemplate jdbc, Reloj reloj, Espejo21 espejo, Control control, @Value("${jlprime.tv.captaciones:mes}") String captaciones) { this.jdbc = jdbc; this.reloj = reloj; this.espejo = espejo; this.control = control; this.captaciones = captaciones; }

    public Vista ver(String conocida) {
        Instant ya = vista = reloj.ahora(); Armada a = armada();
        return new Vista(a.version, alDia(a, ya), a.bien, a.version.equals(conocida) ? null : a.datos, a.avisos.stream().filter(x -> x.en.plus(VIGENTE).isAfter(ya)).toList());
    }
    public boolean enVivo() { return alDia(armada(), reloj.ahora()); }
    private boolean alDia(Armada a, Instant ya) { return a.bien != null && a.bien.plusSeconds(2L * cada() + 60).isAfter(ya); }
    /** Una sola copia para todas las televisiones: se arma otra vez solo después de leer 21Online o al cambiar el día. bien es de los prospectos y queda vacío si la última lectura falló. */
    private synchronized Armada armada() {
        StringBuilder k = new StringBuilder(reloj.mx().toLocalDate().toString()); Instant[] bien = {null};
        jdbc.query("select tipo, bien_en, completa_en, fallas_seguidas from espejo21_estado order by tipo", r -> { k.append(r.getString(1)).append(r.getTimestamp(2)).append(r.getTimestamp(3)); if (r.getString(1).equals("Lead") && r.getInt(4) == 0) bien[0] = instante(r, "bien_en"); });
        if (!k.toString().equals(de)) { Datos d = arma(); armada = new Armada(Integer.toHexString(d.hashCode()), null, d, avisos()); de = k.toString(); }
        return new Armada(armada.version, bien[0], armada.datos, armada.avisos);
    }

    private Datos arma() {
        Map<String, Long> conteos = new LinkedHashMap<>(); TODAS.forEach(e -> conteos.put(e, 0L));
        jdbc.query("select datos->>'Stage', count(*) from espejo21 where tipo = 'Lead' and retirado_en is null group by 1", r -> { conteos.merge(etapa(r.getString(1)), r.getLong(2), Long::sum); });
        List<Fila> filas = jdbc.query("select * from (select " + QUE + ", row_number() over (partition by l.datos->>'Stage' order by greatest(" + ENTRO + ", c.en) desc nulls last, l.llave) n" + CON + ") x where n <= " + POR_ETAPA, Pantalla::fila);
        Map<String, List<Prospecto>> porEtapa = new LinkedHashMap<>(); TODAS.subList(0, 6).forEach(e -> porEtapa.put(e, de(filas, e).limit(POR_ETAPA).map(Fila::p).toList()));
        return new Datos(conteos, porEtapa, new Cierres(de(filas, "cerrado_ganado").limit(RECIENTES).map(Fila::r).toList()), captaciones());
    }
    private static java.util.stream.Stream<Fila> de(List<Fila> filas, String etapa) { return filas.stream().filter(f -> f.etapa.equals(etapa)).sorted(Comparator.comparing(Fila::orden, Comparator.nullsLast(Comparator.reverseOrder()))); }

    /**
     * Captación: propiedad de la oficina con su fecha de publicación (OnMarketDate) dentro del periodo. Si 21Online no da la fecha cuenta el día en que apareció,
     * menos en la primera carga del inventario: de esas no se sabe. Cambiar precio, fotos o estado no la vuelve nueva. jlprime.tv.captaciones: «mes» o un número de días.
     */
    private Captaciones captaciones() {
        ZonedDateTime hoy = reloj.mx(); Instant desde = (captaciones.matches("\\d{1,4}") ? hoy.toLocalDate().minusDays(Long.parseLong(captaciones)) : hoy.toLocalDate().withDayOfMonth(1)).atStartOfDay(Horario.ZONA).toInstant();
        List<Resultado> son = jdbc.query("select p.datos->>'PropertySubType' subtipo, coalesce(nullif(p.datos->>'SubdivisionName', ''), p.datos->>'City') zona, coalesce(m.datos->>'MemberFullName', p.datos->>'ListAgentFullName') asesora from (select *, coalesce(" + fecha("datos->>'OnMarketDate'") + ", case when visto_desde > (select min(visto_desde) + interval '1 hour' from espejo21 where tipo = 'Property') then visto_desde end) desde from espejo21 where tipo = 'Property' and retirado_en is null) p left join espejo21 m on m.tipo = 'Member' and m.llave = p.datos->>'ListAgentKey'"
            + " where p.desde >= ? and p.desde <= ? and p.datos->>'ListOfficeKey' in (select llave from espejo21 where tipo = 'Office' and retirado_en is null) order by p.desde desc, p.llave", (r, i) -> new Resultado(casa(r), limpio(corto(r.getString("asesora")))), Timestamp.from(desde), Timestamp.from(reloj.ahora()));
        return new Captaciones(son.size(), son.stream().limit(RECIENTES).toList());
    }

    /**
     * Lo de los últimos minutos. Prospecto nuevo: se vio por primera vez y además acaba de entrar a 21Online, así una lectura completa no anuncia viejos.
     * Cierre: la primera vez que se le vio pasar a ganado; si lo quitan y lo ponen otra vez, no se repite.
     */
    private List<Aviso> avisos() {
        Timestamp desde = Timestamp.from(reloj.ahora().minus(VIGENTE)); List<Aviso> son = new ArrayList<>();
        jdbc.query("select " + QUE + CON + " and l.visto_desde > ? and " + ENTRO + " > l.visto_desde - interval '1 hour' order by l.visto_desde desc, " + ENTRO + " desc, l.llave limit " + AVISOS, r -> { Fila f = fila(r, 0); if (!f.etapa.startsWith("cerrado")) son.add(new Aviso("L" + f.p.id, "LEAD", instante(r, "visto_desde"), f.p, null)); }, desde);
        Collections.reverse(son);
        jdbc.query("select " + QUE + CON + " and exists (select 1 from espejo21_cambio c where c.tipo = 'Lead' and c.llave = l.llave and c.campo = 'ETAPA' and " + GANO + " having min(c.visto_en) > ?) order by c.en, l.llave limit " + AVISOS, r -> { Fila f = fila(r, 0); if (f.etapa.equals("cerrado_ganado")) son.add(new Aviso("C" + f.p.id, "CIERRE", instante(r, "movio"), null, f.r)); }, desde);
        return son;
    }

    private static Fila fila(ResultSet r, int i) throws SQLException {
        String nombre = abreviado(r.getString("nombre"), r.getString("apellido")), quien = r.getString("asesora"), asesor = quien != null ? limpio(corto(quien)) : r.getString("quien") != null ? "Por confirmar" : null; Instant entro = instante(r, "entro"), movio = instante(r, "movio");
        Prospecto p = new Prospecto(r.getString("llave"), nombre, limpio(r.getString("medio")), asesor, "ForSale".equals(r.getString("operacion")) ? "Compra" : "ForLease".equals(r.getString("operacion")) ? "Renta" : null, limpio(r.getString("zona")), entro);
        return new Fila(etapa(r.getString("etapa")), entro == null || movio != null && movio.isAfter(entro) ? movio : entro, p, new Resultado(r.getString("subtipo") == null ? nombre : casa(r), asesor));
    }
    /** Lo que 21Online no diga, o diga con una palabra nueva, va a Otro: nunca a Nuevo. */
    static String etapa(String de21) { String e = de21 == null ? null : Prospectos21.etapa(de21); return e == null ? "otro" : IDS.getOrDefault(e, "otro"); }
    /** Laura Mendoza Ruiz → Laura M. La abreviatura se hace aquí: el apellido no sale del servidor. */
    static String abreviado(String nombre, String apellido) {
        String t = limpio(((nombre == null ? "" : nombre) + " " + (apellido == null ? "" : apellido)).replace("\uFFFD", "").strip()); if (t == null) return null;
        String[] p = t.split("\\s+"); return p.length == 1 ? p[0] : p[0] + " " + p[1].substring(0, p[1].offsetByCodePoints(0, 1)) + ".";
    }
    /** Hay quien escribe su teléfono o su correo donde va el nombre: eso no se manda. */
    static String limpio(String t) { return t == null || t.isBlank() || PRIVADO.matcher(t).find() ? null : t.strip(); }
    private static String corto(String t) { return t == null ? null : String.join(" ", Arrays.stream(t.strip().split("\\s+")).limit(2).toList()); }
    private static String casa(ResultSet r) throws SQLException { String tipo = Aplicador21.TIPOS.getOrDefault(Objects.toString(r.getString("subtipo"), ""), "Propiedad"), zona = limpio(r.getString("zona")); return zona == null ? tipo : tipo + " " + zona; }
    private static Instant instante(ResultSet r, String c) throws SQLException { Timestamp t = r.getTimestamp(c); return t == null ? null : t.toInstant(); }
    /** Una fecha mal escrita allá no debe apagar la pantalla. */
    private static String fecha(String c) { return "(case when " + c + " ~ '^\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])T([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d(\\.\\d+)?(Z|[+-]\\d\\d:\\d\\d)$' then (" + c + ")::timestamptz end)"; }

    /** Con una televisión encendida se pide a 21Online solo lo que cambió en los prospectos. Todas comparten esa lectura; sin televisiones no gasta nada. */
    public void vuelta() {
        Instant ya = reloj.ahora(); if (vista == null || vista.plus(MIRANDO).isBefore(ya)) return;
        // Quien aparta el turno es quien lee: ni dos copias del servidor ni otra tarea que acabe de leer lo repiten.
        if (jdbc.update("update espejo21_estado set intento_en = ? where tipo = 'Lead' and intento_en <= ?::timestamptz - make_interval(secs => ? * power(2, least(fallas_seguidas, 5)))", Timestamp.from(ya), Timestamp.from(ya), cada()) == 1) espejo.prospectos();
    }
    /** Segundos entre lecturas según el cupo que queda para el resto del mes. */
    int cada() {
        LocalDate hoy = reloj.mx().toLocalDate(); int h = reloj.mx().getHour();
        return cada(control.leidoEsteMes(), control.numero("api_mes"), hoy.lengthOfMonth() - hoy.getDayOfMonth() + 1, h >= 8 && h < 21);
    }
    /** La televisión solo toma lo que sobra hasta el 70 % del mes, dejando 700 consultas diarias para lo demás. 40 s con la oficina abierta y 3 min de noche; si no sobra, 15 min, que es el ritmo de siempre. */
    static int cada(int van, int tope, int dias, boolean oficina) { long sobra = tope * 70L / 100 - van - 700L * dias; return sobra <= 0 ? 900 : (int) Math.clamp(13 * 3600L * dias / sobra, oficina ? 40 : 180, 900); }
}
