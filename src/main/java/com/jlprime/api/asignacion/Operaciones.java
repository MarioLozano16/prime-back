package com.jlprime.api.asignacion;

import com.jlprime.api.piloto.Destino21;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Lo que el robot hace en 21Online además de reasignar: turnos, conversaciones, etapas y citas. Mismas garantías que Ejecutor: mira antes, ordena una sola vez y comprueba después.
 * Lo que no cubre el permiso escrito queda como simulación: se anota qué haría y no se toca nada.
 */
@Component
public class Operaciones {
    public enum Tipo { REASIGNAR, TURNO, TRANSFERIR, ETAPA, CITA_CREAR, CITA_MOVER, CITA_CANCELAR }
    static final String LEER_GUARDIAS = "LEER_GUARDIAS";
    private static final List<String> ETAPAS = List.of("Nuevo", "Contactado", "Calificado", "Visita", "Propuesta", "Negociación", "Cerrado Ganado", "Cerrado Perdido", "Otro");
    private static final Duration APARTADO = Duration.ofMinutes(2), PLAZO = Duration.ofMinutes(15), CADUCA = Duration.ofHours(24), CADUCA_ASESOR = Duration.ofMinutes(30);
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Control control; private final Destino21 destino; private final Datos d; private final ObjectMapper json = new ObjectMapper();
    public Operaciones(JdbcTemplate jdbc, TransactionTemplate tx, Control control, Destino21 destino, Datos d) { this.jdbc = jdbc; this.tx = tx; this.control = control; this.destino = destino; this.d = d; }
    private record Orden(long id, Tipo tipo, String objeto, Map<String, Object> x, String estado, Instant en) { String s(String k) { return x.get(k) == null ? null : x.get(k).toString(); } Instant t(String k) { return Instant.parse(s(k)); } }

    /** Por qué no se puede hacer de verdad; null si se puede. */
    String falta(String operacion) { return destino.falta() != null ? destino.falta() : sinPermiso(operacion); }
    private String sinPermiso(String operacion) { return control.detenido() ? "Está puesto el paro de emergencia" : control.activo("pausa") ? "El robot está en pausa" : !control.ejecuta() ? "El robot no está en un modo que escriba" : !(operacion.equals("REASIGNAR") ? !control.valor("autorizacion").equals("-") : control.autoriza(operacion)) ? "El permiso escrito no cubre esta operación" : null; }

    static final String HISTORICO = "Este prospecto llegó antes de las reglas nuevas: Salvia lo conserva como está";
    private static final Set<Tipo> DEL_PROSPECTO = EnumSet.of(Tipo.REASIGNAR, Tipo.TRANSFERIR, Tipo.ETAPA);
    /** Solo si consta que entró antes del corte. El que no está en la copia lo vuelve a revisar el robot antes de tocarlo. */
    boolean antiguo(String lead) { return jdbc.queryForList("select (datos->>'OriginalEntryTimestamp')::timestamptz from espejo21 where tipo = 'Lead' and llave = ? and datos->>'OriginalEntryTimestamp' is not null", Timestamp.class, lead).stream().anyMatch(t -> d.historico(t.toInstant())); }
    private boolean movido(String lead) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from espejo21_cambio where tipo = 'Lead' and llave = ? and campo = 'RESPONSABLE' and nullif(antes, '') is not null)", Boolean.class, lead)); }
    /** Cambió de asesor: su conversación debe irse con él. Si el robot no puede pasarla, lo revisa una persona. */
    void conversacion(String lead, String de, String a) {
        var x = new LinkedHashMap<String, String>(); x.put("de", de == null ? "" : de); x.put("a", a); if (antiguo(lead)) return;
        if (pedir(Tipo.TRANSFERIR, lead, x, Robot.QUIEN).equals("SIMULADA")) d.aviso("ROBOT_SIN_HACER", "Un prospecto ya cambió de asesor en el Pipeline y el robot no tiene permiso de pasar su conversación. Revisen en Omnicanal que la tenga quien ahora lo atiende");
    }
    /** Al volver a cargar un mes: lo pendiente que ya no coincide con el calendario no se captura. */
    void sueltaTurnos(LocalDate a, LocalDate b) { jdbc.update("update robot_operacion r set estado = 'CANCELADA', detalle = 'La guardia cambió en Salvia antes de capturarla', resuelto_en = ? where tipo = 'TURNO' and estado = 'PENDIENTE' and ejecuciones = 0 and objeto between ? and ? and not exists (select 1 from guardia g join asesor s on s.id = g.asesor_id where g.fecha = r.objeto::date and s.externo_id = r.datos->>'miembro' and g.inicio = (r.datos->>'inicio')::time and g.fin = (r.datos->>'fin')::time)", ts(d.reloj.ahora()), a.toString(), b.toString()); }
    /** Repetir el pedido no lo duplica. Devuelve si quedó como SIMULADA o PENDIENTE. Si solo falta que el robot se conecte, se guarda y espera. */
    public String pedir(Tipo tipo, String objeto, Map<String, ?> datos, String quien) {
        if (objeto == null || objeto.isBlank()) throw new IllegalArgumentException("Falta decir de qué prospecto, cita o fecha se trata"); var x = new TreeMap<String, Object>(datos); String que = describe(new Orden(0, tipo, objeto, x, "", null)), falta = sinPermiso(tipo.name()), espera = destino.falta(), estado = falta == null ? "PENDIENTE" : "SIMULADA";
        if (DEL_PROSPECTO.contains(tipo) && antiguo(objeto)) throw new IllegalArgumentException(HISTORICO);
        jdbc.update("insert into robot_operacion(tipo, objeto, datos, huella, estado, detalle, quien, en) values (?, ?, ?::jsonb, ?, ?, ?, ?, ?) on conflict do nothing", tipo.name(), objeto, json.writeValueAsString(x), tipo + "|" + objeto + "|" + json.writeValueAsString(x), estado, falta == null ? espera == null ? que : que + ". Espera al robot: " + espera : que + ". No se cambió nada: " + falta, quien, ts(d.reloj.ahora())); return estado;
    }
    /**
     * A quien no contestó a tiempo se le releva. vuelta distingue un relevo de otro del mismo prospecto: cada uno se pide una sola vez, aunque se pregunte cada minuto.
     * Lo que se simuló no se hace después, aunque ya haya permiso, y si alguien ya lo había cambiado de manos decide una persona.
     * Verdadero mientras el robot lo tenga en sus manos; si es falso, le toca a una persona. Con «Corregir con aprobación» el robot no lo pide solo.
     */
    public boolean relevar(String lead, String de, String a, String vuelta, Long entrega) {
        if (lead == null || lead.isBlank() || a == null || control.valor("modo").equals("APROBACION") || control.valor("modo").equals("DESACTIVADO") || antiguo(lead) || entrega != null && vuelta.endsWith("/0") && movido(lead)) return false; boolean puede = falta(Tipo.REASIGNAR.name()) == null;
        var x = new TreeMap<String, Object>(); x.put("de", de == null ? "" : de); x.put("a", a); x.put("vuelta", vuelta); if (entrega != null) x.put("entrega", entrega);
        if (jdbc.queryForObject("select count(*) from robot_operacion where tipo = 'REASIGNAR' and objeto = ? and datos->>'vuelta' = ? and datos->>'a' = ?", Integer.class, lead, vuelta, a) == 0) pedir(Tipo.REASIGNAR, lead, x, Robot.QUIEN);
        return puede && jdbc.queryForObject("select count(*) from robot_operacion where tipo = 'REASIGNAR' and objeto = ? and datos->>'vuelta' = ? and estado in ('PENDIENTE','EJECUTANDO','VERIFICANDO')", Integer.class, lead, vuelta) > 0;
    }
    /** Valida y dice en palabras qué se haría. */
    private String describe(Orden o) {
        try { return switch (o.tipo) {
            case TURNO -> { var t = turno(o); if (!t.inicio().isBefore(t.fin()) || Horario.cerrado(t.fecha())) throw new IllegalArgumentException("Ese turno no es válido"); yield "Capturar en 21Online la guardia del " + t.fecha() + ", " + t.inicio() + " a " + t.fin(); }
            case REASIGNAR -> { pide(o, "a"); yield "Pasar al prospecto a quien le toca"; }
            case TRANSFERIR -> { pide(o, "a"); yield "Pasar la conversación de Omnicanal a quien ya tiene al prospecto"; }
            case ETAPA -> {
                int i = ETAPAS.indexOf(o.s("a")); if (i < 0 || !ETAPAS.contains(o.s("de"))) throw new IllegalArgumentException("Esa etapa no existe en 21Online"); String e = o.s("evidencia");
                if (i >= 3 && (e == null || e.isBlank())) throw new IllegalArgumentException(o.s("a").equals("Visita") ? "La etapa Visita solo la acredita el Reporte de visita del asesor" : "Para pasar a " + o.s("a") + " hace falta el documento o motivo que lo acredita");
                yield "Pasar de " + o.s("de") + " a " + o.s("a");
            }
            case CITA_CREAR, CITA_MOVER -> { pide(o, "miembro"); if (!o.t("inicio").isBefore(o.t("fin")) || !o.t("inicio").isAfter(d.reloj.ahora())) throw new IllegalArgumentException("La hora de la cita no es válida"); yield (o.tipo == Tipo.CITA_CREAR ? "Agendar" : "Mover") + " la cita al " + o.t("inicio").atZone(Horario.ZONA).toLocalDateTime(); }
            case CITA_CANCELAR -> { pide(o, "miembro"); o.t("inicio"); yield "Cancelar la cita"; }
        }; } catch (java.time.format.DateTimeParseException | NullPointerException e) { throw new IllegalArgumentException("Faltan datos o una fecha está mal escrita"); }
    }
    private static void pide(Orden o, String k) { if (o.s(k) == null || o.s(k).isBlank()) throw new IllegalArgumentException("Falta el asesor en 21Online"); }
    static Destino21.Turno turno(Orden o) { return new Destino21.Turno(o.s("miembro"), LocalDate.parse(o.objeto), LocalTime.parse(o.s("inicio")), LocalTime.parse(o.s("fin")), true); }

    void vuelta() { for (int i = 0; i < 20 && uno(); i++) { } }
    /** Al salir de un modo que escribe: lo que no se pidió se cancela; lo que se pidió sin confirmar lo revisa una persona. */
    void suelta() { jdbc.update("update robot_operacion set estado = case when ejecuciones = 0 then 'CANCELADA' else 'ERROR' end, detalle = case when ejecuciones = 0 then 'Se detuvo antes de hacerlo' else 'Se detuvo sin confirmarlo: revísenlo en 21Online' end, resuelto_en = ? where estado in ('PENDIENTE','EJECUTANDO','VERIFICANDO') and (apartado_hasta is null or apartado_hasta <= ?)", ts(d.reloj.ahora()), ts(d.reloj.ahora())); }

    private boolean uno() {
        Instant ya = d.reloj.ahora(); var puede = Arrays.stream(Tipo.values()).map(Enum::name).filter(t -> falta(t) == null).toArray(String[]::new); if (puede.length == 0) return false;
        Orden o = tx.execute(t -> jdbc.query("update robot_operacion set estado = case when ejecuciones = 0 then 'EJECUTANDO' else 'VERIFICANDO' end, apartado_hasta = ? where id = (select id from robot_operacion where estado in ('PENDIENTE','EJECUTANDO','VERIFICANDO') and tipo = any(?) and (apartado_hasta is null or apartado_hasta <= ?) order by id limit 1 for update skip locked) returning id, tipo, objeto, datos::text, estado, en",
            (r, i) -> new Orden(r.getLong(1), Tipo.valueOf(r.getString(2)), r.getString(3), mapa(r.getString(4)), r.getString(5), r.getTimestamp(6).toInstant()), ts(ya.plus(APARTADO)), puede, ts(ya)).stream().findFirst().orElse(null));
        if (o == null) return false; boolean pedida = o.estado.equals("VERIFICANDO");
        try {
            if (cumple(o)) { fin(o, "CONFIRMADA", pedida ? "21Online lo confirma" : "En 21Online ya estaba así"); return true; }
            if (pedida) { sinConfirmar(o, ya, "Todavía no se confirma"); return true; }
            String no = viejo(o, ya) ? "Pasó demasiado tiempo: hay que volver a decidir" : impide(o); if (no != null) { fin(o, "CANCELADA", no); return true; }
        } catch (Destino21.Error e) { if (pedida) sinConfirmar(o, ya, e.getMessage()); else if (!e.reintentar || viejo(o, ya)) fin(o, "CANCELADA", "No se hizo: " + e.getMessage()); else { cambioLaPagina(e); espera(o, e.getMessage()); } return true; }
        // Se cuenta antes de pedir: si se corta a la mitad, al volver solo comprueba. resuelto_en guarda desde cuándo se espera.
        if (falta(o.tipo.name()) != null || jdbc.update("update robot_operacion set ejecuciones = 1, resuelto_en = ? where id = ? and ejecuciones = 0 and estado = 'EJECUTANDO'", ts(ya), o.id) == 0) return true;
        try { hace(o); if (cumple(o)) { fin(o, "CONFIRMADA", "21Online lo confirma"); return true; } espera(o, "Se pidió; falta que 21Online lo confirme"); }
        // Consta que no se tocó nada: se puede volver a pedir, o dejarlo si no procede.
        catch (Destino21.Error e) { if (!e.nada) espera(o, "No se sabe si 21Online lo cambió: se va a comprobar"); else if (e.reintentar) { cambioLaPagina(e); jdbc.update("update robot_operacion set ejecuciones = 0, resuelto_en = null where id = ?", o.id); espera(o, e.getMessage()); } else fin(o, "CANCELADA", "No se hizo: " + e.getMessage()); }
        catch (RuntimeException e) { espera(o, "No se sabe si 21Online lo cambió: se va a comprobar"); } return true;
    }
    /** Un turno o una cita valen hasta su fecha, aunque el robot haya estado días sin conexión. */
    private static boolean viejo(Orden o, Instant ya) { return o.tipo == Tipo.TURNO ? LocalDate.parse(o.objeto).isBefore(ya.atZone(Horario.ZONA).toLocalDate()) : o.tipo.name().startsWith("CITA") ? !o.t("inicio").isAfter(ya) : o.en.isBefore(ya.minus(o.tipo == Tipo.REASIGNAR ? CADUCA_ASESOR : CADUCA)); }
    private void sinConfirmar(Orden o, Instant ya, String detalle) { if (jdbc.queryForObject("select coalesce(resuelto_en, en) < ? from robot_operacion where id = ?", Boolean.class, ts(ya.minus(PLAZO)), o.id)) fin(o, "ERROR", "No se pudo confirmar: revísenlo en 21Online. No se vuelve a intentar"); else espera(o, detalle); }
    /** Solo esa operación espera; las demás siguen. */
    private void cambioLaPagina(Destino21.Error e) { if (e.getMessage().startsWith("21Online no mostró") || e.getMessage().startsWith("Cambió el")) d.alertaDelDia("ROBOT_PANTALLA", "La página de 21Online no se ve como la conoce el robot: " + e.getMessage() + ". Esa operación no se hizo y se vuelve a intentar"); }
    private boolean cumple(Orden o) {
        return switch (o.tipo) {
            case REASIGNAR -> o.s("a").equals(destino.responsable(o.objeto));
            case TURNO -> destino.turnos(turno(o).fecha(), turno(o).fecha()).contains(turno(o));
            case TRANSFERIR -> o.s("a").equals(destino.conversacion(o.objeto));
            case ETAPA -> o.s("a").equals(destino.etapa(o.objeto));
            case CITA_CREAR -> suyas(o).stream().anyMatch(c -> o.objeto.equals(c.prospecto()) && c.inicio().equals(o.t("inicio")));
            case CITA_MOVER -> suyas(o).stream().anyMatch(c -> o.objeto.equals(c.id()) && c.inicio().equals(o.t("inicio")));
            case CITA_CANCELAR -> suyas(o).stream().noneMatch(c -> o.objeto.equals(c.id()));
        };
    }
    /** Lo que cambió mientras tanto se respeta. */
    private String impide(Orden o) {
        if (DEL_PROSPECTO.contains(o.tipo) && antiguo(o.objeto)) return HISTORICO;
        return switch (o.tipo) {
            case REASIGNAR -> !Objects.toString(destino.responsable(o.objeto), "").equals(o.s("de")) ? "Cambió de responsable antes: se respeta" : atendido(o) ? "Una persona ya lo atiende: no se toca" : null;
            case TURNO -> destino.turnos(turno(o).fecha(), turno(o).fecha()).stream().anyMatch(t -> t.miembro().equals(o.s("miembro")) && t.inicio().isBefore(turno(o).fin()) && turno(o).inicio().isBefore(t.fin())) ? "Ya tiene otro turno a esa hora en 21Online: revisen cuál vale" : null;
            case TRANSFERIR -> { String tiene = destino.conversacion(o.objeto); yield tiene == null || tiene.equals(o.s("de")) ? null : "La conversación la atiende otra persona: no se toca"; }
            case ETAPA -> o.s("de").equals(destino.etapa(o.objeto)) ? null : "La etapa cambió antes: se respeta";
            case CITA_CREAR, CITA_MOVER -> !o.t("inicio").isAfter(d.reloj.ahora()) ? "Esa hora ya pasó" : suyas(o).stream().anyMatch(c -> !o.objeto.equals(c.id()) && c.inicio().isBefore(o.t("fin")) && c.fin().isAfter(o.t("inicio"))) ? "El asesor ya tiene algo a esa hora" : null;
            case CITA_CANCELAR -> null;
        };
    }
    /** Contestó mientras el robot esperaba su turno. */
    private boolean atendido(Orden o) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_canalizacion where id = ?::bigint and estado = 'ATENCION_HUMANA') or exists(select 1 from canal_conversacion c join canal_mensaje m on m.conversacion = c.id where c.lead_key = ? and m.autor in ('PERSONA','DUDA') and m.en > ?) or exists(select 1 from espejo21 where tipo = 'Lead' and llave = ? and lower(coalesce(datos->>'Stage', '')) not in ('', 'nuevo', 'unassigned'))", Boolean.class, o.s("entrega"), o.objeto, ts(o.en), o.objeto));
    }
    private void hace(Orden o) {
        switch (o.tipo) {
            case REASIGNAR -> destino.reasignar(o.objeto, o.s("de").isEmpty() ? null : o.s("de"), o.s("a"));
            case TURNO -> destino.turno(turno(o)); case TRANSFERIR -> destino.transferir(o.objeto, o.s("a")); case ETAPA -> destino.etapa(o.objeto, o.s("a")); case CITA_CANCELAR -> destino.cancelar(o.objeto, o.s("miembro"));
            case CITA_CREAR -> destino.agendar(new Destino21.CitaAlla(null, o.s("miembro"), o.objeto, o.t("inicio"), o.t("fin"), false)); case CITA_MOVER -> destino.agendar(new Destino21.CitaAlla(o.objeto, o.s("miembro"), null, o.t("inicio"), o.t("fin"), false));
        }
    }
    private List<Destino21.CitaAlla> suyas(Orden o) { return destino.citas(o.s("miembro"), o.t("inicio").atZone(Horario.ZONA).toLocalDate()).stream().filter(c -> !c.cancelada()).toList(); }
    private void espera(Orden o, String detalle) { jdbc.update("update robot_operacion set estado = case when ejecuciones = 0 then 'PENDIENTE' else 'VERIFICANDO' end, detalle = ?, apartado_hasta = ? where id = ?", detalle, ts(d.reloj.ahora().plus(APARTADO)), o.id); }
    /** Mover al prospecto suele llevarse su conversación: se comprueba y, solo si se quedó atrás, se transfiere. */
    private void fin(Orden o, String estado, String detalle) { if (o.tipo == Tipo.REASIGNAR && estado.equals("CONFIRMADA")) conversacion(o.objeto, o.s("de"), o.s("a"));
        if (o.tipo == Tipo.REASIGNAR && o.s("entrega") == null && (estado.equals("ERROR") || detalle.startsWith("No se hizo") || detalle.startsWith("Pasó"))) d.aviso("ROBOT_SIN_HACER", "El robot no pudo pasar un prospecto a quien le toca: " + detalle + ". Cámbienlo en el Pipeline de 21Online");
        if (o.tipo == Tipo.TRANSFERIR && (estado.equals("ERROR") || detalle.startsWith("No se hizo") || detalle.startsWith("Pasó"))) d.aviso("ROBOT_SIN_HACER", "Un prospecto ya cambió de asesor en el Pipeline, pero su conversación no pasó con él: " + detalle + ". Transfiéranla en Omnicanal");
        jdbc.update("update robot_operacion set estado = ?, detalle = ?, apartado_hasta = null, resuelto_en = ? where id = ?", estado, detalle, ts(d.reloj.ahora()), o.id); }

    Map<String, Object> servicio() { return destino.estado(); }
    Map<String, Object> ver() {
        var m = new LinkedHashMap<String, Object>(); m.put("autorizadas", control.valor("operaciones").equals("-") ? List.of() : List.of(control.valor("operaciones").split(","))); m.put("cuentas", jdbc.queryForList("select tipo, estado, count(*) total from robot_operacion where en > ? group by 1, 2 order by 1, 2", ts(d.reloj.ahora().minus(Duration.ofDays(30)))));
        m.put("ultimas", jdbc.queryForList("select id, tipo, estado, detalle, quien, en from robot_operacion order by id desc limit 30")); return m;
    }
    @SuppressWarnings("unchecked") private Map<String, Object> mapa(String s) { return json.readValue(s, Map.class); }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }
}
