package com.jlprime.api.reparto;

import java.time.*;
import org.springframework.stereotype.Component;

/** La hora de la aplicación. En producción es siempre la real; solo las pruebas la sustituyen. */
@Component
public class Reloj {
    public Instant ahora() { return Instant.now(); }
    public final ZonedDateTime mx() { return ahora().atZone(Horario.ZONA); }
    public final Instant hoy() { return mx().toLocalDate().atStartOfDay(Horario.ZONA).toInstant(); }
}
