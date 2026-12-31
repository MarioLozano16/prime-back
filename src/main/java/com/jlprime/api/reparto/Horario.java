package com.jlprime.api.reparto;

import java.time.*;

/** Horarios de la oficina. Solo reglas, sin red ni base de datos. */
public final class Horario {
    public static final ZoneId ZONA = ZoneId.of("America/Mexico_City");
    public static final LocalTime ABRE = LocalTime.of(9, 0), RELOJ_NOCHE = LocalTime.of(9, 10), CIERRA = LocalTime.of(20, 0), FIN_GUARDIA = LocalTime.of(17, 45);
    private Horario() { }

    /** 25 de diciembre y 1 de enero descansan las personas; el bot atiende siempre. */
    public static boolean cerrado(LocalDate d) {
        return d.getMonthValue() == 12 && d.getDayOfMonth() == 25 || d.getDayOfYear() == 1;
    }
    /** 24 y 31 de diciembre se trabaja hasta las 15:00. */
    public static LocalTime cierre(LocalDate d) {
        return d.getMonthValue() == 12 && (d.getDayOfMonth() == 24 || d.getDayOfMonth() == 31) ? LocalTime.of(15, 0) : CIERRA;
    }
    /** El domingo la guardia cubre hasta que cierra: ese día nadie más de la oficina asigna. */
    public static LocalTime finGuardia(LocalDate d) { LocalTime c = cierre(d); return d.getDayOfWeek() == DayOfWeek.SUNDAY || c.isBefore(FIN_GUARDIA) ? c : FIN_GUARDIA; }
    public static boolean abierto(ZonedDateTime t) {
        return !cerrado(t.toLocalDate()) && !t.toLocalTime().isBefore(ABRE) && t.toLocalTime().isBefore(cierre(t.toLocalDate()));
    }
    public static boolean guardias(ZonedDateTime t) { return abierto(t) && t.toLocalTime().isBefore(finGuardia(t.toLocalDate())); }
    /** La oficina asigna a mano de lunes a sábado. */
    public static boolean oficina(ZonedDateTime t) { return guardias(t) && t.getDayOfWeek() != DayOfWeek.SUNDAY; }

    /** Ya terminó la guardia y la oficina sigue abierta. */
    public static boolean tarde(ZonedDateTime t) { return abierto(t) && !guardias(t) && t.getDayOfWeek() != DayOfWeek.SUNDAY; }
    /** Un turno que no toca el horario de guardia nunca recibe a nadie. */
    public static boolean cuenta(LocalDate d, LocalTime inicio, LocalTime fin) { return !cerrado(d) && inicio.isBefore(finGuardia(d)) && fin.isAfter(ABRE); }

    /** La próxima vez que hay personas: hoy si aún no abre; si no, el siguiente día que se trabaja. */
    public static ZonedDateTime abre(ZonedDateTime t) {
        LocalDate d = t.toLocalTime().isBefore(ABRE) ? t.toLocalDate() : t.toLocalDate().plusDays(1);
        while (cerrado(d)) d = d.plusDays(1);
        return d.atTime(ABRE).atZone(ZONA);
    }
    public static String cuandoAbre(ZonedDateTime t) { return abre(t).format(java.time.format.DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'a las' H:mm", java.util.Locale.of("es", "MX"))); }
    /** Cuánto calla el bot después de que escribe una persona. Con la oficina cerrada, una hora: nadie más va a contestar. */
    public static Duration calla(ZonedDateTime t) { return abierto(t) ? Duration.ofHours(24) : Duration.ofHours(1); }

    /** Desde cuándo corre un plazo: lo que cayó con la oficina cerrada empieza a las 9:10 del siguiente día que se trabaja. */
    public static Instant reloj(Instant desde) { ZonedDateTime t = desde.atZone(ZONA); return abierto(t) ? desde : abre(t).with(RELOJ_NOCHE).toInstant(); }
    /** Minutos que corrieron con la oficina abierta: de noche los relojes se detienen. */
    public static long minutos(Instant desde, Instant hasta) {
        ZonedDateTime a = desde.atZone(ZONA), b = hasta.atZone(ZONA);
        Duration total = Duration.ZERO;
        for (LocalDate d = a.toLocalDate(); !d.isAfter(b.toLocalDate()); d = d.plusDays(1)) {
            if (cerrado(d)) continue;
            ZonedDateTime i = d.atTime(ABRE).atZone(ZONA), f = d.atTime(cierre(d)).atZone(ZONA);
            if (i.isBefore(a)) i = a;
            if (f.isAfter(b)) f = b;
            if (f.isAfter(i)) total = total.plus(Duration.between(i, f));
        }
        return total.toMinutes();
    }
}
