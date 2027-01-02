package com.jlprime.api.tv;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Con qué tema se ve la televisión hoy. Es solo decoración: no cambia guardias, horarios ni días cerrados (eso es de Horario).
 * Si coinciden varias celebraciones gana la de mayor prioridad; a igual prioridad, un evento de la oficina, luego la más corta, la que empezó después y, al final, el orden alfabético.
 */
@Component
public class Ambiente {
    static final String NORMAL = "normal"; private static final int CUANTOS_DIAS = 14;
    private static final String DIA = "(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])";
    /** desde y hasta: mes-día; vacíos, la fecha se calcula cada año. */
    public record Fiesta(String clave, String nombre, String desde, String hasta, int prioridad, boolean activa, String titulo, String mensaje) { }
    /** Las de fábrica. {año} es el que corre; las que cruzan de año no existen aquí a propósito: fin de año y Año Nuevo van aparte. */
    static final List<Fiesta> FIESTAS = List.of(
        new Fiesta("anio_nuevo", "Año Nuevo", "01-01", "01-04", 70, true, "¡Feliz Año Nuevo {año}!", "CENTURY 21 JL Prime les desea un excelente {año}."),
        new Fiesta("reyes", "Día de Reyes", "01-05", "01-06", 70, true, "¡Feliz Día de Reyes!", "Que cada familia encuentre el hogar que pidió."),
        new Fiesta("inicio_anio", "Inicio de año", "01-07", "01-31", 30, true, "Un año por construir", "Buen momento para poner fecha a lo que quieren lograr."),
        new Fiesta("constitucion", "Día de la Constitución", "02-05", "02-05", 60, true, "Día de la Constitución", "5 de febrero de 1917."),
        new Fiesta("san_valentin", "San Valentín", "02-10", "02-14", 60, true, "Amor y amistad", "Gracias por trabajar con el corazón."),
        new Fiesta("bandera", "Día de la Bandera", "02-24", "02-24", 60, true, "Día de la Bandera", "24 de febrero."),
        new Fiesta("mujer", "Día Internacional de la Mujer", "03-08", "03-08", 80, true, "Día Internacional de la Mujer", "Reconocemos a las mujeres que construyen esta oficina todos los días."),
        new Fiesta("expropiacion", "Expropiación Petrolera", "03-18", "03-18", 50, false, "Expropiación Petrolera", "18 de marzo de 1938."),
        new Fiesta("primavera", "Inicio de primavera", "03-20", "03-31", 40, true, "Bienvenida, primavera", "Temporada de nuevos comienzos."),
        new Fiesta("semana_santa", "Semana Santa", null, null, 60, true, "Semana Santa", "Días de paz y reflexión en familia."),
        new Fiesta("nino", "Día del Niño", "04-28", "04-30", 60, true, "¡Feliz Día del Niño!", "Por los hogares donde crecen sus sueños."),
        new Fiesta("trabajo", "Día del Trabajo", "05-01", "05-01", 60, true, "Día del Trabajo", "Gracias a quienes sacan adelante cada día."),
        new Fiesta("madres", "Día de las Madres", "05-08", "05-10", 70, true, "¡Feliz Día de las Madres!", "Gracias a quienes hacen de una casa un hogar."),
        new Fiesta("maestro", "Día del Maestro", "05-14", "05-15", 60, true, "¡Feliz Día del Maestro!", "Gracias a quienes nos enseñan cada día."),
        new Fiesta("padre", "Día del Padre", null, null, 60, true, "¡Feliz Día del Padre!", "Por quienes construyen hogar con su ejemplo."),
        new Fiesta("verano", "Verano", "07-01", "08-31", 30, true, "Verano en Morelos", "La temporada perfecta para encontrar casa con alberca."),
        new Fiesta("patrias", "Mes patrio", "09-01", "09-30", 40, true, "Mes patrio", "Orgullosos de nuestra tierra y de nuestra gente."),
        new Fiesta("independencia", "Independencia de México", "09-15", "09-16", 75, true, "¡Viva México!", "Orgullosos de nuestra tierra y de nuestra gente."),
        new Fiesta("otono", "Otoño", "10-01", "10-30", 30, true, "Temporada de otoño", "Cerremos el año con fuerza."),
        new Fiesta("halloween", "Halloween", "10-28", "10-31", 50, false, "Feliz Halloween", "Lo único que asusta es dejar pasar una buena casa."),
        new Fiesta("muertos", "Día de Muertos", "10-31", "11-02", 70, true, "Día de Muertos", "Recordar también es volver a casa."),
        new Fiesta("revolucion", "Revolución Mexicana", "11-18", "11-20", 60, true, "Revolución Mexicana", "Historia que nos inspira a seguir adelante."),
        new Fiesta("cierre_anio", "Temporada de fin de año", "11-21", "11-30", 30, true, "Cerremos fuerte el año", "Todavía hay tiempo de estrenar casa."),
        new Fiesta("posadas", "Posadas", "12-16", "12-23", 65, true, "¡Felices posadas!", "Una casa siempre tiene lugar para recibir."),
        new Fiesta("navidad", "Navidad", "12-01", "12-26", 60, true, "¡Feliz Navidad!", "CENTURY 21 JL Prime les desea felices fiestas."),
        new Fiesta("fin_de_anio", "Fin de año", "12-27", "12-31", 70, true, "Gracias por un gran {año}", "Nos vemos en el siguiente, con más metas cumplidas."));
    /** Para los eventos de la oficina y el tema fijo. */
    static final Map<String, String> OTROS = new TreeMap<>(Map.of(NORMAL, "Normal", "aniversario", "Aniversario de la oficina", "cumpleanos", "Cumpleaños", "reconocimiento", "Reconocimiento", "meta", "Meta alcanzada", "evento", "Evento especial"));
    static final Set<String> TEMAS = Stream.concat(FIESTAS.stream().map(Fiesta::clave), OTROS.keySet().stream()).collect(Collectors.toUnmodifiableSet());
    /** Qué se puede quitar de la pantalla. */
    static final List<String> PARTES = List.of("vivo", "guardias", "cierres", "captaciones", "perdidos", "mensajes");

    public record Ajuste(boolean activa, @Pattern(regexp = DIA) String desde, @Pattern(regexp = DIA) String hasta, @Min(0) @Max(100) int prioridad, @Size(max = 60) String titulo, @Size(max = 140) String mensaje) { }
    public record Evento(@NotBlank @Size(max = 60) String nombre, @NotBlank String tema, @Size(max = 140) String mensaje, @NotNull LocalDate desde, @NotNull LocalDate hasta, @Min(0) @Max(100) int prioridad, boolean activo) { }
    /** hasta: último día del tema fijo; después vuelve solo al automático. */
    public record Ajustes(@NotNull @Pattern(regexp = "AUTO|MANUAL|NORMAL") String modo, String tema, LocalDate hasta, @Size(max = 60) String titulo, @Size(max = 140) String mensaje, @NotNull @Pattern(regexp = "SIN|SUTIL|MEDIA|ALTA") String intensidad, boolean animaciones,
        @NotNull @Size(max = 12) List<@NotBlank @Size(max = 140) String> mensajes, @NotNull Set<String> oculta, @NotNull Map<String, @Valid @NotNull Ajuste> fiestas, @NotNull @Size(max = 60) List<@Valid @NotNull Evento> eventos) { }
    static final Ajustes DE_FABRICA = new Ajustes("AUTO", null, null, null, null, "MEDIA", true, List.of(), Set.of(), Map.of(), List.of());

    public record Proximo(String nombre, LocalDate desde) { }
    /** Lo que dibuja la televisión. hasta: último día de este tema. */
    public record Hoy(String tema, String titulo, String mensaje, LocalDate hasta, String intensidad, boolean animaciones, List<String> mensajes, Set<String> oculta, List<Proximo> proximos) { }
    private record Candidata(String clave, String tema, String titulo, String mensaje, LocalDate desde, LocalDate hasta, int prioridad, boolean evento) { }

    private final JdbcTemplate jdbc; private final Datos d; private final ObjectMapper json;
    public Ambiente(JdbcTemplate jdbc, Datos d, ObjectMapper json) { this.jdbc = jdbc; this.d = d; this.json = json; }

    public Hoy hoy() { return para(ajustes(), d.reloj.mx().toLocalDate()); }
    Ajustes ajustes() { String t = jdbc.queryForObject("select datos::text from tv_ambiente", String.class); return t == null ? DE_FABRICA : json.readValue(t, Ajustes.class); }

    public Map<String, Object> ver() {
        LocalDate hoy = d.reloj.mx().toLocalDate(); Ajustes a = ajustes(); var m = new LinkedHashMap<String, Object>(jdbc.queryForMap("select version, quien, en from tv_ambiente"));
        m.put("dia", hoy); m.put("ajustes", a); m.put("hoy", para(a, hoy)); m.put("temas", OTROS); m.put("partes", PARTES);
        m.put("fiestas", FIESTAS.stream().map(f -> { var x = new LinkedHashMap<String, Object>(); x.put("clave", f.clave); x.put("nombre", f.nombre); x.put("movil", f.desde == null); x.put("fabrica", new Ajuste(f.activa, f.desde, f.hasta, f.prioridad, con(f.titulo, hoy), con(f.mensaje, hoy))); var r = f.desde == null ? movil(f.clave, hoy.getYear()) : null; x.put("esteAnio", r); return x; }).toList());
        return m;
    }
    @Transactional public Map<String, Object> guardar(Usuario u, int version, Ajustes a) {
        if (a.modo.equals("MANUAL") && !TEMAS.contains(String.valueOf(a.tema))) throw new IllegalArgumentException("Elijan qué tema queda fijo");
        if (!FIESTAS.stream().map(Fiesta::clave).collect(Collectors.toSet()).containsAll(a.fiestas.keySet()) || !PARTES.containsAll(a.oculta)) throw new IllegalArgumentException("Hay una festividad o un indicador que no existe");
        a.fiestas.forEach((k, f) -> { if ((f.desde == null) != (f.hasta == null)) throw new IllegalArgumentException("A una festividad le falta su fecha de inicio o de fin"); });
        for (Evento e : a.eventos) { if (!TEMAS.contains(e.tema)) throw new IllegalArgumentException("El tema de «" + e.nombre + "» no existe"); if (e.hasta.isBefore(e.desde)) throw new IllegalArgumentException("«" + e.nombre + "» termina antes de empezar"); }
        if (jdbc.update("update tv_ambiente set datos = ?::jsonb, version = version + 1, quien = ?, en = ? where version = ?", json.writeValueAsString(a), u.nombre, Timestamp.from(d.reloj.ahora()), version) == 0) throw new IllegalStateException("Alguien más cambió la ambientación. Vuelvan a abrirla para no perder sus cambios");
        d.auditar(u, "TV_AMBIENTE", "televisiones", a.modo + (a.modo.equals("MANUAL") ? " · " + a.tema : "") + " · " + a.intensidad.toLowerCase(Locale.ROOT) + " · " + a.eventos.size() + " eventos"); return ver();
    }

    public record Dia(LocalDate dia, String tema, String titulo, String mensaje) { }
    /** Cómo se vería cada día del año con lo que está guardado. Un tema fijo sin último día taparía el año entero: aquí se enseña lo programado. */
    public List<Dia> anio(int anio) {
        Ajustes a = ajustes(), b = a.modo.equals("MANUAL") ? new Ajustes("AUTO", null, null, null, null, a.intensidad, a.animaciones, a.mensajes, a.oculta, a.fiestas, a.eventos) : a;
        return LocalDate.of(anio, 1, 1).datesUntil(LocalDate.of(anio + 1, 1, 1)).map(x -> { Hoy h = para(b, x); return new Dia(x, h.tema, h.titulo, h.mensaje); }).toList();
    }

    static Hoy para(Ajustes a, LocalDate hoy) {
        List<Candidata> son = a.modo.equals("NORMAL") ? List.of() : candidatas(a, hoy).stream().filter(c -> !hoy.isBefore(c.desde) && !hoy.isAfter(c.hasta)).toList(); Candidata c = null;
        if (a.modo.equals("MANUAL") && (a.hasta == null || !hoy.isAfter(a.hasta))) {
            var f = FIESTAS.stream().filter(x -> x.clave.equals(a.tema)).findFirst(); c = new Candidata("", a.tema, o(a.titulo, f.map(Fiesta::titulo).orElse(null)), o(a.mensaje, f.map(Fiesta::mensaje).orElse(null)), hoy, a.hasta, 0, true);
        } else if (!son.isEmpty()) c = son.stream().min(Comparator.comparingInt((Candidata x) -> -x.prioridad).thenComparing(x -> !x.evento).thenComparing(x -> ChronoUnit.DAYS.between(x.desde, x.hasta)).thenComparing(Candidata::desde, Comparator.reverseOrder()).thenComparing(Candidata::clave)).orElseThrow();
        List<Proximo> proximos = a.eventos.stream().filter(e -> e.activo && e.desde.isAfter(hoy) && !e.desde.isAfter(hoy.plusDays(CUANTOS_DIAS))).sorted(Comparator.comparing(Evento::desde).thenComparing(Evento::nombre)).map(e -> new Proximo(e.nombre, e.desde)).limit(5).toList();
        return new Hoy(c == null ? NORMAL : c.tema, c == null ? null : con(c.titulo, hoy), c == null ? null : con(c.mensaje, hoy), c == null ? null : c.hasta, a.intensidad, a.animaciones, a.mensajes, new TreeSet<>(a.oculta), proximos);
    }
    private static List<Candidata> candidatas(Ajustes a, LocalDate hoy) {
        var son = new ArrayList<Candidata>();
        for (Fiesta f : FIESTAS) {
            Ajuste x = a.fiestas.get(f.clave); if (x == null ? !f.activa : !x.activa) continue; String desde = x == null || x.desde == null ? f.desde : x.desde, hasta = x == null || x.hasta == null ? f.hasta : x.hasta; int p = x == null ? f.prioridad : x.prioridad;
            // Un periodo que cruza de año empezó el año pasado o termina el siguiente.
            for (int y = hoy.getYear() - 1; y <= hoy.getYear(); y++) { LocalDate[] r = desde == null ? movil(f.clave, y) : new LocalDate[]{dia(y, desde), dia(hasta.compareTo(desde) < 0 ? y + 1 : y, hasta)}; son.add(new Candidata(f.clave, f.clave, x == null ? f.titulo : o(x.titulo, f.titulo), x == null ? f.mensaje : o(x.mensaje, f.mensaje), r[0], r[1], p, false)); }
        }
        for (Evento e : a.eventos) if (e.activo) son.add(new Candidata(e.nombre, e.tema, e.nombre, e.mensaje, e.desde, e.hasta, e.prioridad, true));
        return son;
    }
    /** 29 de febrero en un año que no lo tiene: el 28. */
    private static LocalDate dia(int anio, String mesDia) { int m = Integer.parseInt(mesDia.substring(0, 2)), x = Integer.parseInt(mesDia.substring(3)); return LocalDate.of(anio, m, Math.min(x, YearMonth.of(anio, m).lengthOfMonth())); }
    /** Semana Santa: de Domingo de Ramos a Domingo de Pascua. Día del Padre: el tercer domingo de junio, desde el viernes. */
    static LocalDate[] movil(String clave, int anio) {
        if (clave.equals("semana_santa")) { LocalDate p = pascua(anio); return new LocalDate[]{p.minusDays(7), p}; }
        LocalDate p = LocalDate.of(anio, 6, 1).with(TemporalAdjusters.dayOfWeekInMonth(3, DayOfWeek.SUNDAY)); return new LocalDate[]{p.minusDays(2), p};
    }
    /** Calendario gregoriano, método de Meeus/Jones/Butcher. */
    static LocalDate pascua(int y) {
        int a = y % 19, b = y / 100, c = y % 100, h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30, l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7, m = (a + 11 * h + 22 * l) / 451, n = h + l - 7 * m + 114;
        return LocalDate.of(y, n / 31, n % 31 + 1);
    }
    private static String con(String t, LocalDate hoy) { return t == null ? null : t.replace("{año}", "" + hoy.getYear()); }
    private static String o(String suyo, String fabrica) { return suyo == null || suyo.isBlank() ? fabrica : suyo.strip(); }
}
