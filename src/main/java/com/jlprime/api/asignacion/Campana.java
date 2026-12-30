package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.*;
import java.sql.*;
import java.time.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * La observación de 14 días del reparto de 21Online. Todo vive en la base: reiniciar o publicar otra versión no la reinicia ni la corta.
 * Solo lee la copia local y escribe en Salvia. No hace ninguna consulta de más a 21Online.
 */
@Component
public class Campana {
    static final Duration DURA = Duration.ofDays(14), SIN_LECTURA = Duration.ofMinutes(45), CAIDA = Duration.ofMinutes(15);
    static final Map<String, Duration> CORTES = new LinkedHashMap<>(); static { CORTES.put("H24", Duration.ofHours(24)); CORTES.put("D3", Duration.ofDays(3)); CORTES.put("D7", Duration.ofDays(7)); CORTES.put("D14", DURA); }
    private static final Map<String, String> NOMBRES = Map.of("H24", "de 24 horas", "D3", "de 3 días", "D7", "de 7 días", "D14", "final de 14 días");
    /** Con menos que esto un porcentaje engaña. shortcut: umbrales fijos, los puede cambiar Dirección cuando haya datos. */
    static final int MUESTRA = 50, COMPROBADOS = 20;
    private static final String BIEN = "('CLIENTE_CONSERVADO','CAPTADORA','GUARDIA','CORRECTA')", ENTRO = "(e.datos->>'OriginalEntryTimestamp')::timestamptz";
    /** Cada prospecto cuenta una vez. Los cancelados (unidos o borrados allá) no están en el espejo vivo, así que no entran. */
    private static final String DE = " from espejo21 e left join asignacion a on a.lead_key = e.llave where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'ContactMedium', '') <> 'Manual' and " + ENTRO + " >= ? and " + ENTRO + " < ? ";
    private static final String CUENTA = "count(*) total, count(a.categoria) evaluados, count(*) filter (where a.categoria in " + BIEN + ") correctas, count(*) filter (where a.categoria = 'INCORRECTA') incorrectas, count(*) filter (where a.categoria = 'POSIBLE_INCORRECTA') posibles, count(*) filter (where a.categoria = 'PENDIENTE') pendientes, count(*) filter (where a.categoria = 'SIN_RESPONSABLE') sin_responsable, "
        + "count(*) filter (where a.categoria not in " + BIEN + " and a.categoria not in ('INCORRECTA','PENDIENTE','SIN_RESPONSABLE')) no_determinados, count(nullif(e.datos->>'InterestListingKey', '')) con_propiedad, count(*) filter (where a.categoria = 'CLIENTE_CONSERVADO') conservados, count(*) filter (where a.categoria = 'CAPTADORA') captadora, count(*) filter (where a.categoria = 'GUARDIA') guardia, "
        + "count(*) filter (where 'COINCIDE_CON_LO_QUE_SE_SABE' = any(a.motivos)) coinciden, count(*) filter (where 'POSIBLE_DUPLICADO' = any(a.motivos)) duplicados, count(*) filter (where 'AUTOMATIZABLE' = any(a.motivos)) automatizables, count(*) filter (where 'PREVENIBLE_MARKETING' = any(a.motivos)) prevenibles, count(*) filter (where 'CAMBIO_DE_RESPONSABLE' = any(a.motivos) or a.categoria = 'INTERVENCION_MANUAL') cambios, count(*) filter (where a.categoria = 'SINCRONIZACION') sincronizacion";
    private static final String MEDIDAS = ", count(*) filter (where a.regla = 'SU_ASESOR' and a.acerto is not null) aplica_cliente, count(*) filter (where a.regla = 'CAPTADOR' and a.acerto is not null) aplica_captadora, count(*) filter (where a.regla = 'GUARDIA' and a.acerto is not null) aplica_guardia, count(*) filter (where a.estado = 'RESPONSABLE_CONFIRMADO') corregidas, "
        + "percentile_cont(0.5) within group (order by extract(epoch from a.detectado_en - a.entro_en) / 60)::int minutos_deteccion, (percentile_cont(0.5) within group (order by extract(epoch from a.resuelto_en - a.detectado_en) / 60) filter (where a.estado = 'RESPONSABLE_CONFIRMADO'))::int minutos_resolucion";
    private final JdbcTemplate jdbc; private final Control control; private final Supervision supervision; private final Datos d; private final Reloj reloj; private final ObjectMapper json = new ObjectMapper();
    public Campana(JdbcTemplate jdbc, Control control, Supervision supervision, Datos d, Reloj reloj) { this.jdbc = jdbc; this.control = control; this.supervision = supervision; this.d = d; this.reloj = reloj; }
    record Fila(long id, String estado, Instant inicio, Instant fin, Instant configurada, Instant vuelta) { }

    private Optional<Fila> ultima() { return jdbc.query("select id, estado, inicio, fin, configurada_en, vuelta_en from supervision_campana order by id desc limit 1", (r, i) -> new Fila(r.getLong(1), r.getString(2), en(r, 3), en(r, 4), en(r, 5), en(r, 6))).stream().findFirst(); }
    private Instant leido() { return jdbc.query("select bien_en from espejo21_estado where tipo = 'Lead' and bien_en is not null", (r, i) -> en(r, 1)).stream().findFirst().orElse(null); }

    /** Empieza ahora y termina en 14 días exactos. No se puede empezar a ciegas ni tener dos a la vez. */
    @Transactional public void iniciar(Instant configurada, String configuracion, Usuario u) {
        Instant ya = reloj.ahora(), bien = leido(); d.cerrojo();
        if (ultima().filter(c -> c.estado.equals("ACTIVA")).isPresent()) throw new IllegalArgumentException("Ya hay una supervisión en curso");
        if (configurada.isAfter(ya)) throw new IllegalArgumentException("La configuración de 21Online tiene que estar hecha antes de empezar");
        if (!control.activo("sombra")) throw new IllegalArgumentException("Primero enciendan «Comparar asignaciones»"); if (!control.valor("reparto_nuevo").equals("si")) throw new IllegalArgumentException("Primero anoten que 21Online ya usa el reparto nuevo");
        if (bien == null || bien.isBefore(ya.minus(SIN_LECTURA))) throw new IllegalArgumentException("Falta una lectura reciente de los prospectos de 21Online");
        jdbc.update("insert into supervision_campana(inicio, fin, configurada_en, configuracion, version, quien, vuelta_en) values (?, ?, ?, ?, ?, ?, ?)", ts(ya), ts(ya.plus(DURA)), ts(configurada), configuracion, Decisor.VERSION, u.nombre, ts(ya)); d.auditar(u, "SUPERVISION_INICIA", "14 días", configuracion);
    }

    /** Cada dos minutos: anota si se dejó de observar, guarda los informes que ya tocan y cierra al cumplirse el plazo. Repetirla no cambia nada. */
    @Transactional public void vuelta() {
        guardias();
        Fila c = ultima().filter(x -> x.estado.equals("ACTIVA")).orElse(null); if (c == null) return; Instant ya = reloj.ahora(), hasta = min(ya, c.fin), bien = leido();
        jdbc.queryForObject("select id from supervision_campana where id = ? for update", Long.class, c.id);
        String falta = control.detenido() ? "Estaba puesto el paro de emergencia" : !control.activo("sombra") ? "La comparación estaba apagada" : bien == null || bien.isBefore(ya.minus(SIN_LECTURA)) ? "No se pudo leer 21Online" : null;
        if (c.vuelta.isBefore(ya.minus(CAIDA)) && c.vuelta.isBefore(hasta) && jdbc.queryForObject("select count(*) from supervision_hueco where campana_id = ? and hasta is null", Integer.class, c.id) == 0) jdbc.update("insert into supervision_hueco(campana_id, desde, hasta, motivo) values (?, ?, ?, 'Salvia no estaba funcionando')", c.id, ts(c.vuelta), ts(hasta));
        if (falta == null) jdbc.update("update supervision_hueco set hasta = ? where campana_id = ? and hasta is null", ts(hasta), c.id);
        else { Instant desde = falta.startsWith("No se") && bien != null ? max(bien, c.inicio) : ya; if (desde.isBefore(c.fin)) jdbc.update("insert into supervision_hueco(campana_id, desde, motivo) values (?, ?, ?) on conflict do nothing", c.id, ts(desde), falta); }
        jdbc.update("update supervision_campana set vuelta_en = ? where id = ?", ts(ya), c.id);
        for (var x : CORTES.entrySet()) {
            Instant fin = c.inicio.plus(x.getValue()); if (ya.isBefore(fin) || jdbc.queryForObject("select count(*) from supervision_corte where campana_id = ? and corte = ?", Integer.class, c.id, x.getKey()) > 0) continue;
            jdbc.update("insert into supervision_corte(campana_id, corte, en, datos) values (?, ?, ?, ?::jsonb)", c.id, x.getKey(), ts(ya), json.writeValueAsString(informe(c, fin, x.getKey())));
            d.alertaDelDia("SUPERVISION_" + x.getKey(), "Ya está el informe " + NOMBRES.get(x.getKey()) + " de la supervisión de reparto. Está en Control de asignaciones");
        }
        if (!ya.isBefore(c.fin)) { jdbc.update("update supervision_hueco set hasta = ? where campana_id = ? and hasta is null", ts(c.fin), c.id); jdbc.update("update supervision_campana set estado = 'TERMINADA' where id = ?", c.id); }
        var uso = consumo(); int cupo = (int) uso.get("presupuesto");
        if ((int) uso.get("mes") * 5L >= cupo * 4L) d.alertaDelDia("API_21_CUPO", "Ya se usó el 80 % de las lecturas del mes de 21Online"); else if ((int) uso.get("proyeccion") > cupo) d.alertaDelDia("API_21_CUPO", "A este paso, las lecturas de 21Online no alcanzan para el mes");
    }

    /** Lo que ve Dirección: cómo va, lo acumulado hasta hoy y los informes ya guardados. */
    public Map<String, Object> ver() {
        var m = new LinkedHashMap<String, Object>(); Fila c = ultima().orElse(null); m.put("ejecucion", control.ejecuta()); m.put("leido", leido()); m.put("lectura", leido() != null && leido().isAfter(reloj.ahora().minus(SIN_LECTURA))); m.put("consumo", consumo()); m.put("comparacion", comparacion()); if (c == null) { m.put("campana", null); return m; }
        Instant hasta = min(reloj.ahora(), c.fin); m.put("campana", jdbc.queryForMap("select estado, inicio, fin, configurada_en, configuracion, version, quien, vuelta_en from supervision_campana where id = ?", c.id));
        m.put("huecos", jdbc.queryForList("select desde, hasta, motivo from supervision_hueco where campana_id = ? order by id desc limit 20", c.id)); m.put("informe", informe(c, hasta, null)); m.put("asesoras", asesoras(c.inicio, hasta)); m.put("precision", precision(c.inicio, hasta));
        m.put("ultimo", jdbc.queryForObject("select max(" + ENTRO + ") from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'ContactMedium', '') <> 'Manual' and " + ENTRO + " >= ?", Timestamp.class, ts(c.inicio)));
        m.put("cortes", CORTES.entrySet().stream().map(x -> { var f = new LinkedHashMap<String, Object>(); f.put("corte", x.getKey()); f.put("toca", c.inicio.plus(x.getValue())); f.put("en", jdbc.queryForList("select en from supervision_corte where campana_id = ? and corte = ?", Timestamp.class, c.id, x.getKey()).stream().findFirst().orElse(null)); return f; }).toList()); return m;
    }
    public Map<?, ?> corte(String corte) {
        return jdbc.queryForList("select datos::text from supervision_corte where corte = ? order by campana_id desc limit 1", String.class, corte).stream().findFirst().map(x -> json.readValue(x, Map.class)).orElseThrow(() -> new IllegalArgumentException("Ese informe todavía no está listo"));
    }

    /** Solo cantidades y textos fijos: sin nombres de clientes ni de asesoras, para poder guardarlo y compartirlo. */
    Map<String, Object> informe(Fila c, Instant hasta, String corte) {
        Timestamp a = ts(c.inicio), b = ts(hasta); var m = new LinkedHashMap<String, Object>(); Map<String, Object> r = new LinkedHashMap<>(jdbc.queryForMap("select " + CUENTA + MEDIDAS + DE, a, b));
        r.put("manuales", jdbc.queryForObject("select count(*) from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and e.datos->>'ContactMedium' = 'Manual' and " + ENTRO + " >= ? and " + ENTRO + " < ?", Long.class, a, b));
        long dura = Math.max(1, Duration.between(c.inicio, hasta).toSeconds()), sin = jdbc.queryForObject("select coalesce(sum(extract(epoch from least(coalesce(hasta, ?), ?) - desde)), 0)::bigint from supervision_hueco where campana_id = ? and desde < ?", Long.class, b, b, c.id, b);
        m.put("corte", corte); m.put("inicio", c.inicio.toString()); m.put("hasta", hasta.toString()); m.put("version", Decisor.VERSION); m.put("horas", dura / 3600); m.put("horasSinDatos", Math.min(sin, dura) / 3600.0); m.put("cobertura", Math.max(0, 100 - Math.round(sin * 100.0 / dura)));
        m.put("resumen", r); m.put("indicadores", indicadores(r));
        m.put("categorias", jdbc.queryForList("select a.categoria, count(*) total" + DE + "and a.categoria is not null group by 1 order by 2 desc, 1", a, b));
        m.put("motivos", jdbc.queryForList("select m.motivo, count(*) total from (select unnest(a.motivos) motivo" + DE + ") m group by 1 order by 2 desc, 1", a, b));
        m.put("canales", jdbc.queryForList("select coalesce(nullif(e.datos->>'ContactMedium', ''), 'Origen desconocido') canal, " + CUENTA + DE + "group by 1 order by 2 desc, 1", a, b));
        // Mismo criterio para antes y después: solo lo que el registro dice hoy. La asesora de hoy puede no ser la primera.
        m.put("antes", periodo(c.configurada.minus(DURA), c.configurada)); m.put("despues", periodo(c.inicio, hasta)); m.put("consumo", consumo()); m.put("recomendacion", recomendar(r, (long) m.get("cobertura"), dura, "D14".equals(corte))); return m;
    }
    private Map<String, Object> periodo(Instant desde, Instant hasta) {
        var m = new LinkedHashMap<String, Object>(); m.put("desde", desde.toString()); m.put("hasta", hasta.toString());
        m.putAll(jdbc.queryForMap("select count(*) total, count(nullif(e.datos->>'InterestListingKey', '')) con_propiedad, count(s.externo_id) con_captadora, count(*) filter (where s.externo_id = e.datos->>'AssignedMemberKey') con_su_captadora, count(*) filter (where coalesce(e.datos->>'AssignedMemberKey', '') = '') sin_asesora from espejo21 e left join propiedad p on not p.prueba and lower(regexp_replace(p.clave, '--\\d+$', '')) = lower(e.datos->>'InterestListingKey') left join asesor s on s.id = p.captador_id where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'ContactMedium', '') <> 'Manual' and " + ENTRO + " >= ? and " + ENTRO + " < ?", ts(desde), ts(hasta))); return m;
    }

    /** parte y de: siempre las dos cantidades. Con de = 0 no hay porcentaje. */
    static List<Map<String, Object>> indicadores(Map<String, Object> r) {
        long ok = n(r, "correctas"), mal = n(r, "incorrectas"), v = ok + mal, t = n(r, "total"); var xs = new ArrayList<Map<String, Object>>();
        Object[][] son = {{"EFECTIVIDAD", ok, v}, {"COBERTURA", v, t}, {"INCIDENCIAS", mal, v}, {"PROPIEDADES", n(r, "con_propiedad"), t}, {"CAPTADORA", n(r, "captadora"), n(r, "aplica_captadora")}, {"CONTINUIDAD", n(r, "conservados"), n(r, "aplica_cliente")}, {"GUARDIA", n(r, "guardia"), n(r, "aplica_guardia")}, {"NO_DETERMINADOS", n(r, "no_determinados"), t}, {"AUTOMATIZABLES", n(r, "automatizables"), mal}, {"PREVENIBLES", n(r, "prevenibles"), t}};
        for (Object[] x : son) xs.add(Map.of("clave", x[0], "parte", x[1], "de", x[2])); for (String k : List.of("minutos_deteccion", "minutos_resolucion")) { var f = new LinkedHashMap<String, Object>(); f.put("clave", k.toUpperCase()); f.put("minutos", r.get(k)); xs.add(f); } return xs;
    }

    /** Una propuesta con reglas fijas; decide Dirección. Nunca propone un robot permanente por su cuenta: 21Online no ofrece hoy una forma autorizada de reasignar. */
    static Map<String, Object> recomendar(Map<String, Object> r, long cobertura, long segundos, boolean definitiva) {
        long total = n(r, "total"), mal = n(r, "incorrectas"), v = n(r, "correctas") + mal, dudas = mal + n(r, "posibles") + n(r, "sin_responsable"), auto = n(r, "automatizables"), previene = n(r, "prevenibles"); double dias = Math.max(1, segundos / 86400.0), semana = mal * 7 / dias; String op, por;
        // Primero lo que se arregla con mejores mensajes: con pocas claves casi nada se puede comprobar, y observar más tiempo no lo cambia.
        if (total < MUESTRA || cobertura < 80) { op = "F"; por = "Llegaron pocos prospectos o hubo muchas horas sin datos: la muestra no alcanza para decidir."; }
        else if (previene * 2 >= total) { op = "B"; por = "La mayoría llegó por WhatsApp sin una propiedad ligada: conviene usar los enlaces con clave en anuncios y publicaciones antes de pensar en un robot."; }
        else if (v < COMPROBADOS) { op = "F"; por = "Muy pocos casos se pudieron comprobar: la muestra no alcanza para decidir."; }
        else if (dudas * 20 <= total) { op = "A"; por = "Las excepciones son pocas y se pueden resolver a mano."; }
        else if (auto * 2 >= dudas && semana >= 10) { op = "D"; por = "Hay excepciones repetidas y comprobadas. Solo procede si 21Online ofrece una forma autorizada de reasignar; mientras tanto, a mano."; }
        else { op = "C"; por = "Hay excepciones que necesitan que una persona decida."; }
        var m = new LinkedHashMap<String, Object>(); m.put("opcion", op); m.put("porque", por); m.put("definitiva", definitiva); m.put("incorrectasPorDia", redondo(mal / dias)); m.put("incorrectasPorSemana", redondo(semana)); m.put("incorrectasPorMes", redondo(mal * 30 / dias)); m.put("automatizablesPorMes", redondo(auto * 30 / dias)); return m;
    }
    private static double redondo(double x) { return Math.round(x * 10) / 10.0; }

    /** Lo gastado y a dónde va a llegar el mes. Cambia de mes sola: cuenta por fecha. */
    Map<String, Object> consumo() {
        LocalDate hoy = reloj.mx().toLocalDate(); int mes = control.leidoEsteMes(); double diario = jdbc.queryForObject("select coalesce(avg(lecturas), 0) from c21_consumo where dia between ? and ?", Double.class, java.sql.Date.valueOf(hoy.minusDays(7)), java.sql.Date.valueOf(hoy.minusDays(1)));
        var m = new LinkedHashMap<String, Object>(); m.put("mes", mes); m.put("presupuesto", control.numero("api_mes")); m.put("hoy", jdbc.queryForList("select lecturas from c21_consumo where dia = ?", Integer.class, java.sql.Date.valueOf(hoy)).stream().findFirst().orElse(0)); m.put("diario", (int) Math.round(diario)); m.put("proyeccion", (int) Math.round(mes + diario * (hoy.lengthOfMonth() - hoy.getDayOfMonth()))); return m;
    }
    /** Para ver el reparto, no para calificar a nadie: una incidencia puede venir de la configuración o de que faltan datos. */
    private List<Map<String, Object>> asesoras(Instant desde, Instant hasta) {
        return jdbc.queryForList("select coalesce(max(m.datos->>'MemberFullName'), case when max(a.actual_key) is null then 'Sin asesora' else 'No identificada' end) nombre, count(*) recibidos, count(*) filter (where a.categoria = 'CAPTADORA') captacion, count(*) filter (where a.categoria = 'GUARDIA') guardia, count(*) filter (where a.categoria = 'CLIENTE_CONSERVADO') conservados, count(*) filter (where a.acerto is not null) verificados, count(*) filter (where a.categoria in ('INCORRECTA','POSIBLE_INCORRECTA')) incidencias, count(*) filter (where 'CAMBIO_DE_RESPONSABLE' = any(a.motivos) or a.categoria = 'INTERVENCION_MANUAL') cambios, count(*) filter (where a.categoria not in " + BIEN + " and not exists (select 1 from asignacion_revision v where v.asignacion_id = a.id and v.que <> 'OBSERVACION')) por_revisar, "
            + "(select count(*) from propiedad p join asesor s on s.id = p.captador_id where not p.prueba and p.estado = 'ACTIVA' and s.externo_id = a.actual_key) propiedades from asignacion a left join espejo21 m on m.tipo = 'Member' and m.llave = a.actual_key where a.entro_en >= ? and a.entro_en < ? and a.estado <> 'CANCELADO' group by a.actual_key order by 2 desc, 1", ts(desde), ts(hasta));
    }
    /** Lo que dijo Salvia contra lo que confirmó una persona, con la última opinión de cada caso. */
    private Map<String, Object> precision(Instant desde, Instant hasta) {
        return jdbc.queryForMap("select count(*) revisados, count(*) filter (where r.categoria in ('INCORRECTA','POSIBLE_INCORRECTA') and r.que in ('INCIDENCIA','RESUELTA')) confirmadas, count(*) filter (where r.que = 'FALSO_POSITIVO' or r.que = 'CORRECTA' and r.categoria in ('INCORRECTA','POSIBLE_INCORRECTA')) falsos, count(*) filter (where r.que = 'INCIDENCIA' and r.categoria in " + BIEN + ") no_vistas, count(*) filter (where r.que = 'EXCEPCION') excepciones "
            + "from (select distinct on (v.asignacion_id) v.que, v.categoria from asignacion_revision v join asignacion a on a.id = v.asignacion_id where v.que not in ('OBSERVACION','REVISADA') and a.entro_en >= ? and a.entro_en < ? order by v.asignacion_id, v.id desc) r", ts(desde), ts(hasta));
    }

    /** Guardias que fallarían: quien ya no está activa o quien se capturó dos veces a la misma hora. Los días vacíos los avisa Supervision. */
    private void guardias() {
        for (var x : comparacion()) if (List.of("GUARDIA_INACTIVA", "GUARDIA_ENCIMADA").contains(x.get("que"))) d.alertaDelDia((String) x.get("que"), (x.get("que").equals("GUARDIA_INACTIVA") ? "Tienen guardia, pero ya no están activas en 21Online: " : "Tienen dos guardias encimadas: ") + String.join("; ", ((List<?>) x.get("son")).stream().map(String::valueOf).toList()));
    }
    /** Diferencias entre 21Online y Salvia que estorban para comprobar el reparto. El calendario de guardias de 21Online no está en su API: el que se compara es el de Salvia. */
    List<Map<String, Object>> comparacion() {
        var xs = new ArrayList<Map<String, Object>>(); java.sql.Date hoy = java.sql.Date.valueOf(reloj.mx().toLocalDate()); String activo = "m.retirado_en is null and m.datos->>'MemberStatus' = 'Active'";
        anota(xs, "SIN_FICHA", jdbc.queryForList("select coalesce(m.datos->>'MemberFullName', m.llave) from espejo21 m where m.tipo = 'Member' and " + activo + " and not exists (select 1 from asesor a where a.externo_id = m.llave and not a.prueba) order by 1", String.class));
        anota(xs, "INACTIVAS", jdbc.queryForList("select a.nombre from asesor a left join espejo21 m on m.tipo = 'Member' and m.llave = a.externo_id where not a.prueba and a.externo_id is not null and a.estado <> 'APAGADO' and not coalesce(" + activo + ", false) order by 1", String.class));
        anota(xs, "REPETIDAS", jdbc.queryForList("select string_agg(nombre, ' y ' order by id) from asesor where not prueba and externo_id is not null group by externo_id having count(*) > 1", String.class));
        anota(xs, "SIN_CAPTADORA", jdbc.queryForList("select p.llave from espejo21 p where p.tipo = 'Property' and p.retirado_en is null and p.datos->>'StandardStatus' = 'Active' and coalesce(p.datos->>'ListAgentKey', '') = '' order by 1", String.class));
        anota(xs, "CAPTADORA_INACTIVA", jdbc.queryForList("select p.llave from espejo21 p left join espejo21 m on m.tipo = 'Member' and m.llave = p.datos->>'ListAgentKey' where p.tipo = 'Property' and p.retirado_en is null and p.datos->>'StandardStatus' = 'Active' and coalesce(p.datos->>'ListAgentKey', '') <> '' and not coalesce(" + activo + ", false) order by 1", String.class));
        anota(xs, "GUARDIA_INACTIVA", jdbc.queryForList("select distinct a.nombre from guardia g join asesor a on a.id = g.asesor_id left join espejo21 m on m.tipo = 'Member' and m.llave = a.externo_id where not a.prueba and g.fecha >= ? and not coalesce(" + activo + ", false) order by 1", String.class, hoy));
        anota(xs, "GUARDIA_ENCIMADA", jdbc.queryForList("select distinct a.nombre || ', ' || to_char(g.fecha, 'DD/MM') from guardia g join guardia h on h.asesor_id = g.asesor_id and h.fecha = g.fecha and h.id > g.id and h.inicio < g.fin and g.inicio < h.fin join asesor a on a.id = g.asesor_id where not a.prueba and g.fecha >= ? order by 1", String.class, hoy));
        anota(xs, "DIAS_SIN_GUARDIA", supervision.sinGuardia().stream().map(f -> f.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))).toList());
        if (jdbc.queryForObject("select count(*) from asesor_reparto where participa", Integer.class) == 0) anota(xs, "SIN_EQUIPO", List.of("Nadie marcado")); return xs;
    }
    private static void anota(List<Map<String, Object>> xs, String que, List<String> son) { if (!son.isEmpty()) xs.add(Map.of("que", que, "total", son.size(), "son", son.stream().limit(30).toList())); }

    private static long n(Map<String, Object> r, String k) { return r.get(k) instanceof Number x ? x.longValue() : 0; }
    private static Timestamp ts(Instant i) { return Timestamp.from(i); }
    private static Instant en(ResultSet r, int i) throws SQLException { Timestamp t = r.getTimestamp(i); return t == null ? null : t.toInstant(); }
    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
    private static Instant max(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
}
