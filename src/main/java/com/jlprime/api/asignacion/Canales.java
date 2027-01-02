package com.jlprime.api.asignacion;

import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.*;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;

/**
 * Instagram, Messenger y los formularios de Meta: qué piden, de qué prospecto de 21Online son y si ya les contestó una persona. Solo lee Zernio: no contesta, no marca leído y no toca avisos ni cuentas.
 * A quién le toca lo decide Supervision, con las mismas reglas que a los de WhatsApp.
 */
@Component
public class Canales {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Canales.class);
    private static final Duration ATRAS = Duration.ofDays(7), AL_DIA = Duration.ofMinutes(15), HORA = Duration.ofHours(1), DIEZ = Duration.ofMinutes(10), RAPIDO = Duration.ofSeconds(15);
    /** shortcut: ocho conversaciones por vuelta, por el límite de Zernio que se comparte con Centurionsito; subirlo si se junta trabajo. */
    private static final int POR_VUELTA = 8; private static final String FORMULARIOS = "formularios";
    private final JdbcTemplate jdbc; private final Zernio zernio; private final Permiso permiso; private final Identificador cual; private final Control control; private final Simulador simulador; private final Operaciones robot; private final Repos.Asesores asesores; private final Datos d;
    private volatile Instant cuentas = Instant.EPOCH, formularios = Instant.EPOCH; private volatile String error;
    public Canales(JdbcTemplate jdbc, Zernio zernio, Permiso permiso, Identificador cual, Control control, Simulador simulador, Operaciones robot, Repos.Asesores asesores, Datos d) { this.jdbc = jdbc; this.zernio = zernio; this.permiso = permiso; this.cual = cual; this.control = control; this.simulador = simulador; this.robot = robot; this.asesores = asesores; this.d = d; }

    public void vuelta() {
        if (!permiso.faltan().isEmpty() || permiso.paroFijo() || control.detenido()) return;
        try { cuentas(); error = null; } catch (Zernio.Error e) { error = e.getMessage(); return; }
        for (var c : jdbc.queryForList("select cuenta, plataforma, desde from canal_lectura where cuenta <> ? order by cuenta", FORMULARIOS)) intenta((String) c.get("cuenta"), () -> cambios((String) c.get("cuenta"), (String) c.get("plataforma"), (String) c.get("desde")));
        for (var c : jdbc.queryForList("select id, cuenta, plataforma, persona, origen::text origen from canal_conversacion where por_leer order by leida_en nulls first, visto desc limit " + POR_VUELTA))
            try { mensajes(c); } catch (RuntimeException e) { LOG.warn("Canales: una conversación sin leer: {}", e instanceof Zernio.Error ? e.getMessage() : e.getClass().getSimpleName()); jdbc.update("update canal_conversacion set leida_en = ? where id = ?", ts(d.reloj.ahora()), c.get("id")); }       // se forma al final; las demás y los plazos siguen
        if (formularios.isBefore(d.reloj.ahora().minus(DIEZ))) { formularios = d.reloj.ahora(); intenta(FORMULARIOS, this::formularios); }
        unir(); if (control.activo("sombra") && Horario.abierto(d.reloj.mx())) atencion();
    }
    /** Lo que falla en una cuenta no detiene las demás, y se dice. */
    private void intenta(String cuenta, Runnable paso) {
        try { paso.run(); } catch (RuntimeException e) { String m = e instanceof Zernio.Error ? e.getMessage() : "Error interno (" + e.getClass().getSimpleName() + ")"; LOG.warn("Canales: {}", m); jdbc.update("update canal_lectura set error = ? where cuenta = ?", m, cuenta); }
    }
    /** Solo las del mismo perfil que el WhatsApp institucional. */
    private void cuentas() {
        if (cuentas.isAfter(d.reloj.ahora().minus(HORA))) return; String perfil = zernio.cuenta(permiso.cuenta()).path("profileId").asString(""), desde = d.reloj.ahora().minus(ATRAS).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
        for (JsonNode a : zernio.redes().path("data")) { String p = a.path("platform").asString(""); if (!perfil.isEmpty() && perfil.equals(a.path("profileId").asString("")) && List.of("facebook", "instagram").contains(p)) jdbc.update("insert into canal_lectura(cuenta, plataforma, nombre, desde) values (?, ?, ?, ?) on conflict (cuenta) do update set nombre = excluded.nombre", a.path("id").asString(""), p, a.path("username").asString(a.path("displayName").asString(null)), desde); }
        jdbc.update("insert into canal_lectura(cuenta, plataforma, nombre, desde) values (?, 'meta', 'Formularios de Meta', ?) on conflict do nothing", FORMULARIOS, desde); cuentas = d.reloj.ahora();
    }
    private void cambios(String cuenta, String plataforma, String desde) {
        String cursor = null;
        for (int i = 0; i < 10; i++) {
            JsonNode r = zernio.cambios(cuenta, desde, cursor);
            for (JsonNode x : r.path("data")) {
                String id = x.path("id").asString(""), quien = x.path("participantId").asString(""); if (id.isEmpty() || quien.isEmpty()) continue; JsonNode ref = x.path("referral");
                jdbc.update("insert into canal_conversacion(id, cuenta, plataforma, persona, nombre, usuario, origen, visto) values (?, ?, ?, ?, ?, ?, ?::jsonb, ?) on conflict (id) do update set nombre = coalesce(excluded.nombre, canal_conversacion.nombre), usuario = coalesce(excluded.usuario, canal_conversacion.usuario), origen = coalesce(excluded.origen, canal_conversacion.origen), por_leer = canal_conversacion.por_leer or canal_conversacion.visto is distinct from excluded.visto, visto = excluded.visto",
                    id, cuenta, plataforma, Objects.requireNonNullElse(Relaciones.identidad(quien), quien), x.path("participantName").asString(null), x.path("participantUsername").asString(null), ref.isObject() ? ref.toString() : null, x.path("updatedAt").asString("") + "|" + x.path("updatedTime").asString(""));
            }
            String sigue = r.at("/sync/nextUpdatedSince").asString(""); if (r.at("/meta/accountsFailed").asInt(0) > 0) throw new Zernio.Error("Zernio no pudo leer esa cuenta", 0, true); if (!sigue.isBlank()) jdbc.update("update canal_lectura set desde = ? where cuenta = ?", sigue, cuenta);
            cursor = r.at("/pagination/nextCursor").asString(""); if (!r.at("/pagination/hasMore").asBoolean(false) || cursor.isBlank()) break;
        }
        jdbc.update("update canal_lectura set leida_en = ?, error = null where cuenta = ?", ts(d.reloj.ahora()), cuenta);
    }
    private void mensajes(Map<String, Object> c) {
        String id = (String) c.get("id"), cuenta = (String) c.get("cuenta"); var ms = new ArrayList<JsonNode>(); zernio.mensajes(id, cuenta).path("data").forEach(ms::add); Collections.reverse(ms); Instant cliente = null, ya = d.reloj.ahora(); JsonNode origen = c.get("origen") == null ? null : new ObjectMapper().readTree((String) c.get("origen")); boolean primero = jdbc.queryForObject("select count(*) from canal_mensaje where conversacion = ?", Integer.class, id) == 0;
        for (JsonNode m : ms) {
            String k = m.path("id").asString(""), dir = m.path("direction").asString(""); Instant en = Optional.ofNullable(Relaciones.fecha(m.path("sentAt").asString(null))).or(() -> Optional.ofNullable(Relaciones.fecha(m.path("createdAt").asString(null)))).orElse(null); if (k.isEmpty() || en == null || !List.of("incoming", "outgoing").contains(dir)) continue;
            boolean suyo = dir.equals("incoming"); String autor = suyo ? "CLIENTE" : autor(m, cliente, en); if (suyo) cliente = en;
            if (jdbc.update("insert into canal_mensaje values (?, ?, ?, ?) on conflict do nothing", k, id, autor, ts(en)) == 0 || !suyo || en.isBefore(ya.minus(ATRAS))) continue;
            cual.anota("zc:" + k, id, (String) c.get("persona"), m.path("message").asString(""), meta(m, primero ? origen : null), c.get("plataforma").equals("facebook") ? "Facebook" : "Instagram", en, ya); primero = false;
        }
        jdbc.update("update canal_conversacion set por_leer = false, leida_en = ? where id = ?", ts(ya), id);
    }
    /** «api» es lo que se contesta desde Omnicanal; ahí no hay ningún bot nuestro. Lo que sale en segundos no lo escribió nadie con certeza, y sin dato Zernio pide no suponer. */
    static String autor(JsonNode m, Instant cliente, Instant en) {
        String via = m.path("sentVia").asString(null); if (via != null && Piloto.SIN_PERSONA.contains(via) || Piloto.saludo(m.path("message").asString(""))) return "SISTEMA"; if (via == null) return "DUDA";
        return !via.equals("human") && cliente != null && Duration.between(cliente, en).compareTo(RAPIDO) < 0 ? "DUDA" : "PERSONA";
    }
    /** El anuncio viene en el mensaje o, si no, en la conversación que abrió. */
    public static JsonNode meta(JsonNode m, JsonNode origen) {
        JsonNode x = m.path("metadata"); if (origen == null || x.path("referral").isObject() || !x.path("ad").isMissingNode()) return x; ObjectNode r = new ObjectMapper().createObjectNode(); ObjectNode ref = r.putObject("referral");
        ref.put("headline", origen.path("headline").asString("")); ref.put("body", origen.path("body").asString("")); ref.put("source_url", origen.path("sourceUrl").asString("")); ref.put("ref", origen.path("ref").asString("")); ref.put("source_id", origen.path("adId").asString("")); if (x.path("referredProduct").isObject()) r.set("referredProduct", x.path("referredProduct")); return r;
    }
    private void formularios() {
        String desde = jdbc.queryForObject("select desde from canal_lectura where cuenta = ?", String.class, FORMULARIOS), cursor = null; Instant ya = d.reloj.ahora();
        for (int i = 0; i < 5; i++) {
            JsonNode r = zernio.formularios(desde, cursor);
            for (JsonNode l : r.path("data")) {
                String quien = null, correo = null; for (var c : l.path("fields").properties()) { String v = c.getValue().isArray() ? c.getValue().path(0).asString("") : c.getValue().asString(""); if (c.getKey().toLowerCase().matches(".*(phone|tel|whats|cel|movil|móvil).*") && quien == null) quien = Relaciones.diez(v); if (v.contains("@") && correo == null) correo = Relaciones.identidad(v); }
                String k = l.path("leadgenId").asString(""); Instant en = Relaciones.fecha(l.path("createdTime").asString(null)); if (k.isEmpty() || en == null) continue; ObjectNode m = new ObjectMapper().createObjectNode(); m.putObject("ad").put("adId", l.path("adId").asString("")).put("name", l.path("formName").asString("")).put("campaignId", l.path("campaignId").asString(""));
                cual.anota("lead:" + k, null, quien != null ? quien : correo, "", m, "instagram".equals(l.path("publisherPlatform").asString("")) ? "Instagram" : "Facebook", en, ya);
            }
            cursor = r.at("/pagination/nextCursor").asString(""); if (!r.at("/pagination/hasMore").asBoolean(false) || cursor.isBlank()) break;
        }
        // Se vuelve a pedir la última hora: un formulario puede tardar en aparecer, y repetirlo no lo duplica.
        jdbc.update("update canal_lectura set desde = ?, leida_en = ?, error = null where cuenta = ?", ya.minus(HORA).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(), ts(ya), FORMULARIOS);
    }
    /** Por su identificador: dos personas pueden llamarse igual. El prospecto más reciente, si tiene varios. */
    private void unir() {
        jdbc.update("update canal_conversacion c set lead_key = x.llave from (select c.id, (select e.llave from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and identidades21(e.datos) @> array[c.persona] order by e.datos->>'OriginalEntryTimestamp' desc nulls last limit 1) llave from canal_conversacion c) x where x.id = c.id and x.llave is not null and x.llave is distinct from c.lead_key");
        // 21Online casi nunca da el identificador de estos canales. Entonces solo si coinciden la red, el nombre completo y la hora de un mensaje suyo, y no hay otro par posible.
        jdbc.update("update canal_conversacion c set lead_key = x.llave from (select c.id, e.llave, count(*) over (partition by c.id) suyos, count(*) over (partition by e.llave) otros from canal_conversacion c join espejo21 e on e.tipo = 'Lead' and e.retirado_en is null and identidades21(e.datos) = '{}' and lower(e.datos->>'ContactMedium') like case c.plataforma when 'facebook' then '%messenger' else 'instagram' end "
                + "and lower(regexp_replace(btrim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), '\\s+', ' ', 'g')) in (lower(regexp_replace(btrim(c.nombre), '\\s+', ' ', 'g')), lower(c.usuario)) where c.lead_key is null and not exists (select 1 from canal_conversacion q where q.lead_key = e.llave) "
                + "and exists (select 1 from canal_mensaje m where m.conversacion = c.id and m.autor = 'CLIENTE' and m.en between (e.datos->>'OriginalEntryTimestamp')::timestamptz - interval '15 minutes' and (e.datos->>'OriginalEntryTimestamp')::timestamptz + interval '15 minutes')) x where x.id = c.id and x.suyos = 1 and x.otros = 1");
    }

    // ---- Atención
    /**
     * Los mismos plazos que en WhatsApp: corren desde que 21Online lo muestra con su asesor hasta el primer mensaje de una persona. Solo si se está viendo la conversación al día; si no se sabe quién contestó, no se afirma nada.
     * Vencido, el robot lo pasa a quien sigue; mientras no pueda, Dirección lo cambia. A quien ya era su cliente no se le quita. No son faltas.
     */
    private void atencion() {
        Instant ya = d.reloj.ahora();
        for (var x : esperan(ya))
            try { vence(x, ya); } catch (RuntimeException e) { LOG.warn("Canales: un plazo sin revisar: {}", e.getClass().getSimpleName()); }
    }
    private List<Map<String, Object>> esperan(Instant ya) {
        return jdbc.queryForList("select a.id, a.lead_key, a.entro_en, a.actual_key, a.regla, a.toca_key = a.actual_key toca, c.plataforma, coalesce((select max(v.visto_en) from espejo21_cambio v where v.tipo = 'Lead' and v.llave = a.lead_key and v.campo = 'RESPONSABLE'), a.entro_en) desde, k.aceptado_en, k.no_puede_en, (select count(*) from canal_vencido v where v.asignacion_id = a.id) vueltas "
                + "from asignacion a cross join piloto_control z join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key and e.retirado_en is null and e.datos->>'AssignedMemberKey' = a.actual_key join canal_conversacion c on c.lead_key = a.lead_key and not c.por_leer join canal_lectura l on l.cuenta = c.cuenta and l.error is null and l.leida_en > ? left join asesor s on s.externo_id = a.actual_key and not s.prueba left join ficha_canal k on k.lead_key = a.lead_key and k.asesor_id = s.id "
                + "where a.entro_en >= greatest(z.canales_desde, ?::timestamptz) and lower(coalesce(e.datos->>'Stage', '')) in ('', 'nuevo', 'unassigned') and not exists (select 1 from canal_mensaje m join canal_conversacion q on q.id = m.conversacion where q.lead_key = a.lead_key and m.autor in ('PERSONA','DUDA') and m.en > a.entro_en - interval '1 hour') and not exists (select 1 from canal_vencido v where v.asignacion_id = a.id and v.miembro = a.actual_key) order by a.id limit 50", ts(ya.minus(AL_DIA)), ts(ya.minus(Duration.ofDays(3)))).stream().filter(x -> !d.historico(((Timestamp) x.get("entro_en")).toInstant())).toList();
    }
    /** Minutos que lleva y que tiene cada prospecto con su plazo corriendo, para la televisión. */
    public Map<String, long[]> plazos() {
        Map<String, long[]> m = new HashMap<>(); if (!control.activo("sombra")) return m; Instant ya = d.reloj.ahora(); for (var x : esperan(ya)) m.put((String) x.get("lead_key"), mide(x, ya)); return m;
    }
    private long[] mide(Map<String, Object> x, Instant ya) {
        long id = ((Number) x.get("id")).longValue(); String de = (String) x.get("actual_key"); boolean toca = Boolean.TRUE.equals(x.get("toca")); Instant desde = ((Timestamp) x.get("desde")).toInstant(), corre = Horario.reloj(desde);
        long total = d.numero(toca && Decisor.CAPTADOR.equals(x.get("regla")) ? "captador_minutos" : "guardia_minutos"), van = Horario.minutos(corre, ya);
        if (!corre.equals(desde)) total *= 1 + jdbc.queryForList("select entro_en from asignacion where actual_key = ? and id < ? and entro_en > ?", Timestamp.class, de, id, ts(desde.minus(Duration.ofDays(4)))).stream().filter(t -> Horario.reloj(t.toInstant()).equals(corre) && !t.toInstant().equals(corre)).count();       // lo de anoche, en orden y con sus minutos cada uno
        if (x.get("aceptado_en") != null) { long v = Horario.minutos(Horario.reloj(((Timestamp) x.get("aceptado_en")).toInstant()), ya), t = d.numero("atender_minutos"); if (t - v > total - van) { van = v; total = t; } }
        return new long[]{van, total};
    }
    private void vence(Map<String, Object> x, Instant ya) {
        long id = ((Number) x.get("id")).longValue(); String de = (String) x.get("actual_key"), lead = (String) x.get("lead_key"); boolean toca = Boolean.TRUE.equals(x.get("toca")), propio = toca && Decisor.SU_ASESOR.equals(x.get("regla")), no = x.get("no_puede_en") != null;
        long[] p = mide(x, ya); long van = p[0], total = p[1];
        if (!no && van < total || !propio && !Horario.guardias(d.reloj.mx())) return;       // sin guardia no hay quien releve: sigue con la siguiente
        if (jdbc.update("insert into canal_vencido values (?, ?, ?) on conflict do nothing", id, de, ts(ya)) == 0) return;
        var pasaron = new HashSet<>(jdbc.queryForList("select a.id from canal_vencido v join asesor a on a.externo_id = v.miembro and not a.prueba where v.asignacion_id = ?", Long.class, id)); Asesor s = propio ? null : simulador.releva(pasaron, 0).orElse(null); String quien = jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ?", String.class, de).stream().filter(Objects::nonNull).findFirst().orElse("Su asesor");
        boolean solo = s != null && robot.relevar(lead, de, s.externoId, "canal " + id + "/" + x.get("vueltas"), null); String m = quien + (no ? " avisó que no puede atender" : " no ha contestado en " + total + " minutos") + " a un prospecto de " + (x.get("plataforma").equals("facebook") ? "Messenger" : "Instagram") + ". " + (propio ? "Ya era su cliente: no se le quita, decide Dirección" : s == null ? "No hay nadie de guardia que lo releve: decide Dirección" : "Le toca a " + s.nombre + (solo ? ": Salvia pidió el cambio al robot, sin confirmar en 21Online" : ": cámbienlo en el Pipeline de 21Online"));
        Supervision.evento(jdbc, d, id, "PLAZO_VENCIDO", m, "sistema"); d.aviso("CANAL_SIN_ATENDER", m + ". Está en Control de asignaciones, caso " + id);
    }

    // ---- Para Dirección
    Map<String, Object> ver(int dias) {
        Timestamp desde = ts(d.reloj.ahora().minus(Duration.ofDays(dias))); var m = new LinkedHashMap<String, Object>(); m.put("falta", !permiso.faltan().isEmpty() ? "Zernio no está configurado" : error);
        m.put("cuentas", jdbc.queryForList("select l.plataforma, l.nombre, l.leida_en, l.error, (select count(*) from canal_conversacion c where c.cuenta = l.cuenta) conversaciones, (select count(*) from canal_conversacion c where c.cuenta = l.cuenta and c.lead_key is not null) unidas, (select count(*) from canal_conversacion c where c.cuenta = l.cuenta and c.por_leer) por_leer from canal_lectura l order by l.plataforma, l.nombre"));
        m.put("mensajes", jdbc.queryForList("select c.plataforma, m.autor, count(*) total from canal_mensaje m join canal_conversacion c on c.id = m.conversacion where m.en >= ? group by 1, 2 order by 1, 2", desde));
        m.put("formularios", jdbc.queryForObject("select count(*) from zernio_evento where id like 'lead:%' and dicho_en >= ?", Long.class, desde));
        m.put("llegaron", jdbc.queryForList("select coalesce(a.canal, 'Sin dato') canal, count(*) total, count(*) filter (where a.propiedad_id is not null) con_propiedad, count(a.asesor_id) decididos, count(*) filter (where a.certeza = 'ALTA') comprobados, count(*) filter (where a.asesor_id is not null and a.toca_key = a.actual_key) con_quien_toca, count(*) filter (where a.actual_key is null) sin_asesor, count(*) filter (where exists (select 1 from canal_conversacion c where c.lead_key = a.lead_key) or w.hay) conversacion, count(*) filter (where exists (select 1 from canal_conversacion c join canal_mensaje m on m.conversacion = c.id where c.lead_key = a.lead_key and m.autor = 'PERSONA' and m.en > a.entro_en) or w.persona) atendidos, "
            + "count(*) filter (where exists (select 1 from canal_vencido v where v.asignacion_id = a.id)) vencidos, count(*) filter (where exists (select 1 from ficha_canal k join salida s on s.id = k.salida_id where k.lead_key = a.lead_key and s.estado in ('ENVIADA','ENTREGADA','LEIDA')) or w.ficha) fichas from asignacion a "
            + "left join lateral (select true hay, bool_or(exists (select 1 from piloto_mensaje m where m.caso_id = c.id and m.autor = 'PERSONA' and m.en > a.entro_en)) persona, bool_or(exists (select 1 from aviso_asesor v join salida s on s.id = v.salida_id where v.caso_id = c.id and v.en > a.entro_en and s.estado in ('ENVIADA','ENTREGADA','LEIDA'))) ficha from espejo21 e join piloto_caso c on not c.simulado and right(c.telefono, 10) = any(e.telefonos) where e.tipo = 'Lead' and e.llave = a.lead_key having count(*) > 0) w on true where a.entro_en >= ? group by 1 order by 2 desc", desde));
        m.put("fichas", jdbc.queryForList("select k.id, k.en, k.cambio, x.nombre asesor, coalesce(s.estado, 'SIN_ENVIAR') estado, coalesce(s.error, k.error) error, k.aceptado_en, k.no_puede_en from ficha_canal k join asesor x on x.id = k.asesor_id left join salida s on s.id = k.salida_id order by k.id desc limit 30")); return m;
    }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }
}
