package com.jlprime.api.canal;

import com.jlprime.api.reparto.Reloj;
import java.sql.Timestamp;
import org.springframework.boot.health.contributor.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Para la vigilancia externa: dice si el sistema de verdad está atendiendo, no solo si está encendido. Solo contesta bien o mal, sin datos. */
@Component("atencion")
public class Operacion implements HealthIndicator {
    private final Whatsapp wa; private final JdbcTemplate jdbc; private final Reloj reloj;
    public Operacion(Whatsapp wa, JdbcTemplate jdbc, Reloj reloj) { this.wa = wa; this.jdbc = jdbc; this.reloj = reloj; }
    @Override public Health health() {
        Timestamp hace5 = Timestamp.from(reloj.ahora().minusSeconds(300));
        boolean atorado = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from entrada where estado = 'PENDIENTE' and clase = 'MENSAJE' and recibida_en < ?) or exists(select 1 from turno where estado = 'PENDIENTE' and creado_en < ?)", Boolean.class, hace5, hace5));
        return wa.listo() && !wa.sinLlave() && !atorado ? Health.up().build() : Health.down().build();
    }
}
