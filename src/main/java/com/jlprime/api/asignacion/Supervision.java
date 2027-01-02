package com.jlprime.api.asignacion;

import com.jlprime.api.asignacion.Decisor.*;
import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Compara a quién le dio 21Online cada prospecto nuevo con a quién le tocaba. Solo lee allá; aquí guarda la decisión, sus pruebas y lo que fue pasando. */
@Component
public class Supervision {
    private static final Logger LOG = LoggerFactory.getLogger(Supervision.class);
    /** De pie: todavía puede cambiar por sí solo. Lo demás solo se mueve si 21Online cambia. */
    static final String NUEVA = "select e.llave from espejo21 e left join asignacion a on a.lead_key = e.llave where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'ContactMedium', '') <> 'Manual' and (e.datos->>'OriginalEntryTimestamp')::timestamptz >= ? and (a.id is null or a.huella is distinct from ";
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Control control; private final Relaciones relaciones; private final Espejo21 espejo; private final Robot robot; private final Entradas21 entradas; private final Datos d; private final Recibidos recibidos; private final Identificador cual;
    private final Repos.Asesores asesores; private final Repos.Propiedades propiedades; private final Repos.Guardias guardias; private final ObjectMapper json = new ObjectMapper();
    public Supervision(JdbcTemplate jdbc, TransactionTemplate tx, Control control, Relaciones relaciones, Espejo21 espejo, Robot robot, Entradas21 entradas, Datos d, Repos.Asesores asesores, Repos.Propiedades propiedades, Repos.Guardias guardias, Recibidos recibidos, Identificador cual) {
        this.recibidos = recibidos; this.cual = cual;
        this.jdbc = jdbc; this.tx = tx; this.control = control; this.relaciones = relaciones; this.espejo = espejo; this.robot = robot; this.entradas = entradas; this.d = d; this.asesores = asesores; this.propiedades = propiedades; this.guardias = guardias;
    }
    record Prospecto(String llave, String nombre, String medio, Instant entro, String responsable, String propiedad, List<String> ids) { }

    public void vuelta() {
        if (control.detenido()) return; if (control.activo("prioritario") && control.hayCupo()) espejo.prospectos();
        if (control.activo("sombra")) { revisar(); calendario(); cual.verifica(); } 
    }
    /** Lo que escribe en 21Online, aparte: el navegador tarda y no debe frenar la comparación. */
    public void robot() { if (control.detenido()) return; robot.vuelta(); entradas.vuelta(); }
    /** Lo que se dijo de un anuncio (n) solo vale para quien escribió (z) entre sus fechas. */
    static final String VALE = " and (n.desde is null or (z.dicho_en at time zone 'America/Mexico_City')::date >= n.desde) and (n.hasta is null or (z.dicho_en at time zone 'America/Mexico_City')::date <= n.hasta) ";
    static final String HUELLA = "md5(concat_ws('|', e.datos->>'AssignedMemberKey', '#', e.datos->>'InterestListingKey', '#', (select count(*) from zernio_evento z where z.telefono = any(identidades21(e.datos)) and (z.clave is not null or z.dudas is null or z.confianza is not null) and z.dicho_en between (e.datos->>'OriginalEntryTimestamp')::timestamptz - interval '1 hour' and (e.datos->>'OriginalEntryTimestamp')::timestamptz + interval '1 hour'), '#', (select string_agg(coalesce(n.propiedad_id::text, (select '+' || string_agg(x.propiedad_id::text, '+' order by x.propiedad_id) from anuncio_propiedad x where x.anuncio_id = n.id)), ',' order by z.id) from zernio_evento z join anuncio n on n.id = z.anuncio" + VALE + "where z.telefono = any(identidades21(e.datos)) and z.dicho_en between (e.datos->>'OriginalEntryTimestamp')::timestamptz - interval '1 hour' and (e.datos->>'OriginalEntryTimestamp')::timestamptz + interval '1 hour'), '#', (select max(p.id) from asignacion_propiedad p where p.asignacion_id = a.id and p.que in ('CONFIRMADA','CORREGIDA'))))";
    /** Con qué se decidió, aparte de lo que diga 21Online del prospecto: guardias y ausencias de ese día, bajas, propiedad, captadora y reglas. */
    static final String CONTEXTO = "md5(concat_ws('|', ?::text, '#', (select string_agg(concat_ws(',', g.asesor_id, g.inicio, g.fin), ';' order by g.inicio, g.id) from guardia g where g.fecha = a.turno), '#', (select string_agg(concat_ws(',', r.asesor_id, r.participa, a.turno between r.ausente_desde and coalesce(r.ausente_hasta, 'infinity'::date)), ';' order by r.asesor_id) from asesor_reparto r), '#', (select string_agg(m.llave, ',' order by m.llave) from espejo21 m where m.tipo = 'Member' and (m.retirado_en is not null or m.datos->>'MemberStatus' <> 'Active') and coalesce((m.datos->>'DeactivationTimestamp')::timestamptz <= a.entro_en, true)), '#', (select concat_ws(',', p.id, p.captador_id, p.estado) from propiedad p where p.id = a.propiedad_id)))";
    /** Si cambia el contexto, se revisa lo de los últimos dos meses, desde el corte, que no haya resuelto una persona ni esté en curso. */
    private static final String OTRO = " or a.estado in ('INFORMACION_INSUFICIENTE','REQUIERE_REVISION','EJECUCION_NO_DISPONIBLE','ASIGNACION_CORRECTA') and a.entro_en >= greatest(?::timestamptz, ?::timestamptz) and a.contexto is distinct from " + CONTEXTO;
    private String reglas() { return String.join(",", Decisor.VERSION, d.ajuste("captador_tope_dia"), d.ajuste("cartera_meses"), control.valor("reparto_nuevo")); }
    public int revisar() {
        Instant desde = control.desde().orElse(null); if (desde == null) return 0; int n = 0; retirados();
        for (String k : jdbc.queryForList(NUEVA + HUELLA + OTRO + ") order by e.modificado limit 200", String.class, Timestamp.from(desde), Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(60))), Timestamp.from(d.corte()), reglas())) try { evaluar(k); n++; } catch (RuntimeException e) { LOG.warn("Asignación sin evaluar: {}", e.getClass().getSimpleName()); }
        // Los que esperaban responsable cambian de categoría solo porque pasó el tiempo.
        for (String k : jdbc.queryForList("select lead_key from asignacion where categoria in ('PENDIENTE','SINCRONIZACION') and entro_en < ? order by entro_en limit 200", String.class, Timestamp.from(d.reloj.ahora().minus(Categoria.ESPERA)))) try { evaluar(k); } catch (RuntimeException e) { LOG.warn("Asignación sin evaluar: {}", e.getClass().getSimpleName()); }
        return n;
    }

    /** Lo fusionado o borrado allá ya no se puede corregir: sale de pendientes. Si vuelve a aparecer, se decide otra vez. */
    private void retirados() {
        for (Long id : jdbc.queryForList("update asignacion a set estado = 'CANCELADO', detalle = 'Ya no aparece en 21Online', resuelto_en = ?, huella = null where a.estado in ('INFORMACION_INSUFICIENTE','EJECUCION_NO_DISPONIBLE','REQUIERE_REVISION') and exists (select 1 from espejo21 e where e.tipo = 'Lead' and e.llave = a.lead_key and e.retirado_en is not null) returning a.id", Long.class, Timestamp.from(d.reloj.ahora()))) evento(id, "CANCELADO", "Ya no aparece en 21Online: lo borraron o lo unieron con otro", "21Online");
    }
    /** Se puede repetir las veces que haga falta: hay un solo registro por prospecto. */
    public void evaluar(String llave) { tx.executeWithoutResult(t -> {
        jdbc.query("select pg_advisory_xact_lock(hashtext(?))", r -> { }, "asignacion:" + llave); Prospecto p = prospecto(llave); if (p == null || p.entro == null) return; Timestamp ya = Timestamp.from(d.reloj.ahora());
        var filas = jdbc.queryForList("select id, estado, actual_key, toca_key, decision->'validos' validos, huella, (select count(*) from asignacion_propiedad x where x.asignacion_id = a.id) props, propiedad_id from asignacion a where lead_key = ? for update", llave); Map<String, Object> era = filas.isEmpty() ? null : filas.getFirst();
        Long id = era == null ? null : ((Number) era.get("id")).longValue(); if (era != null && List.of("PENDIENTE_EJECUCION", "ASIGNANDO", "VERIFICANDO").contains(era.get("estado"))) return;      // lo está moviendo el ejecutor
        Interes interes = interes(p, id); Decision x = Decisor.decidir(hechos(p, interes, llave), new Reglas(d.numero("captador_tope_dia"), true));
        String inicial = era == null ? inicial(p) : null, antes = era == null ? null : (String) era.get("actual_key"); boolean espera = p.responsable == null && Duration.between(p.entro, d.reloj.ahora()).compareTo(Categoria.ESPERA) < 0, coincide = p.responsable != null && x.validos().contains(p.responsable), cambio = era != null && !Objects.equals(antes, p.responsable);
        String estado = switch (x.que()) { case OFICINA, DIRECCION -> "REQUIERE_REVISION"; case REVISAR, ESPERAR -> "INFORMACION_INSUFICIENTE"; case ASIGNAR -> espera || x.certeza() != Certeza.ALTA ? "INFORMACION_INSUFICIENTE" : coincide ? cambio ? "RESPONSABLE_CONFIRMADO" : "ASIGNACION_CORRECTA" : cambio && antes != null ? "CAMBIO_RESPONSABLE_DETECTADO" : seFue(x.externo()) ? "REQUIERE_REVISION" : "EJECUCION_NO_DISPONIBLE"; };
        if (era != null && !cambio && (coincide && "RESPONSABLE_CONFIRMADO".equals(era.get("estado")) || CAMBIOS.contains(era.get("estado")))) estado = (String) era.get("estado");      // si alguien lo cambió, se respeta
        String detalle = espera ? "Acaba de llegar: 21Online todavía no le pone asesora" : switch (estado) { case "EJECUCION_NO_DISPONIBLE" -> "Le toca a " + x.quien() + ". Cámbienlo en el Pipeline de 21Online: por ahora solo lo puede hacer una persona"; case "INFORMACION_INSUFICIENTE" -> x.que() == Que.ASIGNAR ? (coincide ? "Coincide con lo que se sabe" : "Con lo que se sabe le tocaría a " + x.quien()) + ", pero " + x.faltan().getFirst().substring(0, 1).toLowerCase() + x.faltan().getFirst().substring(1) : x.motivo(); case "CAMBIO_RESPONSABLE_DETECTADO" -> "Cambió de responsable en 21Online: se respeta. No se sabe si fue una persona o una regla de allá"; case "CAMBIO_MANUAL_CONFIRMADO" -> "Una persona ya lo atiende: no se toca"; case "REQUIERE_REVISION" -> x.que() == Que.ASIGNAR ? "Le tocaba a " + x.quien() + ", que ya no está en la oficina: decide la oficina" : x.motivo(); default -> x.motivo(); };
        String primero = era == null ? inicial : jdbc.queryForObject("select coalesce(inicial_key, ?) from asignacion where id = ?", String.class, p.responsable, id);      // la primera que se vio, aunque se la hayan puesto después de llegar
        Boolean acerto = x.que() == Que.ASIGNAR && x.certeza() == Certeza.ALTA && primero != null ? x.validos().contains(primero) : null, justo = acerto == null || !acerto ? acerto : Boolean.valueOf(primero.equals(x.externo())); boolean ligada = ligadaAlLlegar(p);      // acerto: podía recibirlo; justo: además era a quien le tocaba
        Clase clase = Clase.de(x, acerto, primero, ligada, p.medio != null && p.medio.matches("(?i).*(whatsapp|messenger|facebook|instagram).*"), control.repartoNuevo(p.entro), interes.captador());
        Categoria cat = Categoria.de(new Categoria.Hechos(x, acerto, clase, p.responsable, p.responsable != null && jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Member' and llave = ?", Integer.class, p.responsable) > 0, coincide, p.medio, interes.que() != Casa.NINGUNA, ligada, cambio && antes != null || era != null && movido(id), !Horario.guardias(p.entro.atZone(Horario.ZONA)), x.descartados().stream().anyMatch(y -> y.porque().startsWith("Lo atendió antes") && y.quien().equals(nombre(primero))),
            Duration.between(p.entro, d.reloj.ahora()), leidoDespues(p.entro.plus(Categoria.ESPERA)), repetido(p)));
        Propiedad casa = interes.clave() == null ? null : propiedades.porClave(interes.clave()).orElse(null); String decision = json.writeValueAsString(x);
        if (id == null) { id = jdbc.queryForObject("insert into asignacion(lead_key, estado, entro_en, detectado_en, canal, inicial_key) values (?, ?, ?, ?, ?, ?) returning id", Long.class, llave, estado, Timestamp.from(p.entro), ya, p.medio, inicial); evento(id, "DETECTADO", "Llegó a 21Online" + (p.medio == null ? "" : " por " + p.medio) + (inicial == null ? ", sin asesor" : " y se le dio a " + nombre(inicial)), "sistema"); }
        jdbc.update("update asignacion set estado = ?, evaluado_en = ?, verificado_en = ?, resuelto_en = case when ? in ('ASIGNACION_CORRECTA','RESPONSABLE_CONFIRMADO','CAMBIO_RESPONSABLE_DETECTADO','CAMBIO_MANUAL_CONFIRMADO') then coalesce(resuelto_en, ?) end, propiedad_id = ?, propiedad_de = ?, regla = ?, certeza = ?, actual_key = ?, toca_key = ?, asesor_id = ?, captador_id = ?, motivo = ?, decision = ?::jsonb, acerto = ?, detalle = ?, clase = ?, porque = ?, propiedad_estado = ?, inicial_key = ?, categoria = ?, motivos = string_to_array(?, ','), justo = ?, turno = ?, acerto_original = case when decision_original is null then ? else acerto_original end, decision_original = coalesce(decision_original, ?::jsonb) where id = ?",
            estado, ya, ya, estado, ya, casa == null ? null : casa.id, interes.evidencia(), x.regla(), x.certeza().name(), p.responsable, x.externo(), x.asesorId(), interes.captador() == null ? null : interes.captador().id(), x.motivo(), decision, acerto, detalle, clase.clase(), clase.porque(), p.propiedad != null ? "VINCULADA_21" : interes.clave() != null ? "SOLO_SALVIA" : "SIN_PROPIEDAD", primero, cat.principal(), String.join(",", cat.motivos()), justo, java.sql.Date.valueOf(turno(p.entro).toLocalDate()), acerto, decision, id);
        if (p.propiedad != null && jdbc.queryForObject("select count(*) from asignacion_propiedad where asignacion_id = ? and que = 'VINCULADA_21' and clave = ?", Integer.class, id, p.propiedad) == 0) propiedad(id, p.propiedad, "VINCULADA_21", "La puso 21Online en el prospecto", "21Online");
        jdbc.update("update asignacion a set huella = (select " + HUELLA + " from espejo21 e where e.tipo = 'Lead' and e.llave = a.lead_key), contexto = " + CONTEXTO + " where a.id = ?", reglas(), id);
        if (cambio) evento(id, "CAMBIO", "En 21Online pasó de " + nombre(antes) + " a " + nombre(p.responsable), "21Online");
        if (era == null || !estado.equals(era.get("estado")) || !Objects.equals(era.get("toca_key"), x.externo())) evento(id, "DECISION", x.quien() + ": " + x.motivo() + ". " + detalle, "sistema");
    }); }

    static final List<String> CAMBIOS = List.of("CAMBIO_RESPONSABLE_DETECTADO", "CAMBIO_MANUAL_CONFIRMADO");
    private static ZonedDateTime turno(Instant entro) { ZonedDateTime t = entro.atZone(Horario.ZONA); return Horario.guardias(t) ? t : Horario.abre(t); }
    private boolean seFue(String miembro) { return miembro == null || jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Member' and llave = ? and retirado_en is null and datos->>'MemberStatus' = 'Active'", Integer.class, miembro) == 0; }
    /** Ya había pasado de una persona a otra. Recibir a la primera no es un cambio. */
    private boolean movido(long id) { return jdbc.queryForObject("select count(*) from asignacion a join espejo21_cambio c on c.tipo = 'Lead' and c.llave = a.lead_key and c.campo = 'RESPONSABLE' and nullif(c.antes, '') is not null where a.id = ?", Integer.class, id) > 0; }
    private boolean leidoDespues(Instant t) { return jdbc.queryForObject("select count(*) from espejo21_estado where tipo = 'Lead' and bien_en >= ?", Integer.class, Timestamp.from(t)) > 0; }
    /** Otro prospecto abierto con el mismo teléfono y casi al mismo tiempo. Es una sospecha: una persona puede tener varios legítimos. */
    private boolean repetido(Prospecto p) { return !p.ids.isEmpty() && jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Lead' and retirado_en is null and identidades21(datos) @> array[?]::text[] and llave <> ? and coalesce(datos->>'Stage', '') not like 'Cerrado%' and (datos->>'OriginalEntryTimestamp')::timestamptz between ? and ?", Integer.class, p.ids.getFirst(), p.llave, Timestamp.from(p.entro.minus(Duration.ofDays(7))), Timestamp.from(p.entro.plus(Duration.ofDays(7)))) > 0; }

    /** El responsable con el que apareció por primera vez, aunque ya lo hayan cambiado. */
    private String inicial(Prospecto p) { var xs = jdbc.query("select antes from espejo21_cambio where tipo = 'Lead' and llave = ? and campo = 'RESPONSABLE' order by id limit 1", (r, i) -> Optional.ofNullable(r.getString(1)), p.llave); return xs.isEmpty() ? p.responsable : xs.getFirst().orElse(p.responsable); }
    /** Si la ligaron después, 21Online no la tenía al repartir. */
    private boolean ligadaAlLlegar(Prospecto p) { var xs = jdbc.query("select antes from espejo21_cambio where tipo = 'Lead' and llave = ? and campo = 'PROPIEDAD' order by id limit 1", (r, i) -> Optional.ofNullable(vacio(r.getString(1))), p.llave); return xs.isEmpty() ? p.propiedad != null : xs.getFirst().isPresent(); }
    private Prospecto prospecto(String llave) {
        return jdbc.query("select datos->>'FirstName', datos->>'ContactMedium', datos->>'OriginalEntryTimestamp', datos->>'AssignedMemberKey', datos->>'InterestListingKey', identidades21(datos) from espejo21 where tipo = 'Lead' and llave = ? and retirado_en is null",
            (r, i) -> new Prospecto(llave, r.getString(1), r.getString(2), Relaciones.fecha(r.getString(3)), vacio(r.getString(4)), vacio(r.getString(5)), List.of((String[]) r.getArray(6).getArray())), llave).stream().findFirst().orElse(null);
    }

    /** Lo que confirmó una persona, lo que escribió el cliente o lo que ligó 21Online. Si se contradicen, no se adivina. */
    private Interes interes(Prospecto p, Long id) {
        if (id != null) { var a = jdbc.queryForList("select clave, que from asignacion_propiedad where asignacion_id = ? and que in ('CONFIRMADA','CORREGIDA') order by id desc limit 1", id); if (!a.isEmpty()) return casa(p, (String) a.getFirst().get("clave"), "La confirmó una persona de la oficina"); }
        record Dicho(String clave, String como) { }
        List<Dicho> xs = p.ids.isEmpty() ? List.of() : jdbc.query("select coalesce(z.clave, q.clave), case when z.clave is null or z.origen = 'ANUNCIO' then 'Llegó de un anuncio de esa propiedad' when z.origen = 'PRODUCTO' then 'La tocó en el catálogo de WhatsApp' when z.origen = 'OPCION' then 'Eligió una de las que se le mandaron' else 'El cliente la pidió en su mensaje' end from zernio_evento z left join anuncio n on n.id = z.anuncio" + VALE + "left join propiedad q on q.id = n.propiedad_id where z.telefono = any(?) and coalesce(z.clave, q.clave) is not null and z.dicho_en between ? and ? order by z.dicho_en, z.id", (r, i) -> new Dicho(r.getString(1), r.getString(2)), (Object) p.ids.toArray(String[]::new), Timestamp.from(p.entro.minus(Duration.ofHours(1))), Timestamp.from(p.entro.plus(Duration.ofHours(1))));
        Dicho x = xs.isEmpty() ? null : xs.getFirst(); String dijo = x == null ? null : x.clave;
        List<String> varias = varias(p); if (varias.size() > 1) return new Interes(Casa.VARIAS, String.join(", ", varias), null, null, sinVer(p) ? "No se ve si ya lo atendía una persona cuando pidió la segunda" : null);
        if (dijo != null && p.propiedad != null && !misma(dijo, p.propiedad)) return new Interes(Casa.AMBIGUA, null, null, null, "El cliente pidió la " + dijo + " y 21Online ligó la " + p.propiedad);
        if (dijo != null) return casa(p, dijo, x.como); if (p.propiedad != null) return casa(p, p.propiedad, "La ligó 21Online");
        String promueve = p.ids.isEmpty() ? null : jdbc.queryForObject("select string_agg(distinct regexp_replace(q.clave, '--\\d+$', ''), ', ') from zernio_evento z join anuncio n on n.id = z.anuncio" + VALE + "join anuncio_propiedad x on x.anuncio_id = n.id join propiedad q on q.id = x.propiedad_id where z.telefono = any(?) and z.dicho_en between ? and ?", String.class, (Object) p.ids.toArray(String[]::new), Timestamp.from(p.entro.minus(Duration.ofHours(1))), Timestamp.from(p.entro.plus(Duration.ofHours(1))));
        return promueve == null ? Interes.NADA : new Interes(Casa.AMBIGUA, null, null, null, "Llegó de un anuncio que promueve varias propiedades: " + promueve + ". Falta preguntarle cuál");
    }
    /**
     * Las distintas que pidió siendo cliente nuevo: antes de que lo atendiera una persona. Lo que pida después no cambia a su responsable.
     * Nombrar dos en un mensaje es pedir las dos; lo que solo se parece a lo que describió no cuenta.
     */
    private List<String> varias(Prospecto p) {
        if (p.ids.isEmpty() || d.historico(p.entro)) return List.of(); String[] ids = p.ids.toArray(String[]::new); Timestamp hasta = Timestamp.from(atendido(p).filter(t -> t.isBefore(p.entro.plus(Duration.ofHours(1)))).orElse(p.entro.plus(Duration.ofHours(1))));
        var vistas = new LinkedHashMap<Object, String>();
        for (String k : jdbc.queryForList("select k from zernio_evento z left join anuncio n on n.id = z.anuncio" + VALE + "left join propiedad q on q.id = n.propiedad_id cross join lateral unnest(case when coalesce(z.clave, q.clave) is not null then array[coalesce(z.clave, q.clave)] when z.confianza = 'BAJA' and z.dudas like 'Nombra varias%' then z.candidatas end) k where z.telefono = any(?) and z.dicho_en between ? and ? order by z.dicho_en, z.id", String.class, (Object) ids, Timestamp.from(p.entro.minus(Duration.ofHours(1))), hasta)) vistas.putIfAbsent(propiedades.porClave(k).<Object>map(x -> x.id).orElse(corta(k).toLowerCase()), corta(k));
        return List.copyOf(vistas.values());
    }
    /** Las pidió en mensajes distintos y Salvia no ve esa conversación: pudo contestarle alguien entre uno y otro. */
    private boolean sinVer(Prospecto p) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select not exists (select 1 from canal_conversacion where lead_key = ?) and not exists (select 1 from piloto_caso where not simulado and right(telefono, 10) = any(?)) and not exists (select 1 from zernio_evento where telefono = any(?) and dudas like 'Nombra varias%' and dicho_en between ? and ?)", Boolean.class, p.llave, p.ids.toArray(String[]::new), p.ids.toArray(String[]::new), Timestamp.from(p.entro.minus(Duration.ofHours(1))), Timestamp.from(p.entro.plus(Duration.ofHours(1)))));
    }
    /** Cuándo le contestó una persona, si consta. */
    private Optional<Instant> atendido(Prospecto p) {
        return Optional.ofNullable(jdbc.queryForObject("select least((select min(m.en) from canal_mensaje m join canal_conversacion c on c.id = m.conversacion where c.lead_key = ? and m.autor in ('PERSONA','DUDA') and m.en >= ?), (select min(m.en) from piloto_mensaje m join piloto_caso c on c.id = m.caso_id where not c.simulado and right(c.telefono, 10) = any(?) and m.autor = 'PERSONA' and m.en >= ?))", Timestamp.class, p.llave, Timestamp.from(p.entro), p.ids.toArray(String[]::new), Timestamp.from(p.entro))).map(Timestamp::toInstant);
    }
    private static String corta(String c) { return c.replaceAll("--\\d+$", ""); }
    private boolean misma(String a, String b) { return corta(a).equalsIgnoreCase(corta(b)) || propiedades.porClave(a).flatMap(x -> propiedades.porClave(b).filter(y -> y.id.equals(x.id))).isPresent(); }
    private Interes casa(Prospecto p, String clave, String evidencia) {
        Propiedad x = propiedades.porClave(clave).filter(q -> !q.prueba).orElse(null); if (x == null) return new Interes(Casa.DESCONOCIDA, clave, null, null, evidencia);
        return new Interes(Casa.PROPIA, corta(clave).equalsIgnoreCase(corta(x.clave)) ? clave : corta(x.clave), x.estado, x.captadorId == null ? null : asesores.findById(x.captadorId).filter(a -> !a.prueba).map(a -> persona(a, p)).orElse(null), evidencia);
    }

    private Hechos hechos(Prospecto p, Interes interes, String llave) {
        ZonedDateTime turno = turno(p.entro); var r = relaciones.antes(p.ids, p.entro, llave, d.diasDeCartera(p.entro)); var dudas = new ArrayList<String>();
        Asesor suyo = r.miembro() == null ? null : asesores.findAll().stream().filter(a -> !a.prueba && r.miembro().equals(a.externoId)).findFirst().orElse(null);
        Relacion previa = r.lazo() == Lazo.INSUFICIENTE ? new Relacion(Lazo.INSUFICIENTE, null, false, r.evidencia(), List.of()) : suyo == null ? Relacion.NADA : new Relacion(r.lazo(), persona(suyo, p), false, r.evidencia(), r.otros().stream().map(this::nombre).toList());
        if (p.ids.isEmpty()) dudas.add("El prospecto no trae teléfono, correo ni identificador: no se puede saber si ya era cliente");
        if (interes.que() == Casa.VARIAS && interes.evidencia() != null) dudas.add(interes.evidencia());
        if (interes.que() == Casa.NINGUNA) { String duda = describio(p); if (duda != null) dudas.add(duda); else if (sinTexto(p)) dudas.add("No se ve si su mensaje pedía una propiedad"); }
        return new Hechos(true, Solicitud.NORMAL, previa, interes, Set.of(), hayGuardias(turno.toLocalDate()), () -> guardias.findByFechaOrderByInicioAscIdAsc(turno.toLocalDate()).stream().filter(g -> !turno.toLocalTime().isBefore(g.inicio) && turno.toLocalTime().isBefore(g.fin)).map(g -> g.asesorId).distinct().map(asesores::findById).flatMap(Optional::stream).filter(a -> !a.prueba).map(a -> persona(a, p)).toList(), () -> equipo(p), dudas);
    }
    /** Habló de una propiedad sin nombrarla: se dice cuáles podrían ser, nunca se decide por eso. */
    private String describio(Prospecto p) { return p.ids.isEmpty() ? null : jdbc.queryForList("select dudas from zernio_evento where telefono = any(?) and confianza in ('MEDIA','BAJA') and dudas is not null and dicho_en between ? and ? order by confianza = 'MEDIA' desc, dicho_en limit 1", String.class, (Object) p.ids.toArray(String[]::new), Timestamp.from(p.entro.minus(Duration.ofHours(1))), Timestamp.from(p.entro.plus(Duration.ofHours(1)))).stream().findFirst().orElse(null); }
    /** La API no trae el mensaje. Si Zernio avisó de esa persona y no pidió propiedad, entonces sí se sabe. */
    private boolean sinTexto(Prospecto p) { return p.ids.isEmpty() || jdbc.queryForObject("select count(*) from zernio_evento where telefono = any(?) and dudas is null and dicho_en between ? and ?", Integer.class, (Object) p.ids.toArray(String[]::new), Timestamp.from(p.entro.minus(Duration.ofHours(1))), Timestamp.from(p.entro.plus(Duration.ofHours(1)))) == 0; }
    /** Un día sin una sola guardia es un calendario incompleto, no una decisión. */
    private boolean hayGuardias(LocalDate f) { return !guardias.findByFechaOrderByInicioAscIdAsc(f).isEmpty(); }
    /** Quienes marcó Dirección; si no ha marcado a nadie, quienes el directorio dice que reciben clientes, igual que al relevar. */
    private List<Persona> equipo(Prospecto p) { var xs = jdbc.queryForList("select asesor_id from asesor_reparto where participa", Long.class); if (xs.isEmpty()) xs = jdbc.queryForList("select id from asesor where recibe and not prueba and externo_id is not null and whatsapp_validado_en is not null", Long.class); return xs.isEmpty() ? null : asesores.findAllById(xs).stream().filter(a -> !a.prueba).map(a -> persona(a, p)).toList(); }
    /**
     * Cómo estaba el día que llegó ese prospecto, no hoy. Aquí manda 21Online: estar activo allá. Una cuenta apagada en Salvia no cuenta; una ausencia anotada, sí.
     * Cuenta lo que de verdad recibió antes de este caso (21Online lo tiene a su nombre) o lo que ya se está moviendo hacia ella; una recomendación que nadie siguió no gasta su tope.
     */
    private Persona persona(Asesor a, Prospecto p) {
        Timestamp entro = Timestamp.from(p.entro); java.sql.Date f = java.sql.Date.valueOf(turno(p.entro).toLocalDate()); boolean hoy = !seFue(a.externoId);
        boolean activo = hoy || a.externoId != null && jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Member' and llave = ? and (datos->>'DeactivationTimestamp')::timestamptz > ?", Integer.class, a.externoId, entro) > 0;
        var no = jdbc.queryForList("select case when participa is false then 'No participa en el reparto' else 'Ausente en esa fecha' end from asesor_reparto where asesor_id = ? and (participa is false or ausente_desde is not null and ? between ausente_desde and coalesce(ausente_hasta, 'infinity'::date))", String.class, a.id, f); String porque = !activo ? "No está activo en 21Online" : !no.isEmpty() ? no.getFirst() : d.descansa(a.id, turno(p.entro).toInstant()) ? "Estaba en un descanso" : null;
        String como = porque != null ? porque : !hoy ? "Estaba activo cuando llegó; ya no lo está" : p.entro.isBefore(d.reloj.ahora().minus(Duration.ofDays(1))) ? "Activo en 21Online hoy: no hay historial de ese día" : "Activo en 21Online";
        Instant desde = p.entro.atZone(Horario.ZONA).toLocalDate().atStartOfDay(Horario.ZONA).toInstant(); var yo = new ArrayList<>(p.ids); yo.add(p.llave);
        long abiertos = a.externoId == null ? 0 : jdbc.queryForObject("select count(*) from espejo21 where tipo = 'Lead' and llave <> ? and retirado_en is null and datos->>'AssignedMemberKey' = ? and coalesce(datos->>'Stage', '') not like 'Cerrado%'", Long.class, p.llave, a.externoId);
        return new Persona(a.id, a.externoId, a.nombre, porque == null, porque == null, porque, como, recibidos.de(a, true, desde, p.entro, yo), recibidos.de(a, false, desde, p.entro, yo), abiertos, null);
    }
    public String nombre(String miembro) { return miembro == null ? "nadie" : jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ?", String.class, miembro).stream().filter(Objects::nonNull).findFirst().orElse("alguien que ya no está en el equipo"); }

    Propiedad delInventario(String clave) { return propiedades.porClave(clave).filter(x -> !x.prueba).orElseThrow(() -> new IllegalArgumentException("Esa clave no está en el inventario")); }
    /** Una persona dice cuál es la propiedad correcta. No toca 21Online. */
    public void corregir(long id, String clave, String evidencia, String quien) {
        Propiedad p = delInventario(clave); String k = jdbc.queryForList("select lead_key from asignacion where id = ?", String.class, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Ese caso no existe"));
        tx.executeWithoutResult(t -> { propiedad(id, p.clave, "CORREGIDA", evidencia, quien); evento(id, "PROPIEDAD", "Se indicó que le interesa la " + p.clave + ": " + evidencia, quien); }); evaluar(k);
    }
    private void propiedad(long id, String clave, String que, String evidencia, String quien) { jdbc.update("insert into asignacion_propiedad(asignacion_id, propiedad_id, clave, que, evidencia, quien, en) values (?, ?, ?, ?, ?, ?, ?)", id, propiedades.porClave(clave).map(x -> x.id).orElse(null), clave, que, evidencia, quien, Timestamp.from(d.reloj.ahora())); }
    void evento(long id, String tipo, String texto, String quien) { evento(jdbc, d, id, tipo, texto, quien); }
    static void evento(JdbcTemplate jdbc, Datos d, long id, String tipo, String texto, String quien) { jdbc.update("insert into asignacion_evento(asignacion_id, tipo, texto, quien, en) values (?, ?, ?, ?, ?)", id, tipo, texto, quien, Timestamp.from(d.reloj.ahora())); }

    /** Los días que faltan por cubrir en las próximas dos semanas. */
    public List<LocalDate> sinGuardia() { LocalDate hoy = d.reloj.mx().toLocalDate(); return hoy.datesUntil(hoy.plusDays(15)).filter(f -> !Horario.cerrado(f) && !hayGuardias(f)).toList(); }
    private void calendario() { var xs = sinGuardia(); if (xs.isEmpty() || !xs.getFirst().isBefore(d.reloj.mx().toLocalDate().plusDays(4))) d.resolver("GUARDIAS_INCOMPLETAS"); else d.alertaDelDia("GUARDIAS_INCOMPLETAS", "No hay guardias capturadas en Salvia para el " + xs.getFirst().format(java.time.format.DateTimeFormatter.ofPattern("d/MM/yyyy")) + ": ese día no se podrá saber a quién le tocan los clientes"); }
    private static String vacio(String s) { return s == null || s.isBlank() ? null : s; }
}
