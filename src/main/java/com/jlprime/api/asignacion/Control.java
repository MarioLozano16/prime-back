package com.jlprime.api.asignacion;

import com.jlprime.api.reparto.Reloj;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Los interruptores. Todo nace apagado; la emergencia gana siempre, y para escribir en 21Online hace falta además encenderlo en el servidor. */
@Component
public class Control {
    private static final Set<String> SI_NO = Set.of("sombra", "prioritario", "ejecucion", "emergencia", "reparto_nuevo", "fuente_leads"), ESCRIBEN = Set.of("ejecucion", "fuente_leads");
    private final JdbcTemplate jdbc; private final Reloj reloj; private final boolean ejecucion, paro;
    public Control(JdbcTemplate jdbc, Reloj reloj, @Value("${jlprime.asignacion.ejecucion:false}") boolean ejecucion, @Value("${jlprime.asignacion.paro:false}") boolean paro) { this.jdbc = jdbc; this.reloj = reloj; this.ejecucion = ejecucion; this.paro = paro; }

    public String valor(String clave) { return jdbc.queryForObject("select valor from asignacion_control where clave = ?", String.class, clave); }
    public int numero(String clave) { return Integer.parseInt(valor(clave)); }
    public boolean detenido() { return paro || valor("emergencia").equals("si"); }
    public boolean activo(String clave) { return !detenido() && valor(clave).equals("si") && (!clave.equals("ejecucion") || ejecucion) && !(ESCRIBEN.contains(clave) && observando()); }
    /** Durante la campaña solo se observa: nada que escriba en 21Online puede correr, esté como esté su interruptor. */
    public boolean observando() { return jdbc.queryForObject("select exists(select 1 from supervision_campana where estado = 'ACTIVA')", Boolean.class); }
    /** Si en ese momento 21Online ya repartía como recomendó su soporte. Lo anota una persona: la API no dice cómo está configurado. */
    public boolean repartoNuevo(Instant en) {
        return "si".equals(jdbc.queryForObject("select coalesce((select despues from asignacion_cambio where clave = 'reparto_nuevo' and en <= ? order by id desc limit 1), (select antes from asignacion_cambio where clave = 'reparto_nuevo' order by id limit 1), (select valor from asignacion_control where clave = 'reparto_nuevo'))", String.class, Timestamp.from(en)));
    }
    public Optional<Instant> desde() { String v = valor("sombra_desde"); return v.equals("-") ? Optional.empty() : Optional.of(Instant.parse(v)); }
    public int leidoEsteMes() { return jdbc.queryForObject("select coalesce(sum(lecturas), 0) from c21_consumo where dia >= ?", Integer.class, java.sql.Date.valueOf(reloj.mx().toLocalDate().withDayOfMonth(1))); }
    /** El carril rápido se detiene solo al 80 %, para que la lectura normal nunca se quede sin cupo. */
    public boolean hayCupo() { return leidoEsteMes() * 5L < numero("api_mes") * 4L; }

    @Transactional public void cambiar(String clave, String valor, String motivo, String quien) {
        boolean ok = SI_NO.contains(clave) ? valor.matches("si|no") : List.of("caducidad_minutos", "api_mes").contains(clave) && valor.matches("[1-9]\\d{0,6}"); if (!ok) throw new IllegalArgumentException("Ese cambio no se puede hacer");
        if (clave.equals("ejecucion") && valor.equals("si") && !ejecucion) throw new IllegalArgumentException("La asignación en 21Online está apagada en el servidor: hoy no hay una conexión autorizada para hacerla");
        if (ESCRIBEN.contains(clave) && valor.equals("si") && observando()) throw new IllegalArgumentException("La supervisión de 14 días está en curso y solo observa: esto no se puede encender hasta que termine");
        String antes = valor(clave); if (antes.equals(valor)) return; anota(clave, antes, valor, motivo, quien);
        if (clave.equals("sombra") && valor.equals("si")) anota("sombra_desde", valor("sombra_desde"), reloj.ahora().toString(), motivo, quien);       // no se juzga lo que llegó antes de encenderla
    }
    private void anota(String clave, String antes, String valor, String motivo, String quien) {
        jdbc.update("update asignacion_control set valor = ? where clave = ?", valor, clave); jdbc.update("insert into asignacion_cambio(clave, antes, despues, motivo, quien, en) values (?, ?, ?, ?, ?, ?)", clave, antes, valor, motivo, quien, Timestamp.from(reloj.ahora()));
    }
    public Map<String, Object> ver() {
        var m = new LinkedHashMap<String, Object>(); m.put("valores", jdbc.queryForList("select clave, valor, nota from asignacion_control order by clave")); m.put("detenido", detenido()); m.put("observando", observando()); m.put("paroFijo", paro); m.put("ejecucionServidor", ejecucion);
        m.put("leidoEsteMes", leidoEsteMes()); m.put("cambios", jdbc.queryForList("select clave, antes, despues, motivo, quien, en from asignacion_cambio order by id desc limit 30")); return m;
    }
}
