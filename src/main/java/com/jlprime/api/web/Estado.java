package com.jlprime.api.web;

import com.jlprime.api.Config;
import com.jlprime.api.asignacion.Control;
import com.jlprime.api.bot.OpenAi;
import com.jlprime.api.c21.*;
import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.piloto.Piloto;
import com.jlprime.api.reparto.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Cómo está cada conexión, con pruebas: tener la llave puesta no es estar conectado. No llama a nadie ni enseña secretos. */
@RestController
@RequestMapping("/api/v1/integraciones")
public class Estado {
    public enum Como { CONECTADO, DESCONECTADO, APAGADO, INCOMPLETO, ATRASADO, FALLA, ATENCION, SIN_COMPROBAR }
    public record Pieza(String nombre, Como estado, String detalle, Instant bien, String falla, Long registros, Integer duracionMs, Integer reintentos, String accion, Lectura lectura) {
        Pieza(String nombre, Como estado, String detalle, Instant bien, String falla, Long registros, Integer duracionMs, Integer reintentos, String accion) { this(nombre, estado, detalle, bien, falla, registros, duracionMs, reintentos, accion, null); }
    }
    /** Qué trajo la última lectura buena. completa: la última vez que se leyó todo, no solo lo nuevo. */
    public record Lectura(Instant completa, Integer recibidos, Integer nuevos, Integer cambiados, Integer iguales, Integer retirados, Integer rechazados, Integer pendientes) { }
    /** Lo cuenta Salvia; el número oficial solo lo tiene 21Online. */
    public record Consumo(LocalDate mes, long hoy, long van, long tope, long restante, int porciento, Long promedio, Long alCierre, String nivel, String politica, LocalDate reinicio, Instant pausa, List<Cupo21.Recurso> recursos, List<Dia> dias) { }
    public record Dia(LocalDate dia, long lecturas) { }
    public record Ia(BigDecimal hoy, BigDecimal topeDia, BigDecimal mes, BigDecimal topeMes, BigDecimal alCierre, List<Uso> usos) { }
    public record Uso(String uso, long llamadas, BigDecimal costo) { }
    private static final Map<String, String> TIPOS = Map.of("Office", "Oficina", "Member", "Equipo", "Property", "Propiedades", "Client", "Clientes", "Lead", "Prospectos");
    private final JdbcTemplate jdbc; private final Reloj reloj; private final Config cfg; private final Espejo21 espejo; private final Lat21 lat; private final Whatsapp wa; private final OpenAi ia; private final Cloudinary fotos; private final Piloto piloto; private final Control control; private final ObjectProvider<Tareas> tareas; private final Cupo21 cupo;
    public Estado(JdbcTemplate jdbc, Reloj reloj, Config cfg, Espejo21 espejo, Lat21 lat, Whatsapp wa, OpenAi ia, Cloudinary fotos, Piloto piloto, Control control, ObjectProvider<Tareas> tareas, Cupo21 cupo) { this.cupo = cupo; this.jdbc = jdbc; this.reloj = reloj; this.cfg = cfg; this.espejo = espejo; this.lat = lat; this.wa = wa; this.ia = ia; this.fotos = fotos; this.piloto = piloto; this.control = control; this.tareas = tareas; }

    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
    @GetMapping("/estado") public Map<String, Object> ver() { return leer(); }
    /** Sin revisar sesión: quien lo llama desde dentro ya comprobó el permiso. */
    public Map<String, Object> leer() {
        var xs = new ArrayList<Pieza>(); long antes = System.nanoTime(); Long bytes = jdbc.queryForObject("select pg_database_size(current_database())", Long.class); int ms = (int) ((System.nanoTime() - antes) / 1_000_000);
        xs.add(new Pieza("Servidor de Salvia", Como.CONECTADO, "Encendido desde hace " + hace(Duration.ofMillis(java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime())), reloj.ahora(), null, null, null, null, null));
        xs.add(new Pieza("Base de datos", Como.CONECTADO, "Ocupa " + bytes / 1_048_576 + " MB", reloj.ahora(), null, null, ms, null, null)); xs.add(tareas()); xs.addAll(de21()); xs.add(whatsapp()); xs.add(zernio()); xs.add(fichas()); xs.add(robot()); xs.add(google()); xs.add(openai()); xs.add(cloudinary()); xs.add(comparacion());
        var m = new LinkedHashMap<String, Object>(); m.put("piezas", xs); m.put("consumo21", consumo()); m.put("ia", ia()); m.put("sucesos", jdbc.query("select tipo, que, detalle, en from espejo21_suceso order by id desc limit 20", (r, i) -> Map.of("tipo", TIPOS.getOrDefault(r.getString(1), r.getString(1)), "que", r.getString(2), "detalle", r.getString(3), "en", r.getTimestamp(4).toInstant()))); return m;
    }
    static String hace(Duration d) { return d.toDays() > 0 ? d.toDays() + (d.toDays() == 1 ? " día" : " días") : d.toHours() > 0 ? d.toHours() + (d.toHours() == 1 ? " hora" : " horas") : Math.max(1, d.toMinutes()) + " min"; }
    private Pieza tareas() {
        Tareas t = tareas.getIfAvailable(); if (t == null) return new Pieza("Tareas automáticas", Como.APAGADO, "Este servidor no las corre", null, null, null, null, null, null);
        Instant u = t.latido(); boolean bien = u != null && u.isAfter(reloj.ahora().minusSeconds(300)); return new Pieza("Tareas automáticas", bien ? Como.CONECTADO : u == null ? Como.SIN_COMPROBAR : Como.ATENCION, bien ? "El reparto se revisa cada 20 segundos" : u == null ? "Todavía no dan su primera vuelta" : "Llevan más de cinco minutos sin correr", u, null, null, null, null, bien || u == null ? null : "Revisar los registros del servidor y reiniciarlo");
    }
    private List<Pieza> de21() {
        if (!lat.configurada()) return List.of(new Pieza("21Online", Como.INCOMPLETO, "Falta la credencial de la conexión oficial", null, null, null, null, null, "Poner la credencial en el servidor"));
        return espejo.estado().stream().map(e -> {
            String tipo = (String) e.get("tipo"), falla = (String) e.get("falla"); Instant bien = (Instant) e.get("bien"); int van = (int) e.getOrDefault("fallasSeguidas", 0); Integer sospecha = (Integer) e.get("sospecha"); boolean vieja = bien != null && espejo.vieja(tipo, bien);
            boolean persona = falla != null && (falla.contains("permiso") || falla.contains("401") || falla.contains("invalid_client") || falla.contains("no se retira") || van >= 4);
            Como c = persona ? Como.ATENCION : falla != null ? Como.FALLA : sospecha != null ? Como.ATENCION : bien == null ? Como.SIN_COMPROBAR : vieja ? Como.ATRASADO : Como.CONECTADO;
            String detalle = sospecha != null ? "En la última lectura faltaron " + sospecha + ": siguen vigentes hasta comprobarlo" : bien == null ? "Todavía no se lee" : e.get("aplicada") instanceof Instant a ? "Pasado a Salvia: " + CUANDO.format(a.atZone(Horario.ZONA)) : tipo.equals("Office") ? "Solo se consulta" : "Leído, sin pasar a Salvia todavía";
            return new Pieza("21Online: " + TIPOS.get(tipo).toLowerCase(), c, detalle, bien, falla, ((Integer) e.get("total")).longValue(), (Integer) e.get("duracionMs"), van == 0 ? null : van, c == Como.ATENCION ? falla != null && falla.contains("permiso") ? "Dar el permiso a la credencial en 21Online" : sospecha != null ? "Esperar la siguiente lectura; si se repite, revisar en 21Online" : "Revisar la credencial y el aviso de la falla" : c == Como.FALLA ? "Nada: se vuelve a intentar solo" : null,
                new Lectura((Instant) e.get("completa"), (Integer) e.get("recibidos"), (Integer) e.get("nuevos"), (Integer) e.get("cambiados"), (Integer) e.get("iguales"), (Integer) e.get("retirados"), (Integer) e.get("rechazados"), sospecha));
        }).toList();
    }
    private static final java.time.format.DateTimeFormatter CUANDO = java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.of("es", "MX"));
    private Instant instante(String q) { Timestamp t = jdbc.queryForObject(q, Timestamp.class); return t == null ? null : t.toInstant(); }
    private Pieza whatsapp() {
        var w = cfg.whatsapp(); String n = "WhatsApp propio de Salvia"; if (!w.enabled()) return new Pieza(n, Como.APAGADO, "Apagado a propósito: el número institucional lo atiende 21Online", null, null, null, null, null, null);
        if (!w.listo()) return new Pieza(n, Como.INCOMPLETO, "Faltan datos en el servidor", null, null, null, null, null, "Completar los datos que marca la tarjeta de WhatsApp"); if (wa.sinLlave()) return new Pieza(n, Como.ATENCION, "La llave de Meta venció", null, null, null, null, null, "Renovar la llave en Meta");
        Instant bien = instante("select max(greatest((select max(creada_en) from salida where estado in ('ENVIADA','ENTREGADA','LEIDA') and canal = 'WHATSAPP'), (select max(recibida_en) from entrada)))"); String falla = jdbc.queryForList("select error from salida where estado = 'FALLIDA' and canal = 'WHATSAPP' and creada_en >= ? order by id desc limit 1", String.class, Timestamp.from(reloj.ahora().minus(Duration.ofDays(1)))).stream().findFirst().orElse(null);
        return new Pieza(n, bien == null ? Como.SIN_COMPROBAR : Como.CONECTADO, bien == null ? "Tiene sus datos, pero todavía no pasa ningún mensaje" : "Fecha del último mensaje que entró o salió bien", bien, falla, null, null, null, null);
    }
    private Pieza zernio() {
        List<String> no = piloto.cerrado(); Instant bien = instante("select max(recibido_en) from zernio_evento"); String falla = piloto.error();
        return new Pieza("Zernio", !no.isEmpty() ? Como.APAGADO : falla != null && !falla.isBlank() ? Como.FALLA : bien == null ? Como.SIN_COMPROBAR : Como.CONECTADO, !no.isEmpty() ? "El piloto está cerrado a propósito" : "Piloto abierto", bien, falla, null, null, null, null);
    }
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.piloto.Enlace21 enlace; @org.springframework.beans.factory.annotation.Autowired private GoogleAgenda google;
    private Pieza robot() {
        String n = "Robot de 21Online"; if (!enlace.configurado()) return new Pieza(n, Como.APAGADO, "Este servidor no tiene robot", null, null, null, null, null, null);
        long esperan = jdbc.queryForObject("select count(*) from robot_operacion where estado in ('PENDIENTE','EJECUTANDO','VERIFICANDO')", Long.class); boolean si = enlace.conectado(); String detalle = (si ? "Conectado con Salvia; si puede entrar a 21Online se ve en Control de asignaciones" : "No se ha reportado") + (control.detenido() ? ". Detenido por el paro de emergencia" : "") + ". Operaciones en espera: " + esperan;
        return new Pieza(n, !si ? Como.DESCONECTADO : control.detenido() ? Como.ATENCION : Como.CONECTADO, detalle, enlace.visto(), null, null, null, null, si ? null : "Revisar el servidor del robot. Lo pendiente se conserva");
    }
    private Pieza google() {
        String n = "Google Calendar de Comercialización"; if (!google.listo()) return new Pieza(n, Como.INCOMPLETO, "Listo para conectarse; mientras tanto las visitas solo están en Salvia y 21Online", null, null, null, null, null, "Compartir el calendario con una cuenta de servicio de Google y poner su archivo en el servidor");
        var e = jdbc.queryForMap("select leida_en, sin_asesor, error, (select count(*) from google_cita) copiadas from google_estado"); Timestamp t = (Timestamp) e.get("leida_en"); String falla = (String) e.get("error"); int sin = (int) e.get("sin_asesor");
        return new Pieza(n, falla != null ? Como.FALLA : t == null ? Como.SIN_COMPROBAR : t.toInstant().isBefore(reloj.ahora().minus(Duration.ofHours(1))) ? Como.ATRASADO : Como.CONECTADO, "Citas copiadas: " + e.get("copiadas") + (sin > 0 ? ". Eventos sin el nombre de un asesor, que no apartan la hora de nadie: " + sin : ""), t == null ? null : t.toInstant(), falla, null, null, null, falla == null ? null : "Se vuelve a intentar solo; si sigue, revisar que el calendario esté compartido");
    }
    private Pieza fichas() {
        String n = "Fichas a asesores"; Boolean si = jdbc.queryForObject("select fichas_desde is not null from piloto_control", Boolean.class); if (!Boolean.TRUE.equals(si)) return new Pieza(n, Como.APAGADO, "No se están mandando", null, null, null, null, null, null);
        var e = jdbc.queryForMap("select count(*) van, count(*) filter (where s.estado in ('ENTREGADA','LEIDA')) entregadas, count(*) filter (where coalesce(a.error, s.error) is not null or s.estado = 'FALLIDA') fallidas, max(s.creada_en) filter (where s.estado in ('ENVIADA','ENTREGADA','LEIDA')) bien from aviso_asesor a left join salida s on s.id = a.salida_id where a.en >= ?", Timestamp.from(reloj.ahora().minus(Duration.ofDays(1)))); long malas = (long) e.get("fallidas"); Timestamp t = (Timestamp) e.get("bien");
        return new Pieza(n, malas > 0 ? Como.ATENCION : t == null ? Como.SIN_COMPROBAR : Como.CONECTADO, "En 24 horas: " + e.get("van") + " avisos, " + e.get("entregadas") + " entregados, " + malas + " con falla", t == null ? null : t.toInstant(), null, null, null, null, malas > 0 ? "Ver cuáles en Asistente comercial" : null);
    }
    private Pieza openai() {
        var o = cfg.openai(); if (!o.enabled()) return new Pieza("OpenAI", Como.APAGADO, "Contestan las reglas fijas", null, null, null, null, null, null); if (!o.listo()) return new Pieza("OpenAI", Como.INCOMPLETO, "Faltan datos en el servidor", null, null, null, null, null, "Completar los datos que marca la tarjeta de OpenAI");
        Instant bien = instante("select max(en) from consumo where tokens_salida > 0"); String tope = ia.motivo(false), falla = jdbc.queryForList("select error from turno where error is not null and creado_en >= ? order by id desc limit 1", String.class, Timestamp.from(reloj.ahora().minus(Duration.ofDays(1)))).stream().findFirst().orElse(null);
        return new Pieza("OpenAI", tope != null ? Como.ATENCION : bien == null ? Como.SIN_COMPROBAR : Como.CONECTADO, tope != null ? tope : bien == null ? "Tiene sus datos, pero todavía no se usa" : "Fecha de la última respuesta que dio", bien, falla, null, null, null, tope == null ? null : "Esperar al siguiente periodo o que Dirección revise el tope");
    }
    private Pieza cloudinary() {
        Map<String, Object> e = fotos.estado(true); long hay = (long) e.get("fotos"), van = (long) e.get("guardadas"); if (!fotos.listo()) return new Pieza("Fotos (Cloudinary)", Como.INCOMPLETO, "Las fotos se ven desde el sitio de la oficina", null, null, hay, null, null, "Poner los datos de Cloudinary en el servidor");
        return new Pieza("Fotos (Cloudinary)", van == 0 ? Como.SIN_COMPROBAR : van < hay ? Como.ATRASADO : Como.CONECTADO, van + " de " + hay + " fotos guardadas", null, null, hay, null, null, null);
    }
    private Pieza comparacion() {
        boolean si = control.activo("sombra"); return new Pieza("Control de asignaciones", si ? Como.CONECTADO : Como.APAGADO, si ? "Compara cada prospecto con las reglas de la oficina" : control.detenido() ? "Detenido por el paro de emergencia" : "Apagado: nadie lo ha encendido", instante("select max(entro_en) from asignacion"), null, jdbc.queryForObject("select count(*) from asignacion", Long.class), null, null, null);
    }

    Consumo consumo() {
        LocalDate hoy = reloj.mx().toLocalDate(), mes = hoy.withDayOfMonth(1); List<Dia> xs = jdbc.query("select dia, lecturas from c21_consumo where dia >= ? order by dia", (r, i) -> new Dia(r.getDate(1).toLocalDate(), r.getLong(2)), java.sql.Date.valueOf(mes)); Cupo21.Uso u = cupo.uso();
        String nivel = u.nivel().desde(Cupo21.Nivel.RESERVA) ? "ALTO" : u.porciento() >= 75 || u.nivel().desde(Cupo21.Nivel.REDUCIR) ? "CERCA" : "BIEN";
        return new Consumo(mes, u.hoy(), u.van(), u.tope(), Math.max(0, u.tope() - u.van()), u.porciento(), u.promedio(), u.alCierre(), nivel, u.nivel().name(), mes.plusMonths(1), u.pausa(), cupo.recursos(), xs);
    }
    /** Para todo el equipo: si lo que se ve de 21Online es reciente. Sin cifras ni fallas técnicas. */
    @GetMapping("/frescura") public List<Espejo21.Frescura> frescura() { return espejo.frescura(); }
    private Ia ia() {
        LocalDate hoy = reloj.mx().toLocalDate(); List<Uso> xs = jdbc.query("select uso, count(*), sum(costo_usd) from consumo where en >= ? group by uso order by 3 desc", (r, i) -> new Uso(r.getString(1), r.getLong(2), r.getBigDecimal(3)), Timestamp.from(hoy.withDayOfMonth(1).atStartOfDay(Horario.ZONA).toInstant())); BigDecimal mes = ia.gastoMes();
        return new Ia(ia.gastoHoy(), ia.topeDia(), mes, ia.topeMes(), mes.multiply(BigDecimal.valueOf(hoy.lengthOfMonth())).divide(BigDecimal.valueOf(hoy.getDayOfMonth()), 2, java.math.RoundingMode.HALF_UP), xs);
    }
}
