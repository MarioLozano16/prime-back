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
    private static final Set<String> SI_NO = Set.of("sombra", "prioritario", "pausa", "emergencia", "reparto_nuevo", "fuente_leads");
    /** Los únicos modos en los que el robot puede cambiar algo en 21Online. */
    static final Set<String> ESCRIBE = Set.of("APROBACION", "AUTOMATICO");
    private final JdbcTemplate jdbc; private final Reloj reloj; private final boolean ejecucion, paro;
    public Control(JdbcTemplate jdbc, Reloj reloj, @Value("${jlprime.asignacion.ejecucion:false}") boolean ejecucion, @Value("${jlprime.asignacion.paro:false}") boolean paro) { this.jdbc = jdbc; this.reloj = reloj; this.ejecucion = ejecucion; this.paro = paro; }

    public String valor(String clave) { return jdbc.queryForObject("select valor from asignacion_control where clave = ?", String.class, clave); }
    public int numero(String clave) { return Integer.parseInt(valor(clave)); }
    public boolean detenido() { return paro || valor("emergencia").equals("si"); }
    public boolean activo(String clave) { return !detenido() && valor(clave).equals("si") && !(clave.equals("fuente_leads") && observando()); }
    /** Hacen falta las tres cosas: permiso en el servidor, un modo que escriba y que no esté en pausa ni detenido. */
    public boolean ejecuta() { return ejecucion && !detenido() && !activo("pausa") && ESCRIBE.contains(valor("modo")); }
    boolean servidor() { return ejecucion; }
    /** Hay una supervisión de 14 días en curso. Para que el robot corrija mientras tanto hace falta decirlo expresamente: ver Robot.cambiar. */
    public boolean observando() { return jdbc.queryForObject("select exists(select 1 from supervision_campana where estado = 'ACTIVA')", Boolean.class); }
    /** Si en ese momento 21Online ya repartía como recomendó su soporte. Lo anota una persona: la API no dice cómo está configurado. */
    public boolean repartoNuevo(Instant en) {
        return "si".equals(jdbc.queryForObject("select coalesce((select despues from asignacion_cambio where clave = 'reparto_nuevo' and en <= ? order by id desc limit 1), (select antes from asignacion_cambio where clave = 'reparto_nuevo' order by id limit 1), (select valor from asignacion_control where clave = 'reparto_nuevo'))", String.class, Timestamp.from(en)));
    }
    public Optional<Instant> desde() { String v = valor("sombra_desde"); return v.equals("-") ? Optional.empty() : Optional.of(Instant.parse(v)); }
    public int leidoEsteMes() { return jdbc.queryForObject("select coalesce(sum(lecturas), 0) from c21_consumo where dia >= ?", Integer.class, java.sql.Date.valueOf(reloj.mx().toLocalDate().withDayOfMonth(1))); }
    /** El carril rápido se detiene solo al 80 %, para que la lectura normal nunca se quede sin cupo. */
    public boolean hayCupo() { return leidoEsteMes() * 5L < numero("api_mes") * 4L; }

    /** Para qué más sirve el permiso escrito: cada operación se autoriza por su nombre. */
    boolean autoriza(String operacion) { return !valor("autorizacion").equals("-") && List.of(valor("operaciones").split(",")).contains(operacion); }
    @Transactional public void operaciones(Set<String> son, String motivo, String quien) {
        if (!son.isEmpty() && valor("autorizacion").equals("-")) throw new IllegalArgumentException("Primero registren la autorización escrita de 21Online");
        anota("operaciones", valor("operaciones"), son.isEmpty() ? "-" : String.join(",", new TreeSet<>(son)), motivo, quien);
    }

    @Transactional public void cambiar(String clave, String valor, String motivo, String quien) {
        boolean ok = SI_NO.contains(clave) ? valor.matches("si|no") : List.of("caducidad_minutos", "api_mes").contains(clave) && valor.matches("[1-9]\\d{0,6}"); if (!ok) throw new IllegalArgumentException("Ese cambio no se puede hacer");
        if (clave.equals("fuente_leads") && valor.equals("si") && observando()) throw new IllegalArgumentException("La supervisión de 14 días está en curso y solo observa: esto no se puede encender hasta que termine");
        String antes = valor(clave); if (antes.equals(valor)) return; anota(clave, antes, valor, motivo, quien);
        if (clave.equals("emergencia") && valor.equals("si") && ESCRIBE.contains(valor("modo"))) anota("modo", valor("modo"), "SUPERVISION", motivo, quien);      // quitar el paro no vuelve a encender el robot
        if (clave.equals("sombra") && valor.equals("no") != valor("modo").equals("DESACTIVADO")) anota("modo", valor("modo"), valor.equals("no") ? "DESACTIVADO" : "SUPERVISION", motivo, quien);
        if (clave.equals("sombra") && valor.equals("si")) anota("sombra_desde", valor("sombra_desde"), reloj.ahora().toString(), motivo, quien);       // no se juzga lo que llegó antes de encenderla
    }
    void anota(String clave, String antes, String valor, String motivo, String quien) {
        jdbc.update("update asignacion_control set valor = ? where clave = ?", valor, clave); jdbc.update("insert into asignacion_cambio(clave, antes, despues, motivo, quien, en) values (?, ?, ?, ?, ?, ?)", clave, antes, valor, motivo, quien, Timestamp.from(reloj.ahora()));
    }
    public Map<String, Object> ver() {
        var m = new LinkedHashMap<String, Object>(); m.put("valores", jdbc.queryForList("select clave, valor, nota from asignacion_control order by clave")); m.put("detenido", detenido()); m.put("observando", observando()); m.put("paroFijo", paro); m.put("ejecucionServidor", ejecucion);
        m.put("leidoEsteMes", leidoEsteMes()); m.put("cambios", jdbc.queryForList("select clave, antes, despues, motivo, quien, en from asignacion_cambio order by id desc limit 30")); return m;
    }
}
