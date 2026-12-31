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
    static final Map<String, String> PLANTILLAS = Map.of("ASIGNACION", "ficha_prospecto_asignado", "REASIGNACION", "ficha_prospecto_guardia", "ACTUALIZACION", "ficha_prospecto_cambio");
    private static final Map<String, String> TITULOS = Map.of("ASIGNACION", "*NUEVO PROSPECTO ASIGNADO*", "REASIGNACION", "🔄 *PROSPECTO REASIGNADO — GUARDIA*", "ACTUALIZACION", "*CAMBIOS EN TU PROSPECTO*");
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
    private record Toca(long caso, int prueba, Long asesor, String estado, String motivo, int relevos) { }
    private static final String TOCA = "select k.caso_id, k.prueba, k.asesor_id, k.estado, k.motivo, cardinality(k.relevados) relevos from piloto_canalizacion k join piloto_caso c on c.id = k.caso_id and c.prueba = k.prueba where ";
    private static Toca toca(java.sql.ResultSet r, int i) throws java.sql.SQLException { return new Toca(r.getLong("caso_id"), r.getInt("prueba"), (Long) r.getObject("asesor_id"), r.getString("estado"), r.getString("motivo"), r.getInt("relevos")); }
    public void vuelta() {
        Instant desde = desde(); if (desde == null || falta() != null || piloto.paro() || !Horario.abierto(d.reloj.mx())) return;        // de noche espera: a las 9:00 sale si todavía le toca
        for (Toca t : jdbc.query(TOCA + "not c.simulado and c.estado = 'ENTREGADO' and k.asesor_id is not null and k.asignado_en >= ? and k.estado = any(?) order by k.asignado_en limit 50", Avisos::toca, Piloto.ts(desde), SUYO.toArray(String[]::new)))
            try { uno(t); } catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(Avisos.class).error("Ficha a asesor: falló un caso: {}", e.getClass().getSimpleName()); }
    }
    private void uno(Toca t) {
        Piloto.Caso c = piloto.caso(t.caso); String huella = huella(c), tipo = t.relevos > 0 ? "REASIGNACION" : "ASIGNACION"; Instant ya = d.reloj.ahora();
        var antes = jdbc.queryForList("select tipo, huella, en, salida_id from aviso_asesor where caso_id = ? and prueba = ? and asesor_id = ? order by id desc", t.caso, t.prueba, t.asesor);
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
            boolean libre = no == null && abierta(tel); if (no == null && !libre && !wa.aprobada(PLANTILLAS.get(tipo))) no = "Meta todavía no aprueba la plantilla «" + PLANTILLAS.get(tipo) + "»";
            if (no != null) { if (!no.equals(f.get("error"))) { jdbc.update("update aviso_asesor set error = ? where id = ?", no, id); d.urgente("ASISTENTE_FICHA", "No salió la ficha de un prospecto para " + (a == null ? "su asesor" : a.nombre) + ": " + no + "."); } return no; }
            var x = campos(c, t, tipo); Salida s;
            if (libre) { s = pon(id, tel, a, "TEXTO", completa(x, tipo), Map.of(), 720); adjuntos(id, tel, a, c); }
            else s = pon(id, tel, a, "PLANTILLA", corta(x, tipo), Map.of("plantilla", PLANTILLAS.get(tipo), "parametros", parametros(x), "botones", Map.of("ficha:" + id, "Ver ficha completa")), 720);
            jdbc.update("update aviso_asesor set salida_id = ?, telefono = ?, error = null, en = ?, completa_en = ? where id = ?", s.id, tel, Piloto.ts(d.reloj.ahora()), libre ? Piloto.ts(d.reloj.ahora()) : null, id); return null;
        });
    }
    private Salida pon(long aviso, String tel, Asesor a, String tipo, String cuerpo, Map<String, Object> extra, int venceMin) {
        var s = new Salida(); var x = new HashMap<String, Object>(extra); x.put("aviso", aviso); s.para = "ASESOR"; s.telefono = tel; s.asesorId = a == null ? null : a.id; s.tipo = tipo; s.cuerpo = cuerpo; s.uso = USO; s.extra = x; s.automatica = true; s.creadaEn = d.reloj.ahora(); s.noAntes = s.creadaEn; s.venceEn = s.creadaEn.plusSeconds(venceMin * 60L); return salidas.saveAndFlush(s);
    }
    /** Solo las que eligió, no lo que se le mostró. */
    private void adjuntos(long aviso, String tel, Asesor a, Piloto.Caso c) { for (Propiedad p : simulador.confirmadas(c).stream().limit(PDFS).toList()) pon(aviso, tel, a, "DOCUMENTO", p.titulo + ". Clave " + Recomendador.clave(p), Map.of("propiedad", p.id, "nombre", Ficha.nombre(p)), 720); }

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
        if (desde() == null) return "Las fichas a asesores están apagadas"; if (falta() != null) return falta(); if (piloto.paro()) return "Está puesto el paro de emergencia"; if (s.extra == null || s.extra.get("aviso") == null) return null;      // el recordatorio de usar Omnicanal
        var f = jdbc.queryForList("select caso_id, prueba, asesor_id, quien, completa_en from aviso_asesor where id = ?", ((Number) s.extra.get("aviso")).longValue()).stream().findFirst().orElse(null); if (f == null) return "Ya no existe esa ficha"; Piloto.Caso c = piloto.caso((Long) f.get("caso_id"));
        if (deDireccion(c)) return s.telefono.equals(diez(permiso.telefono())) ? null : "Cambió el teléfono de prueba"; Asesor a = asesores.findById((Long) f.get("asesor_id")).orElse(null); if (impide(a) != null) return impide(a); if (!a.whatsapp.equals(s.telefono)) return "Cambió el WhatsApp de " + a.nombre;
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
        if (tel == null) return false; var ya = Piloto.ts(d.reloj.ahora());
        Long pide = !boton.matches("ficha:\\d{1,18}") ? null : jdbc.queryForList("select id from aviso_asesor where id = ? and telefono = ?", Long.class, Long.valueOf(boton.substring(6)), tel).stream().findFirst().orElse(null);
        boolean suya = pide != null || Boolean.TRUE.equals(jdbc.queryForObject("select coalesce((select uso = 'FICHA' from salida where wa_id = ? and telefono = ?), (select uso = 'FICHA' and creada_en > ? from salida where telefono = ? and para = 'ASESOR' order by id desc limit 1), false)", Boolean.class, citado, tel, Piloto.ts(d.reloj.ahora().minus(Duration.ofDays(30))), tel));
        boolean equipo = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor where whatsapp = ? and telefono is distinct from ?)", Boolean.class, tel, tel));
        if (!suya && !equipo) return desde() != null && ajeno(tel, tipo); if (List.of("reaction", "system").contains(tipo)) return true;
        jdbc.update("insert into aviso_contacto(telefono, escribio_en) values (?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en", tel, ya);
        if (pide != null) { completar(pide, tel); return true; }
        if (desde() != null && jdbc.update("update aviso_contacto set contestado_en = ? where telefono = ? and (contestado_en is null or contestado_en < ?)", ya, tel, Piloto.ts(d.reloj.ahora().minus(Duration.ofHours(12)))) > 0) {
            Salida s = new Salida(); s.para = "ASESOR"; s.telefono = tel; s.asesorId = asesores.findByTelefono(tel).map(a -> a.id).orElse(null); s.tipo = "TEXTO"; s.uso = USO; s.automatica = true; s.creadaEn = d.reloj.ahora(); s.noAntes = s.creadaEn; s.venceEn = s.creadaEn.plusSeconds(1800);
            s.cuerpo = "Este número solo envía avisos de Salvia: lo que escribas aquí no le llega al cliente. Atiéndelo desde la Bandeja Omnicanal de 21Online."; salidas.save(s);
        }
        return true;
    }
    /** El número ya es interno: quien no es del equipo no crea un cliente ni habla con el bot. Una respuesta al día, sin datos, para que un cliente perdido sepa a dónde escribir. */
    private boolean ajeno(String tel, String tipo) {
        if (asesores.findByTelefono(tel).isPresent() || d.guardia().filter(tel::equals).isPresent() || List.of(d.ajuste("telefonos_equipo").split("[,\\s]+")).contains(tel)) return false; if (List.of("reaction", "system").contains(tipo)) return true; Instant ya = d.reloj.ahora();
        if (jdbc.update("insert into aviso_contacto(telefono, escribio_en, contestado_en) values (?, ?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en, contestado_en = excluded.contestado_en where aviso_contacto.contestado_en is null or aviso_contacto.contestado_en < ?", tel, Piloto.ts(ya), Piloto.ts(ya), Piloto.ts(ya.minus(ABIERTA))) == 0) return true;
        String i = d.ajuste("whatsapp_institucional"); Salida s = new Salida(); s.para = "ASESOR"; s.telefono = tel; s.tipo = "TEXTO"; s.uso = USO; s.automatica = true; s.creadaEn = s.noAntes = ya; s.venceEn = ya.plusSeconds(1800);
        s.cuerpo = "Este número es de uso interno de CENTURY 21 JL Prime y no atiende solicitudes." + (i.matches("\\d{12}") ? " Con gusto le atendemos por WhatsApp en el +" + i + "." : ""); salidas.save(s); return true;
    }
    private void completar(long id, String tel) {
        if (jdbc.update("update aviso_asesor set completa_en = ? where id = ? and completa_en is null", Piloto.ts(d.reloj.ahora()), id) == 0) return;       // ya la tiene
        var f = jdbc.queryForMap("select caso_id, prueba, asesor_id, tipo from aviso_asesor where id = ?", id); Piloto.Caso c = piloto.caso((Long) f.get("caso_id")); Toca t = jdbc.query(TOCA + "c.id = ? and k.prueba = ?", Avisos::toca, c.id(), f.get("prueba")).stream().findFirst().orElse(null); if (t == null) return;
        Asesor a = f.get("asesor_id") == null ? null : asesores.findById((Long) f.get("asesor_id")).orElse(null); String tipo = (String) f.get("tipo"); pon(id, tel, a, "TEXTO", completa(campos(c, t, tipo), tipo), Map.of(), 60); adjuntos(id, tel, a, c);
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
        x.put("propiedades", si.isEmpty() ? null : si.stream().map(q -> q.zona + "\nClave: " + Recomendador.clave(q) + "\nPrecio: " + (q.precioOculto ? "no público" : Recomendador.precio(q)) + (q.fichaUrl == null ? "" : "\n" + q.fichaUrl)).collect(Collectors.joining("\n\n")));
        x.put("propiedadesCorto", si.isEmpty() ? null : si.stream().limit(3).map(q -> q.zona + ", clave " + Recomendador.clave(q) + ", " + (q.precioOculto ? "precio no público" : Recomendador.precio(q))).collect(Collectors.joining("; ")));
        var elegidas = si.stream().map(Recomendador::clave).toList(); x.put("mostradas", piloto.opciones(c).stream().map(o -> String.valueOf(o.get("clave"))).distinct().filter(k -> !elegidas.contains(k)).collect(Collectors.joining(", ")));
        x.put("visita", c.cita() == null ? "No la ha pedido" : cita ? "Sin confirmar: " + renglones.getOrDefault("Visita solicitada, sin confirmar", "por acordar") : "Canceló su solicitud"); x.put("interes", Simulador.interes(c, si)); x.put("resumen", renglones.get("Resumen"));
        String falta = Simulador.falta(p), hora = cita && c.cita().get("cuando") == null ? "horario de visita" : null; x.put("falta", falta == null && hora == null ? "Ninguna" : java.util.stream.Stream.of(falta, hora).filter(Objects::nonNull).collect(Collectors.joining(", "))); x.put("siguiente", Simulador.siguiente(c, si) + " desde Omnicanal");
        // Del desempeño de otros asesores no se le dice nada.
        x.put("motivo", t.motivo.equals(Simulador.CAPTO) ? "Eres el asesor responsable de la propiedad seleccionada" : t.motivo.startsWith("Ya es") ? "Ya era tu cliente" : t.relevos > 0 || t.motivo.contains("uardia") ? "Te corresponde por guardia" : "21Online lo muestra contigo"); return x;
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
        String n = wa.numero(); var plantillas = new TreeMap<String, String>(); PLANTILLAS.values().forEach(p -> plantillas.put(p, wa.estadoPlantilla(p))); var m = new LinkedHashMap<String, Object>(); m.put("desde", desde()); m.put("falta", falta()); m.put("numero", n); m.put("plantillas", plantillas);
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
