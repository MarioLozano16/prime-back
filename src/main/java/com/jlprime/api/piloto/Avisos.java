package com.jlprime.api.piloto;

import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * La ficha del prospecto al WhatsApp de su asesor, cuando 21Online ya lo muestra con él. Sale por el número interno, nunca por el institucional: así no crea prospectos ni conversaciones de clientes.
 * Fuera de las 24 horas va la plantilla aprobada, con lo esencial; al tocar «Ver ficha completa» llega todo con los PDF. No es un asistente: a lo demás contesta que atiendan en Omnicanal.
 */
@Component
public class Avisos {
    public static final String USO = "FICHA"; private static final Duration QUIETO = Duration.ofMinutes(2), ENTRE = Duration.ofMinutes(10), ABIERTA = Duration.ofHours(24); private static final int CAMBIOS = 3, PDFS = 3;
    static final Map<String, String> PLANTILLAS = Map.of("ASIGNACION", "ficha_prospecto_asignado", "REASIGNACION", "ficha_prospecto_guardia", "ACTUALIZACION", "ficha_prospecto_cambio", "PARCIAL", "ficha_prospecto_asignado");
    /** Con «Acepto» y «No disponible». Mientras Meta las revisa salen las de arriba, y los botones van al abrir la ficha. */
    static final Map<String, String> CON_BOTONES = Map.of("ASIGNACION", "ficha_prospecto_asignado_v2", "REASIGNACION", "ficha_prospecto_guardia_v2");
    private static final Map<String, String> TITULOS = Map.of("ASIGNACION", "*NUEVO PROSPECTO ASIGNADO*", "REASIGNACION", "🔄 *PROSPECTO REASIGNADO — GUARDIA*", "ACTUALIZACION", "*CAMBIOS EN TU PROSPECTO*", "PARCIAL", "*LO QUE SE SABE DE TU PROSPECTO*");
    private static final Set<String> SUYO = Set.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_ENVIADA", "NOTIFICACION_CONFIRMADA");
    private record Media(String id, Instant hasta) { }
    private final JdbcTemplate jdbc; private final Piloto piloto; private final Canalizador canalizador; private final Simulador simulador; private final Permiso permiso; private final Repos.Asesores asesores; private final Repos.Salidas salidas; private final Repos.Propiedades propiedades;
    private final Ficha ficha; private final Whatsapp wa; private final Datos d; private final TransactionTemplate tx; private final Map<String, Media> subidos = new ConcurrentHashMap<>();
    public Avisos(JdbcTemplate jdbc, Piloto piloto, Canalizador canalizador, Simulador simulador, Permiso permiso, Repos.Asesores asesores, Repos.Salidas salidas, Repos.Propiedades propiedades, Ficha ficha, Whatsapp wa, Datos d, TransactionTemplate tx) { this.jdbc = jdbc; this.piloto = piloto; this.canalizador = canalizador; this.simulador = simulador; this.permiso = permiso; this.asesores = asesores; this.salidas = salidas; this.propiedades = propiedades; this.ficha = ficha; this.wa = wa; this.d = d; this.tx = tx; }

    // ---------- Encendido ----------
    public Instant desde() { return jdbc.queryForObject("select fichas_desde from piloto_control", (r, i) -> r.getTimestamp(1) == null ? null : r.getTimestamp(1).toInstant()); }
    /** Por qué no puede salir nada; null si todo está listo. El número institucional jamás sirve para esto. */
    public String falta() {
        if (!wa.listo()) return "WhatsApp interno sin configurar en Render"; String n = wa.numero(); if (n == null) return "Meta todavía no confirma cuál es el número interno";
        return permiso.institucional(n) ? "El número configurado es el institucional: no se usa para avisos internos" : null;
    }
    public void encender(boolean si) { if (si && falta() != null) throw new IllegalArgumentException(falta()); jdbc.update("update piloto_control set fichas_desde = ?", si ? Piloto.ts(d.reloj.ahora()) : null); }

    // ---------- Lo que toca avisar ----------
    private record Toca(long caso, int prueba, Long asesor, String estado, String motivo, int relevos, Instant asignado) { }
    private static final String TOCA = "select k.caso_id, k.prueba, k.asesor_id, k.estado, k.motivo, cardinality(k.relevados) relevos, k.asignado_en from piloto_canalizacion k join piloto_caso c on c.id = k.caso_id and c.prueba = k.prueba where ";
    private static Toca toca(java.sql.ResultSet r, int i) throws java.sql.SQLException { return new Toca(r.getLong("caso_id"), r.getInt("prueba"), (Long) r.getObject("asesor_id"), r.getString("estado"), r.getString("motivo"), r.getInt("relevos"), r.getTimestamp("asignado_en") == null ? null : r.getTimestamp("asignado_en").toInstant()); }
    public void vuelta() {
        Instant desde = desde(); if (desde == null || falta() != null || piloto.paro() || !Horario.abierto(d.reloj.mx())) return;        // de noche espera: a las 9:00 sale si todavía le toca
        List<Toca> tocan = jdbc.query(TOCA + "not c.simulado and c.estado = 'ENTREGADO' and k.asesor_id is not null and k.asignado_en >= ? and k.estado = any(?) order by exists(select 1 from aviso_asesor a where a.caso_id = k.caso_id and a.prueba = k.prueba and a.asesor_id = k.asesor_id and a.salida_id is not null and a.tipo <> 'COORDINAR'), k.asignado_en desc limit 50", Avisos::toca, Piloto.ts(desde), SUYO.toArray(String[]::new)).stream().sorted(Comparator.comparing(Toca::asignado)).toList();        // primero los que no tienen ficha: los viejos no les quitan su lugar
        // Lo que se juntó con la oficina cerrada llega en un solo mensaje por persona, en orden.
        tocan.stream().filter(t -> !Horario.abierto(t.asignado.atZone(Horario.ZONA)) && !Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from aviso_asesor where caso_id = ? and prueba = ? and asesor_id = ? and tipo <> 'COORDINAR')", Boolean.class, t.caso, t.prueba, t.asesor))).collect(Collectors.groupingBy(Toca::asesor, LinkedHashMap::new, Collectors.toList())).values().stream().filter(x -> x.size() > 1).forEach(x -> bien(() -> lista(x)));
        for (Toca t : tocan) bien(() -> uno(t)); canales(desde); for (var e : canalizador.esperando()) bien(() -> recuerda(e));
        // Una persona contestó antes de que terminara el perfil: a quien 21Online lo tiene le sirve lo que ya se sabe.
        for (Long id : jdbc.queryForList("select c.id from piloto_caso c where not c.simulado and c.estado = 'HUMANO' and c.telefono is distinct from ? and c.humano_en >= ? and (c.perfil ?? 'operacion' or c.perfil ?? 'zonas' or c.perfil ?? 'confirmadas') and not exists (select 1 from aviso_asesor a where a.caso_id = c.id and a.prueba = c.prueba and a.salida_id is not null and a.tipo <> 'COORDINAR') order by c.humano_en limit 20", Long.class, permiso.telefono(), Piloto.ts(d.reloj.ahora().minus(PARCIAL).isAfter(desde) ? d.reloj.ahora().minus(PARCIAL) : desde))) bien(() -> parcial(id));
    }
    private static void bien(Runnable x) { try { x.run(); } catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(Avisos.class).error("Ficha a asesor: falló un caso: {}", e.getClass().getSimpleName()); } }
    private static final Duration PARCIAL = Duration.ofHours(1);
    private void parcial(long id) { Piloto.Caso c = piloto.caso(id); Asesor a = tieneEn21(c); if (a != null) crea(c, parcial(c, a.id), "PARCIAL", huella(c), 0, "sistema"); }
    private static Toca parcial(Piloto.Caso c, Long asesor) { return new Toca(c.id(), c.prueba(), asesor, "ATENCION_HUMANA", "21Online", 0, null); }
    private Asesor tieneEn21(Piloto.Caso c) { Object k = canalizador.en21(c.telefono()).get("clave"); return k == null ? null : asesores.findAll().stream().filter(a -> !a.prueba && k.equals(a.externoId)).findFirst().orElse(null); }
    private void lista(List<Toca> ts) {
        Asesor a = asesores.findById(ts.getFirst().asesor).orElseThrow(); if (impide(a) != null || !wa.aprobada("lista_leads_asesor")) return;        // va cada uno por su lado, con su error si lo hay
        tx.executeWithoutResult(z -> {
            var ids = new ArrayList<Long>(); var nombres = new ArrayList<String>(); Instant ya = d.reloj.ahora();
            for (Toca t : ts) { Piloto.Caso c = piloto.caso(t.caso); if (deDireccion(c)) continue; var x = jdbc.queryForList("insert into aviso_asesor(caso_id, prueba, asesor_id, tipo, huella, quien, en) values (?,?,?,?,?,'sistema',?) on conflict do nothing returning id", Long.class, t.caso, t.prueba, t.asesor, t.relevos > 0 ? "REASIGNACION" : "ASIGNACION", huella(c), Piloto.ts(ya)); if (!x.isEmpty()) { ids.add(x.getFirst()); nombres.add(nombre(c)); } }
            if (ids.isEmpty()) return; String n = limpio(String.join(", ", nombres), 200);
            Salida s = pon(ids.getFirst(), a.whatsapp, a, "PLANTILLA", "Tienes " + ids.size() + " clientes de anoche: " + n + ". Atiéndelos en ese orden; tienes 10 minutos para cada uno.", Map.of("plantilla", "lista_leads_asesor", "parametros", List.of("" + ids.size(), n), "botones", Map.of("lista:" + ids.getFirst(), "Acepto los leads")), 720);
            for (Long id : ids) jdbc.update("update aviso_asesor set salida_id = ?, telefono = ? where id = ?", s.id, a.whatsapp, id);
        });
    }
    private static String nombre(Piloto.Caso c) { Object n = c.perfil().get("nombre"); return limpio(n != null ? n.toString() : c.contacto() != null ? c.contacto() : "termina en " + c.telefono().substring(c.telefono().length() - 4), 40); }
    /** Solo a quien ya recibió la ficha y no ha contestado. Si 21Online o el cliente ya se movieron, no sale. */
    private void recuerda(Canalizador.Entrega e) {
        var p = canalizador.corre(e); int tocan = (int) Arrays.stream(d.numeros(e.motivo().equals(Simulador.CAPTO) ? "captador_recordatorios" : "guardia_recordatorios")).filter(m -> p.van() >= m).count(); if (tocan <= e.recordatorios() || p.van() >= p.total()) return;
        Long id = jdbc.queryForList("select a.id from aviso_asesor a join salida s on s.id = a.salida_id where a.caso_id = ? and a.prueba = ? and a.asesor_id = ? and a.tipo in ('ASIGNACION','REASIGNACION') and s.estado in ('ENVIADA','ENTREGADA','LEIDA') order by a.id desc limit 1", Long.class, e.caso(), e.prueba(), e.asesorId()).stream().findFirst().orElse(null); Asesor a = asesores.findById(e.asesorId()).orElseThrow();
        if (id == null || impide(a) != null || !wa.aprobada("recordatorio_lead") || jdbc.update("update piloto_canalizacion set recordatorios = ? where id = ? and recordatorios < ?", tocan, e.id(), tocan) == 0) return; String n = nombre(piloto.caso(e.caso())); long quedan = p.total() - p.van();
        pon(id, a.whatsapp, a, "PLANTILLA", n + " sigue esperando. Quedan " + quedan + " minutos.", Map.of("plantilla", "recordatorio_lead", "parametros", List.of(n, "" + quedan), "botones", botones(id)), 5); piloto.evento(e.caso(), "RECORDATORIO", "Se le recordó a " + a.nombre + ": quedan " + quedan + " minutos");
    }
    private static Map<String, String> botones(long id) { return Map.of("acepta:" + id, "Acepto el lead", "nopuede:" + id, "No disponible"); }
    /** Le interesó también una propiedad que captó otra persona: se entera, sin datos del cliente. */
    private void coordina(Piloto.Caso c, Toca t) {
        if (t.relevos > 0 || deDireccion(c) || !wa.aprobada("aviso_segunda_propiedad")) return;
        for (Propiedad p : simulador.confirmadas(c)) {
            Asesor a = p.captadorId == null || p.captadorId.equals(t.asesor) ? null : asesores.findById(p.captadorId).orElse(null); if (a == null || a.prueba || impide(a) != null) continue; String k = Recomendador.clave(p);
            tx.executeWithoutResult(z -> { var x = jdbc.queryForList("insert into aviso_asesor(caso_id, prueba, asesor_id, tipo, huella, quien, en) values (?,?,?,'COORDINAR',?,'sistema',?) on conflict do nothing returning id", Long.class, c.id(), t.prueba, a.id, k, Piloto.ts(d.reloj.ahora())); if (!x.isEmpty()) jdbc.update("update aviso_asesor set salida_id = ?, telefono = ? where id = ?", d.alInterno(a, "aviso_segunda_propiedad", List.of(k), "Un cliente que ya tiene asesor preguntó también por tu propiedad " + k + ". Lo atiende su mismo asesor.").id, a.whatsapp, x.getFirst()); });
        }
    }
    private void uno(Toca t) {
        Piloto.Caso c = piloto.caso(t.caso); coordina(c, t); String huella = huella(c), tipo = t.relevos > 0 ? "REASIGNACION" : "ASIGNACION"; Instant ya = d.reloj.ahora();
        var antes = jdbc.queryForList("select tipo, huella, en, salida_id from aviso_asesor where caso_id = ? and prueba = ? and asesor_id = ? and tipo <> 'COORDINAR' order by id desc", t.caso, t.prueba, t.asesor);
        var sinSalir = antes.stream().filter(x -> x.get("salida_id") == null).findFirst().orElse(null);
        if (sinSalir != null) tipo = (String) sinSalir.get("tipo");       // faltaba algo (validarlo, la plantilla): sale en cuanto se arregla
        else if (!antes.isEmpty()) {
            if (antes.stream().anyMatch(x -> huella.equals(x.get("huella"))) || antes.stream().filter(x -> x.get("tipo").equals("ACTUALIZACION")).count() >= CAMBIOS || ((java.sql.Timestamp) antes.getFirst().get("en")).toInstant().isAfter(ya.minus(ENTRE))) return;
            if (!Boolean.TRUE.equals(jdbc.queryForObject("select max(en) < ? from piloto_mensaje where caso_id = ?", Boolean.class, Piloto.ts(ya.minus(QUIETO)), c.id()))) return; tipo = "ACTUALIZACION";
        }
        crea(c, t, tipo, sinSalir != null ? (String) sinSalir.get("huella") : huella, 0, "sistema");
    }
    /** Solo lo que cambia el trabajo del asesor. Una aclaración menor no manda otro mensaje. */
    private static String huella(Piloto.Caso c) {
        Map<String, Object> p = c.perfil(); var cita = c.cita() == null ? Map.<String, Object>of() : c.cita();
        String t = String.join("|", String.join(",", Recomendador.lista(p.get("confirmadas"))), p.get("operacion") + "", p.get("tipo_inmueble") + "", p.get("presupuesto") + "", cita.get("estado") + "", cita.get("lugar") + "", cita.get("cuando") + "");
        return UUID.nameUUIDFromBytes(t.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
    /** Dirección la manda o la repite. Con el teléfono de prueba le llega a Dirección, no al asesor. */
    public void aMano(long caso, String quien) {
        if (desde() == null) throw new IllegalArgumentException("Las fichas a asesores están apagadas"); if (falta() != null) throw new IllegalArgumentException(falta());
        Piloto.Caso c = piloto.caso(caso); if (c.simulado()) throw new IllegalArgumentException("El ensayo no sale de Salvia"); Toca t = jdbc.query(TOCA + "c.id = ?", Avisos::toca, caso).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Todavía no se sabe a quién le toca"));
        if (!deDireccion(c) && !loTiene(t, c, true)) throw new IllegalArgumentException("21Online todavía no lo muestra con quien toca: no se le avisa");
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from aviso_asesor a left join salida s on s.id = a.salida_id where a.caso_id = ? and a.salida_id is not null and (s.estado in ('PENDIENTE','ENVIANDO') or a.en > ?))", Boolean.class, caso, Piloto.ts(d.reloj.ahora().minus(QUIETO))))) throw new IllegalArgumentException("Se acaba de mandar: espere dos minutos para repetirla");
        String tipo = t.relevos > 0 ? "REASIGNACION" : "ASIGNACION", huella = huella(c); int n = jdbc.queryForObject("select count(*) from aviso_asesor where caso_id = ? and prueba = ? and asesor_id is not distinct from ? and tipo = ? and huella = ? and salida_id is not null", Integer.class, caso, t.prueba, t.asesor, tipo, huella);
        String no = crea(c, t, tipo, huella, n, quien); if (no != null) throw new IllegalArgumentException(no);
    }
    /** Se anota una sola vez por prospecto, asesor, tipo y versión: un reinicio no la repite. Devuelve por qué no salió. */
    private String crea(Piloto.Caso c, Toca t, String tipo, String huella, int reenvio, String quien) {
        return tx.execute(z -> {
            jdbc.update("insert into aviso_asesor(caso_id, prueba, asesor_id, tipo, huella, reenvio, quien, en) values (?,?,?,?,?,?,?,?) on conflict do nothing", c.id(), t.prueba, t.asesor, tipo, huella, reenvio, quien, Piloto.ts(d.reloj.ahora()));
            var f = jdbc.queryForList("select id, error from aviso_asesor where caso_id = ? and prueba = ? and asesor_id is not distinct from ? and tipo = ? and huella = ? and reenvio = ? and salida_id is null for update", c.id(), t.prueba, t.asesor, tipo, huella, reenvio).stream().findFirst().orElse(null); if (f == null) return null; long id = (Long) f.get("id");
            Asesor a = t.asesor == null ? null : asesores.findById(t.asesor).orElseThrow(); String tel = deDireccion(c) ? diez(permiso.telefono()) : a == null ? null : a.whatsapp, no = deDireccion(c) ? null : impide(a);
            boolean libre = no == null && abierta(tel), conBotones = CON_BOTONES.containsKey(tipo) && wa.aprobada(CON_BOTONES.get(tipo)); String plantilla = conBotones ? CON_BOTONES.get(tipo) : PLANTILLAS.get(tipo); if (no == null && !libre && !wa.aprobada(plantilla)) no = "Meta todavía no aprueba la plantilla «" + plantilla + "»";
            if (no != null) { if (!no.equals(f.get("error"))) { jdbc.update("update aviso_asesor set error = ? where id = ?", no, id); d.urgente("ASISTENTE_FICHA", "No salió la ficha de un prospecto para " + (a == null ? "su asesor" : a.nombre) + ": " + no + "."); } return no; }
            var x = campos(c, t, tipo); Salida s;
            if (libre) { s = pon(id, tel, a, "TEXTO", completa(x, tipo), Map.of(), 720); adjuntos(id, tel, a, c); pregunta(id, tel, a, tipo); }
            else { var b = new HashMap<String, String>(conBotones ? botones(id) : Map.of()); b.put("ficha:" + id, "Ver ficha completa"); s = pon(id, tel, a, "PLANTILLA", corta(x, tipo), Map.of("plantilla", plantilla, "parametros", parametros(x), "botones", b), 720); }
            jdbc.update("update aviso_asesor set salida_id = ?, telefono = ?, error = null, en = ?, completa_en = ? where id = ?", s.id, tel, Piloto.ts(d.reloj.ahora()), libre ? Piloto.ts(d.reloj.ahora()) : null, id); return null;
        });
    }
    private Salida pon(long aviso, String tel, Asesor a, String tipo, String cuerpo, Map<String, Object> extra, int venceMin) { return pon("aviso", aviso, tel, a, tipo, cuerpo, extra, venceMin); }
    private Salida pon(String de, long id, String tel, Asesor a, String tipo, String cuerpo, Map<String, Object> extra, int venceMin) {
        var s = new Salida(); var x = new HashMap<String, Object>(extra); x.put(de, id); s.para = "ASESOR"; s.telefono = tel; s.asesorId = a == null ? null : a.id; s.tipo = tipo; s.cuerpo = cuerpo; s.uso = USO; s.extra = x; s.automatica = true; s.creadaEn = d.reloj.ahora(); s.noAntes = s.creadaEn; s.venceEn = s.creadaEn.plusSeconds(venceMin * 60L); return salidas.saveAndFlush(s);
    }
    private void pregunta(long id, String tel, Asesor a, String tipo) { if (CON_BOTONES.containsKey(tipo)) pon(id, tel, a, "BOTONES", "¿Puedes atenderlo?", Map.of("botones", botones(id)), 720); }
    /** Solo las que eligió, no lo que se le mostró. */
    private void adjuntos(long aviso, String tel, Asesor a, Piloto.Caso c) { for (Propiedad p : simulador.confirmadas(c).stream().limit(PDFS).toList()) pon(aviso, tel, a, "DOCUMENTO", p.titulo + ". Clave " + Recomendador.clave(p), Map.of("propiedad", p.id, "nombre", Ficha.nombre(p)), 720); }

    // ---------- Instagram, Messenger, formularios y portales ----------
    static final String CANAL = "ficha_prospecto_canal";
    /** Lo que no pasó por Centurionsito: al asesor que 21Online muestra, cuando ya se asentó. Si cambia de manos, al nuevo. */
    private void canales(Instant desde) {
        Instant ya = d.reloj.ahora(), dia = ya.minus(Duration.ofDays(4));
        for (var f : jdbc.queryForList("select a.lead_key, a.entro_en, x.id asesor, exists(select 1 from ficha_canal p where p.lead_key = a.lead_key and p.asesor_id <> x.id and p.salida_id is not null) cambio from asignacion a cross join piloto_control z join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key and e.retirado_en is null join asesor x on x.externo_id = e.datos->>'AssignedMemberKey' and not x.prueba where a.entro_en >= greatest(?::timestamptz, z.canales_desde) and a.entro_en < ? and lower(coalesce(e.datos->>'Stage', '')) in ('', 'nuevo', 'unassigned') "
                + "and not exists (select 1 from ficha_canal k where k.lead_key = a.lead_key and k.asesor_id = x.id and k.salida_id is not null) and not exists (select 1 from canal_conversacion c join canal_mensaje m on m.conversacion = c.id where c.lead_key = a.lead_key and m.autor = 'PERSONA' and m.en > a.entro_en) and not exists (select 1 from piloto_caso c join piloto_mensaje m on m.caso_id = c.id where not c.simulado and right(c.telefono, 10) = any(e.telefonos) and m.en > a.entro_en - interval '1 day') order by exists(select 1 from ficha_canal k where k.lead_key = a.lead_key and k.asesor_id = x.id), a.entro_en",
                Piloto.ts(dia.isAfter(desde) ? dia : desde), Piloto.ts(ya.minusSeconds(180))).stream().filter(f -> { Instant t = ((java.sql.Timestamp) f.get("entro_en")).toInstant(); return t.plus(ABIERTA).isAfter(ya) || !d.historico(t) && Horario.reloj(t).plus(ABIERTA).isAfter(ya); }).limit(20).toList()) bien(() -> canal((String) f.get("lead_key"), (Long) f.get("asesor"), (Boolean) f.get("cambio")));
    }
    private void canal(String lead, Long asesor, boolean cambio) {
        tx.executeWithoutResult(z -> {
            jdbc.update("insert into ficha_canal(lead_key, asesor_id, cambio, en) values (?, ?, ?, ?) on conflict do nothing", lead, asesor, cambio, Piloto.ts(d.reloj.ahora())); var f = jdbc.queryForList("select id, error from ficha_canal where lead_key = ? and asesor_id = ? and salida_id is null for update", lead, asesor).stream().findFirst().orElse(null); if (f == null) return;
            long id = (Long) f.get("id"); Asesor a = asesores.findById(asesor).orElseThrow(); String no = impide(a); boolean libre = no == null && abierta(a.whatsapp); if (no == null && !libre && !wa.aprobada(CANAL)) no = "Meta todavía no aprueba la plantilla «" + CANAL + "»"; if (no != null) { jdbc.update("update ficha_canal set error = ? where id = ?", no, id); return; }
            var x = datosCanal(lead, a); String texto = textoCanal(x); var b = Map.of("canal_si:" + id, "Acepto el lead", "canal_no:" + id, "No disponible"); Salida s = pon("canal", id, a.whatsapp, a, libre ? "TEXTO" : "PLANTILLA", texto, libre ? Map.of() : Map.of("plantilla", CANAL, "parametros", x, "botones", b), 720); if (libre) pon("canal", id, a.whatsapp, a, "BOTONES", "¿Puedes atenderlo?", Map.of("botones", b), 720);
            jdbc.update("update ficha_canal set salida_id = ?, error = null, en = ? where id = ?", s.id, Piloto.ts(d.reloj.ahora()), id);
        });
    }
    /** En el orden de la plantilla. Lo que no se sabe se dice, no se supone. */
    private List<String> datosCanal(String lead, Asesor a) {
        var x = jdbc.queryForMap("select nullif(trim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), '') nombre, coalesce(a.canal, 'Sin dato') canal, (telefonos21(e.datos))[1] telefono, (select i from unnest(identidades21(e.datos)) i where i like '%@%' limit 1) correo, a.regla, a.toca_key = ? toca, a.propiedad_id, a.propiedad_de, c.plataforma, coalesce(c.nombre, c.usuario) alla, (select z.anuncio_nombre from zernio_evento z where z.telefono = any(identidades21(e.datos)) and z.anuncio_nombre is not null order by z.dicho_en desc limit 1) anuncio, (select z.dudas from zernio_evento z where z.telefono = any(identidades21(e.datos)) and z.confianza is not null and z.clave is null order by z.dicho_en desc limit 1) duda "
            + "from asignacion a join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key left join lateral (select plataforma, nombre, usuario from canal_conversacion where lead_key = a.lead_key order by visto desc limit 1) c on true where a.lead_key = ?", a.externoId, lead);
        Propiedad p = x.get("propiedad_id") == null ? null : propiedades.findById((Long) x.get("propiedad_id")).orElse(null); String tel = (String) x.get("telefono"), correo = (String) x.get("correo"), red = "facebook".equals(x.get("plataforma")) ? "Messenger" : "instagram".equals(x.get("plataforma")) ? "Instagram" : null, regla = Boolean.TRUE.equals(x.get("toca")) ? String.valueOf(x.get("regla")) : "";
        String n = x.get("nombre") != null ? (String) x.get("nombre") : x.get("alla") != null ? (String) x.get("alla") : "Sin nombre todavía", contacto = java.util.stream.Stream.of(tel == null ? null : "+52" + tel, correo).filter(Objects::nonNull).collect(Collectors.joining(", "));
        return List.of(limpio(a.nombre.split(" ")[0], 30), limpio(n, 60), limpio(x.get("canal") + (x.get("anuncio") == null ? "" : ", anuncio «" + x.get("anuncio") + "»"), 120), contacto.isEmpty() ? "No ha dejado teléfono ni correo" : limpio(contacto, 90), red != null ? "Está en tu Bandeja Omnicanal, por " + red : "Búscalo por su nombre en tu Pipeline de 21Online",
            p == null ? "No se sabe cuál le interesa" : limpio(p.zona + ", clave " + Recomendador.clave(p) + ", " + (p.precioOculto ? "precio no público" : Recomendador.precio(p)) + (x.get("propiedad_de") == null ? "" : ". " + x.get("propiedad_de")), 200), limpio(x.get("duda") != null ? (String) x.get("duda") : "Sin perfilar todavía", 150),
            regla.equals("SU_ASESOR") ? "Ya era tu cliente" : regla.equals("CAPTADOR") ? "Eres el asesor responsable de la propiedad" : regla.equals("GUARDIA") ? "Te corresponde por guardia" : "21Online lo muestra contigo", (tel == null && correo == null ? "teléfono, " : "") + (p == null ? "propiedad, " : "") + "presupuesto y forma de pago", red != null ? "Contestarle desde la Bandeja Omnicanal" : "Escribirle o llamarle y registrar el contacto en 21Online");
    }
    private String textoCanal(List<String> x) { String t = wa.texto(CANAL); for (int i = x.size(); i > 0; i--) t = t.replace("{{" + i + "}}", x.get(i - 1)); return t; }
    /** 21Online lo sigue mostrando con esa persona y su WhatsApp es el validado. */
    private String impedimentoCanal(Salida s) {
        Asesor a = asesores.findById(s.asesorId).orElse(null); if (impide(a) != null) return impide(a); if (!a.whatsapp.equals(s.telefono)) return "Cambió el WhatsApp de " + a.nombre;
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from ficha_canal k join espejo21 e on e.tipo = 'Lead' and e.llave = k.lead_key and e.retirado_en is null where k.id = ? and k.asesor_id = ? and e.datos->>'AssignedMemberKey' = ?)", Boolean.class, ((Number) s.extra.get("canal")).longValue(), a.id, a.externoId)) ? null : "Ya no está con ese asesor";
    }
    private boolean contestaCanal(long id, String tel, boolean acepta) {
        var f = jdbc.queryForList("select k.asesor_id, e.datos->>'AssignedMemberKey' = a.externo_id suyo from ficha_canal k join asesor a on a.id = k.asesor_id join espejo21 e on e.tipo = 'Lead' and e.llave = k.lead_key where k.id = ? and a.whatsapp = ?", id, tel).stream().findFirst().orElse(null); if (f == null) return false; Long a = (Long) f.get("asesor_id");
        if (!Boolean.TRUE.equals(f.get("suyo"))) { texto(tel, a, "Ese prospecto ya no está contigo en 21Online."); return true; } if (jdbc.update("update ficha_canal set aceptado_en = case when ? then coalesce(aceptado_en, ?) else aceptado_en end, no_puede_en = case when ? then no_puede_en else coalesce(no_puede_en, ?) end where id = ? and no_puede_en is null and (not ? or aceptado_en is null)", acepta, Piloto.ts(d.reloj.ahora()), acepta, Piloto.ts(d.reloj.ahora()), id, acepta) == 0) return true;
        texto(tel, a, acepta ? "Listo, queda contigo. Atiéndelo desde 21Online; tienes " + d.numero("atender_minutos") + " minutos." : "Registramos que no puedes atender este prospecto. La reasignación está pendiente de confirmación. No cuenta como falta."); return true;
    }

    // ---------- Quién puede recibirla ----------
    private boolean deDireccion(Piloto.Caso c) { return c.telefono().equals(permiso.telefono()); }
    private static String diez(String t) { return t == null ? null : t.substring(Math.max(0, t.length() - 10)); }
    private static String impide(Asesor a) {
        return a == null ? "No tiene asesor" : !a.recibe ? a.nombre + " no está activo" : !a.avisos ? a.nombre + " tiene apagadas las notificaciones" : a.whatsapp == null ? a.nombre + " no tiene WhatsApp de notificaciones" : a.whatsappValidadoEn == null ? "Falta validar el WhatsApp de " + a.nombre : null;
    }
    private boolean loTiene(Toca t, Piloto.Caso c, boolean aMano) {
        if (SUYO.contains(t.estado)) return true; if (!aMano || !t.estado.equals("ATENCION_HUMANA") || t.asesor == null) return false;
        String clave = asesores.findById(t.asesor).map(a -> a.externoId).orElse(null); return clave != null && clave.equals(canalizador.en21(c.telefono()).get("clave"));
    }
    /** Se vuelve a validar justo antes de cada envío. */
    public String impedimento(Salida s) {
        if (desde() == null) return "Las fichas a asesores están apagadas"; if (falta() != null) return falta(); if (piloto.paro()) return "Está puesto el paro de emergencia"; if (s.extra != null && s.extra.get("canal") != null) return impedimentoCanal(s); if (s.extra == null || s.extra.get("aviso") == null) { Asesor a = s.asesorId == null ? null : asesores.findById(s.asesorId).orElse(null); return a == null || "TEXTO".equals(s.tipo) ? null : impide(a) != null ? impide(a) : a.whatsapp.equals(s.telefono) ? null : "Cambió el WhatsApp de " + a.nombre; }
        var fs = jdbc.queryForList("select caso_id, prueba, asesor_id, tipo, quien, completa_en from aviso_asesor where id = ? or salida_id = ? order by id", ((Number) s.extra.get("aviso")).longValue(), s.id); if (fs.isEmpty()) return "Ya no existe esa ficha";
        var no = fs.stream().map(f -> Optional.ofNullable(impedimento(s, f))).toList(); return no.stream().anyMatch(Optional::isEmpty) ? null : no.getFirst().get();       // la lista de la mañana sale mientras quede uno suyo
    }
    private String impedimento(Salida s, Map<String, Object> f) {
        Piloto.Caso c = piloto.caso((Long) f.get("caso_id"));
        if (deDireccion(c)) return s.telefono.equals(diez(permiso.telefono())) ? null : "Cambió el teléfono de prueba"; Asesor a = asesores.findById((Long) f.get("asesor_id")).orElse(null); if (impide(a) != null) return impide(a); if (!a.whatsapp.equals(s.telefono)) return "Cambió el WhatsApp de " + a.nombre;
        if ("PARCIAL".equals(f.get("tipo"))) return tieneEn21(c) != null && tieneEn21(c).id.equals(a.id) ? null : "Ya no está con ese asesor";
        Toca t = jdbc.query(TOCA + "c.id = ? and k.prueba = ?", Avisos::toca, c.id(), f.get("prueba")).stream().findFirst().orElse(null); return t == null || !a.id.equals(t.asesor) || !loTiene(t, c, !"sistema".equals(f.get("quien")) || f.get("completa_en") != null) ? "Ya no está pendiente con ese asesor" : null;
    }
    /** El PDF se sube una vez y se reutiliza mientras la ficha no cambie. */
    public String archivo(Salida s) {
        Propiedad p = propiedades.findById(((Number) s.extra.get("propiedad")).longValue()).orElseThrow(); String k = p.id + "|" + p.actualizadaEn; Media m = subidos.get(k); if (m != null && m.hasta.isAfter(d.reloj.ahora())) return m.id;
        subidos.values().removeIf(x -> x.hasta.isBefore(d.reloj.ahora())); String id = wa.subir(ficha.pdf(p), Ficha.nombre(p)); subidos.put(k, new Media(id, d.reloj.ahora().plus(Duration.ofDays(7)))); return id;
    }
    public void noSalio(Salida s, String error) { d.urgente("ASISTENTE_FICHA", "No llegó la ficha de un prospecto" + (s.asesorId == null ? "" : asesores.findById(s.asesorId).map(a -> " a " + a.nombre).orElse("")) + ": " + error + ". Se puede reenviar en Asistente comercial."); }

    // ---------- Lo que llega al número interno ----------
    /** True: era de esto y no sigue al flujo de clientes ni al reparto. */
    public boolean recibe(String tel, String boton, String citado, String tipo) {
        if (tel == null) return false; var ya = Piloto.ts(d.reloj.ahora()); if (boton.matches("canal_(si|no):\\d{1,18}") && contestaCanal(Long.parseLong(boton.substring(9)), tel, boton.startsWith("canal_si"))) { jdbc.update("insert into aviso_contacto(telefono, escribio_en) values (?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en", tel, ya); return true; }
        Long pide = !boton.matches("(ficha|acepta|nopuede|lista):\\d{1,18}") ? null : jdbc.queryForList("select id from aviso_asesor where id = ? and telefono = ?", Long.class, Long.valueOf(boton.substring(boton.indexOf(':') + 1)), tel).stream().findFirst().orElse(null);
        boolean suya = pide != null || Boolean.TRUE.equals(jdbc.queryForObject("select coalesce((select uso = 'FICHA' from salida where wa_id = ? and telefono = ?), (select uso = 'FICHA' and creada_en > ? from salida where telefono = ? and para = 'ASESOR' order by id desc limit 1), false)", Boolean.class, citado, tel, Piloto.ts(d.reloj.ahora().minus(Duration.ofDays(30))), tel));
        boolean equipo = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor where whatsapp = ? and telefono is distinct from ?)", Boolean.class, tel, tel));
        if (!suya && !equipo) return desde() != null && ajeno(tel, tipo); if (List.of("reaction", "system").contains(tipo)) return true;
        jdbc.update("insert into aviso_contacto(telefono, escribio_en) values (?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en", tel, ya);
        if (pide != null) {
            if (boton.startsWith("ficha")) completar(pide, tel); else if (boton.startsWith("nopuede")) contesta(pide, tel, false); else if (boton.startsWith("acepta")) contesta(pide, tel, true);
            else for (Long id : jdbc.queryForList("select id from aviso_asesor where salida_id = (select salida_id from aviso_asesor where id = ?) order by id", Long.class, pide)) { contesta(id, tel, true); completar(id, tel); }
            return true;
        }
        if (desde() != null && jdbc.update("update aviso_contacto set contestado_en = ? where telefono = ? and (contestado_en is null or contestado_en < ?)", ya, tel, Piloto.ts(d.reloj.ahora().minus(Duration.ofHours(12)))) > 0) {
            texto(tel, asesores.findByTelefono(tel).map(a -> a.id).orElse(null), "Este número solo envía avisos de Salvia: lo que escribas aquí no le llega al cliente. Atiéndelo desde la Bandeja Omnicanal de 21Online.");
        }
        return true;
    }
    /** El número ya es interno: quien no es del equipo no crea un cliente ni habla con el bot. Una respuesta al día, sin datos, para que un cliente perdido sepa a dónde escribir. */
    private boolean ajeno(String tel, String tipo) {
        if (asesores.findByTelefono(tel).isPresent() || d.guardia().filter(tel::equals).isPresent() || List.of(d.ajuste("telefonos_equipo").split("[,\\s]+")).contains(tel)) return false; if (List.of("reaction", "system").contains(tipo)) return true; Instant ya = d.reloj.ahora();
        if (jdbc.update("insert into aviso_contacto(telefono, escribio_en, contestado_en) values (?, ?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en, contestado_en = excluded.contestado_en where aviso_contacto.contestado_en is null or aviso_contacto.contestado_en < ?", tel, Piloto.ts(ya), Piloto.ts(ya), Piloto.ts(ya.minus(ABIERTA))) == 0) return true;
        String i = d.ajuste("whatsapp_institucional"); texto(tel, null, "Este número es de uso interno de CENTURY 21 JL Prime y no atiende solicitudes." + (i.matches("\\d{12}") ? " Con gusto le atendemos por WhatsApp en el +" + i + "." : "")); return true;
    }
    /** Respuesta suelta a quien acaba de escribir; no lleva datos de ninguna ficha. */
    private void texto(String tel, Long asesor, String cuerpo) { Salida s = new Salida(); s.para = "ASESOR"; s.telefono = tel; s.asesorId = asesor; s.tipo = "TEXTO"; s.uso = USO; s.cuerpo = cuerpo; s.automatica = true; s.creadaEn = s.noAntes = d.reloj.ahora(); s.venceEn = s.creadaEn.plusSeconds(1800); salidas.save(s); }
    /** Vale solo para ese prospecto y mientras siga con esa persona: un botón viejo no mueve nada. */
    private void contesta(long id, String tel, boolean acepta) {
        var f = jdbc.queryForMap("select caso_id, prueba, asesor_id from aviso_asesor where id = ?", id); Long asesor = (Long) f.get("asesor_id"); if (asesor == null) return; Piloto.Caso c = piloto.caso((Long) f.get("caso_id")); Asesor a = asesores.findById(asesor).orElseThrow(); String n = nombre(c), dice; if (!deDireccion(c) && (impide(a) != null || !tel.equals(a.whatsapp))) return;
        var k = jdbc.queryForList("select motivo, aceptado_en, no_puede_en, estado from piloto_canalizacion where caso_id = ? and prueba = ? and asesor_id = ? for update", c.id(), f.get("prueba"), asesor).stream().filter(x -> SUYO.contains(x.get("estado")) && ((Integer) f.get("prueba")) == c.prueba()).findFirst().orElse(null);
        if (k == null) dice = n + " ya no está pendiente contigo en Salvia: ya lo atiende alguien o se propuso a otra persona. Quién lo tiene se ve en 21Online.";
        else if (acepta ? k.get("aceptado_en") != null : k.get("no_puede_en") != null) return;       // tocó dos veces
        else if (acepta && k.get("no_puede_en") != null) dice = "Ya habías avisado que no puedes atender a " + n + ". El cambio sigue pendiente de confirmación.";
        else {
            jdbc.update("update piloto_canalizacion set " + (acepta ? "aceptado_en" : "no_puede_en") + " = ? where caso_id = ? and prueba = ? and asesor_id = ?", Piloto.ts(d.reloj.ahora()), c.id(), f.get("prueba"), asesor); piloto.evento(c.id(), acepta ? "ACEPTADO" : "NO_DISPONIBLE", a.nombre + (acepta ? " aceptó al prospecto" : " avisó que no puede atenderlo; no es falta"));
            dice = acepta ? "Listo, " + n + " queda contigo. Escríbele desde la Bandeja Omnicanal de 21Online; tienes " + d.numero("atender_minutos") + " minutos." + (Horario.abierto(d.reloj.mx()) ? "" : " Corren desde las 9:10.") : ((String) k.get("motivo")).startsWith(Simulador.SUYO) ? "Registramos que no puedes atender a " + n + ". Como ya era tu cliente, sigue a tu nombre hasta que Dirección decida. No cuenta como falta." : "Registramos que no puedes atender a " + n + ". La reasignación está pendiente de confirmación. No cuenta como falta.";
        }
        texto(tel, asesor, dice);
    }
    private void completar(long id, String tel) {
        if (jdbc.update("update aviso_asesor set completa_en = ? where id = ? and completa_en is null", Piloto.ts(d.reloj.ahora()), id) == 0) return;       // ya la tiene
        var f = jdbc.queryForMap("select caso_id, prueba, asesor_id, tipo from aviso_asesor where id = ?", id); Piloto.Caso c = piloto.caso((Long) f.get("caso_id")); Toca t = "PARCIAL".equals(f.get("tipo")) ? parcial(c, (Long) f.get("asesor_id")) : jdbc.query(TOCA + "c.id = ? and k.prueba = ?", Avisos::toca, c.id(), f.get("prueba")).stream().findFirst().orElse(null); if (t == null) return;
        Asesor a = f.get("asesor_id") == null ? null : asesores.findById((Long) f.get("asesor_id")).orElse(null); String tipo = (String) f.get("tipo"); pon(id, tel, a, "TEXTO", completa(campos(c, t, tipo), tipo), Map.of(), 60); adjuntos(id, tel, a, c);
        if (SUYO.contains(t.estado) && Boolean.TRUE.equals(jdbc.queryForObject("select not coalesce(s.extra->>'plantilla' like '%_v2' or s.extra->>'plantilla' = 'lista_leads_asesor', false) from aviso_asesor a join salida s on s.id = a.salida_id where a.id = ?", Boolean.class, id))) pregunta(id, tel, a, tipo);
    }
    private boolean abierta(String tel) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from aviso_contacto where telefono = ? and escribio_en > ?)", Boolean.class, tel, Piloto.ts(d.reloj.ahora().minus(ABIERTA).plusSeconds(300)))); }

    // ---------- El texto ----------
    private Map<String, String> campos(Piloto.Caso c, Toca t, String tipo) {
        Map<String, Object> p = c.perfil(); List<Propiedad> si = simulador.confirmadas(c); var x = new LinkedHashMap<String, String>(); var renglones = new HashMap<String, String>();
        for (String l : Conversador.resumen(c, c.motivo(), piloto.opciones(c)).split("\n")) { int i = l.indexOf(": "); if (i > 0) renglones.put(l.substring(0, i), l.substring(i + 2)); }
        boolean cita = c.cita() != null && !"CANCELADA".equals(c.cita().get("estado")); Asesor a = t.asesor == null ? null : asesores.findById(t.asesor).orElse(null);
        x.put("folio", "JLP-" + c.id() + "." + c.prueba() + (deDireccion(c) ? " (PRUEBA INTERNA, no es un cliente)" : "")); x.put("asesor", a == null ? "equipo" : a.nombre.split(" ")[0]);
        x.put("cliente", p.get("nombre") != null ? p.get("nombre").toString() : c.contacto() != null ? c.contacto() + " (así aparece en WhatsApp)" : "Sin nombre todavía"); x.put("telefono", "+" + c.telefono());
        x.put("origen", "WhatsApp institucional" + (c.origen() != null && c.origen().get("headline") != null ? ", anuncio «" + c.origen().get("headline") + "»" : "")); x.put("registro", DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").format(c.desde().atZone(Horario.ZONA)));
        x.put("operacion", Simulador.operacion(p)); x.put("presupuesto", renglones.get("Presupuesto")); x.put("zona", renglones.get("Zona")); x.put("tipo", renglones.get("Tipo de propiedad")); x.put("pide", renglones.get("Características indispensables"));
        x.put("pago", renglones.get("Forma de pago")); x.put("plazo", renglones.getOrDefault("Plazo para comprar o vender", renglones.get("Plazo para rentar"))); x.put("ofrece", renglones.get("Inmueble que ofrece"));
        x.put("propiedades", si.isEmpty() ? null : si.stream().map(q -> q.zona + ("ACTIVA".equals(q.estado) ? "" : " (ya no aparece disponible)") + "\nClave: " + Recomendador.clave(q) + "\nPrecio: " + (q.precioOculto ? "no público" : Recomendador.precio(q)) + (q.fichaUrl == null ? "" : "\n" + q.fichaUrl)).collect(Collectors.joining("\n\n")));
        x.put("propiedadesCorto", si.isEmpty() ? null : si.stream().limit(3).map(q -> q.zona + ("ACTIVA".equals(q.estado) ? "" : " (ya no aparece disponible)") + ", clave " + Recomendador.clave(q) + ", " + (q.precioOculto ? "precio no público" : Recomendador.precio(q))).collect(Collectors.joining("; ")));
        var elegidas = si.stream().map(Recomendador::clave).toList(); x.put("mostradas", piloto.opciones(c).stream().map(o -> String.valueOf(o.get("clave"))).distinct().filter(k -> !elegidas.contains(k)).collect(Collectors.joining(", ")));
        x.put("visita", c.cita() == null ? "No la ha pedido" : cita ? "Sin confirmar: " + renglones.getOrDefault("Visita solicitada, sin confirmar", "por acordar") : "Canceló su solicitud"); x.put("interes", Simulador.interes(c, si)); x.put("resumen", renglones.get("Resumen"));
        String falta = Simulador.falta(p), hora = cita && c.cita().get("cuando") == null ? "horario de visita" : null; x.put("falta", falta == null && hora == null ? "Ninguna" : java.util.stream.Stream.of(falta, hora).filter(Objects::nonNull).collect(Collectors.joining(", "))); x.put("siguiente", Simulador.siguiente(c, si) + " desde Omnicanal");
        // Del desempeño de otros asesores no se le dice nada.
        x.put("motivo", t.motivo.equals(Simulador.CAPTO) ? "Eres el asesor responsable de la propiedad seleccionada" : t.motivo.startsWith("Ya es") ? "Ya era tu cliente" : t.motivo.startsWith("Menos") ? "Te corresponde en el reparto de la oficina" : t.relevos > 0 || t.motivo.contains("uardia") ? "Te corresponde por guardia" : "21Online lo muestra contigo"); return x;
    }
    static String limpio(String v, int max) { String s = v == null || v.isBlank() ? "Pendiente" : v.replaceAll("[\\s*_~`]+", " ").strip(); return s.length() <= max ? s : s.substring(0, max - 1).strip() + "…"; }
    /** El orden de la plantilla. Meta no acepta saltos de línea en los datos y topa el largo. */
    static List<String> parametros(Map<String, String> x) {
        String busca = x.get("operacion") + ". " + (x.get("ofrece") != null ? x.get("ofrece") : limpio(x.get("tipo"), 40)); return List.of(limpio(x.get("folio"), 50), limpio(x.get("asesor"), 30), limpio(x.get("cliente"), 50) + ", " + x.get("telefono"), limpio(busca, 80), limpio(x.get("presupuesto"), 50), limpio(x.get("zona"), 60), limpio(x.get("pide"), 70),
                limpio(x.get("propiedadesCorto") == null ? "Ninguna confirmada" : x.get("propiedadesCorto"), 150), limpio(x.get("visita"), 80), limpio(x.get("interes"), 20), limpio(x.get("falta"), 70), limpio(x.get("motivo"), 70), limpio(x.get("siguiente"), 90));
    }
    private static String corta(Map<String, String> x, String tipo) { return TITULOS.get(tipo) + "\n" + String.join("\n", parametros(x)); }
    static String completa(Map<String, String> x, String tipo) {
        var r = new StringBuilder("🏡 *CENTURY 21 JL Prime*\n\n" + TITULOS.get(tipo) + "\nFolio " + x.get("folio") + "\n\nHola, " + limpio(x.get("asesor"), 30) + ". " + (tipo.equals("ACTUALIZACION") ? "Tu prospecto cambió algo importante." : "Centurionsito atendió y perfiló a este cliente.") + "\n");
        for (var k : List.of(new String[]{"cliente", "Cliente"}, new String[]{"telefono", "Teléfono"}, new String[]{"origen", "Origen"}, new String[]{"registro", "Registro"}, new String[]{"operacion", "Operación"}, new String[]{"presupuesto", "Presupuesto"}, new String[]{"zona", "Zona"}, new String[]{"tipo", "Tipo de propiedad"}, new String[]{"pide", "Características"}, new String[]{"pago", "Forma de pago"}, new String[]{"plazo", "Plazo"}, new String[]{"ofrece", "Inmueble que ofrece"}))
            if (x.get(k[0]) != null) r.append("\n*").append(k[1]).append(":* ").append(limpio(x.get(k[0]), 300));
        r.append("\n\n*Propiedades de interés:*\n").append(x.get("propiedades") == null ? "Ninguna confirmada" : x.get("propiedades")); if (!x.get("mostradas").isEmpty()) r.append("\n\n*También se le mostraron:* ").append(limpio(x.get("mostradas"), 200));
        for (var k : List.of(new String[]{"visita", "Visita"}, new String[]{"interes", "Nivel de interés"}, new String[]{"resumen", "Resumen"}, new String[]{"falta", "Información pendiente"}, new String[]{"motivo", "Motivo de asignación"}, new String[]{"siguiente", "Siguiente acción"})) if (x.get(k[0]) != null) r.append("\n\n*").append(k[1]).append(":* ").append(limpio(x.get(k[0]), 500));
        return r.append("\n\n_Notificación automática de SALVIA y Centurionsito._").toString();
    }

    // ---------- Para Dirección ----------
    public Map<String, Object> ver() {
        String n = wa.numero(); var plantillas = new TreeMap<String, String>(); java.util.stream.Stream.of(PLANTILLAS.values(), CON_BOTONES.values(), List.of("recordatorio_lead", "lista_leads_asesor", "aviso_segunda_propiedad", "advertencia_faltas", CANAL, "negociacion_recordatorio")).flatMap(Collection::stream).forEach(p -> plantillas.put(p, wa.estadoPlantilla(p))); var m = new LinkedHashMap<String, Object>(); m.put("desde", desde()); m.put("falta", falta()); m.put("numero", n); m.put("plantillas", plantillas);
        m.put("filas", jdbc.query("select a.id, a.caso_id, a.tipo, a.reenvio, a.quien, a.telefono, a.error, a.en, a.completa_en, s.estado, s.intentos, s.wa_id, s.error falla, x.nombre asesor, coalesce(c.perfil->>'nombre', c.contacto) prospecto, c.telefono cliente, c.estado seguimiento, (select min(p.en) from piloto_mensaje p where p.caso_id = c.id and p.autor = 'PERSONA' and p.en > a.en) respondio from aviso_asesor a join piloto_caso c on c.id = a.caso_id left join salida s on s.id = a.salida_id left join asesor x on x.id = a.asesor_id order by a.id desc limit 100", (r, i) -> {
            var f = new LinkedHashMap<String, Object>(); for (String k : List.of("id", "caso_id", "tipo", "reenvio", "quien", "asesor", "prospecto", "telefono", "wa_id", "intentos", "seguimiento")) f.put(k, r.getObject(k)); for (String k : List.of("en", "completa_en", "respondio")) f.put(k, r.getTimestamp(k) == null ? null : r.getTimestamp(k).toInstant());
            f.put("estado", estado(r.getString("estado"), r.getInt("intentos"))); f.put("error", r.getString("falla") != null ? r.getString("falla") : r.getString("error")); f.put("en21", canalizador.en21(r.getString("cliente")).get("nombre")); return f;
        })); return m;
    }
    static String estado(String s, int intentos) { return s == null ? "SIN_ENVIAR" : switch (s) { case "PENDIENTE" -> intentos > 0 ? "REINTENTO" : "PENDIENTE"; case "FALLIDA", "SIN_CANAL" -> "ERROR"; default -> s; }; }
    /** Propiedades activas de quien ya no recibe clientes: se corrige en 21Online; mientras, le tocan a la guardia. */
    public void captadores() {
        String quien = jdbc.queryForObject("select string_agg(nombre || ' (' || n || ')', ', ' order by nombre) from (select a.nombre, count(*) n from propiedad p join asesor a on a.id = p.captador_id where p.estado = 'ACTIVA' and not p.prueba and not a.prueba and not a.recibe group by a.nombre) x", String.class);
        if (quien == null) { d.resolver("CAPTADOR_INACTIVO"); return; } String t = "Hay propiedades activas a nombre de quien ya no recibe clientes: " + quien + ". Cambien al responsable en 21Online; mientras tanto, esos clientes le tocan a la guardia.";
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where tipo = 'CAPTADOR_INACTIVO' and texto = ? and not resuelta)", Boolean.class, t))) return; d.resolver("CAPTADOR_INACTIVO"); d.aviso("CAPTADOR_INACTIVO", t);
    }
}
