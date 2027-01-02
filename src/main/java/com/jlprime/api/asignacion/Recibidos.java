package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.Asesor;
import com.jlprime.api.piloto.Permiso;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Cuántas personas distintas recibió de verdad alguien en un rato, por cualquier canal. Es el único contador del tope del captador y del turno de la guardia.
 * Cuenta lo que repartió Salvia, lo que 21Online confirmó a Centurionsito y lo que 21Online tiene a su nombre. La misma persona por dos lados es una. No cuentan propuestas, fallas, ensayos ni el teléfono de pruebas.
 */
@Component
public class Recibidos {
    private static final String CUENTA = "select count(distinct x.quien) from ("
        + "select coalesce(nullif(right(regexp_replace(coalesce(c.telefono, ''), '\\D', '', 'g'), 10), ''), 'lead:' || l.id) quien from lead_evento v join lead l on l.id = v.lead_id join cliente c on c.id = l.cliente_id where v.asesor_id = ? and v.tipo = 'ASIGNADO' and (not ? or v.detalle like 'CAPTADOR%') and v.en >= ? and v.en <= ? "
        + "union all select right(c.telefono, 10) from (select caso_id, asesor_id, motivo, turno_en from piloto_canalizacion union all select caso_id, asesor_id, motivo, turno_en from piloto_relevo) k join piloto_caso c on c.id = k.caso_id where k.asesor_id = ? and (not ? or k.motivo = ?) and k.turno_en >= ? and k.turno_en <= ? and not c.simulado "
        + "union all select coalesce((telefonos21(e.datos))[1], (identidades21(e.datos))[1], a.lead_key) from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key where a.entro_en >= ? and a.entro_en <= ? and (not ? or a.captador_id = ? and a.regla <> 'SU_ASESOR') and (a.actual_key = ? and a.estado <> 'CANCELADO' or a.asesor_id = ? and a.estado in ('PENDIENTE_EJECUCION','ASIGNANDO','VERIFICANDO'))"
        + ") x where x.quien <> all(?)";
    /** El motivo con que Centurionsito entrega a quien captó. */
    public static final String CAPTO = "Captó el inmueble de interés confirmado";
    private final JdbcTemplate jdbc; private final Permiso permiso;
    public Recibidos(JdbcTemplate jdbc, Permiso permiso) { this.jdbc = jdbc; this.permiso = permiso; }

    /** sin: el cliente que se está repartiendo, por teléfono, identificador o llave; no se cuenta a sí mismo. */
    public long de(Asesor a, boolean captador, Instant desde, Instant hasta, Collection<String> sin) {
        var no = new ArrayList<String>(); for (String s : sin) if (s != null) no.add(diez(s)); if (permiso.telefono() != null) no.add(diez(permiso.telefono())); Timestamp d = Timestamp.from(desde), h = Timestamp.from(hasta);
        return jdbc.queryForObject(CUENTA, Long.class, a.id, captador, d, h, a.id, captador, CAPTO, d, h, d, h, captador, a.id, a.externoId, a.id, no.toArray(String[]::new));
    }
    private static String diez(String s) { String n = s.replaceAll("[ ()+-]", ""); return n.matches("\\d{10,13}") ? n.substring(n.length() - 10) : s; }
}
