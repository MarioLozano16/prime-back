package com.jlprime.api.canal;

import com.jlprime.api.Config;
import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** Procesa lo que guardó el webhook: botones de asesores, mensajes de clientes y acuses de entrega. */
@Component
public class Recepcion {
    private static final Set<String> TIPOS = Set.of("audio", "image", "document", "video", "location", "contacts", "sticker");
    private final Repos.Entradas entradas; private final Repos.Asesores asesores; private final Repos.Salidas salidas; private final Repos.Leads leads;
    private final Coordinador bot; private final Motor motor; private final Citas citas; private final OpenAi ia; private final Whatsapp wa; private final Redes redes; private final Repos.Clientes clientes; private final Datos d; private final com.jlprime.api.piloto.Avisos avisos; private final com.jlprime.api.asistente.Linea interno;
    private final TransactionTemplate tx; private final ObjectMapper json; private final Set<String> solo = new HashSet<>(); private final String front;

    public Recepcion(Repos.Entradas entradas, Repos.Asesores asesores, Repos.Salidas salidas, Repos.Leads leads, Coordinador bot, Motor motor, Citas citas,
                     OpenAi ia, Whatsapp wa, Datos d, TransactionTemplate tx, ObjectMapper json, Config cfg, Redes redes, Repos.Clientes clientes, com.jlprime.api.piloto.Avisos avisos, com.jlprime.api.asistente.Linea interno) {
        this.interno = interno;
        this.avisos = avisos;
        this.redes = redes; this.clientes = clientes;
        this.entradas = entradas; this.asesores = asesores; this.salidas = salidas; this.leads = leads; this.bot = bot; this.motor = motor;
        this.citas = citas; this.ia = ia; this.wa = wa; this.d = d; this.tx = tx; this.json = json; this.front = Config.vacio(cfg.frontendUrl()) ? "" : cfg.frontendUrl().replaceAll("/+$", "");
        if (cfg.whatsapp().soloNumeros() != null) for (String s : cfg.whatsapp().soloNumeros()) if (Coordinador.telefono(s) != null) solo.add(Coordinador.telefono(s));
    }

    public void vuelta() {
        for (Entrada e : entradas.siguientes(d.reloj.ahora(), org.springframework.data.domain.PageRequest.of(0, 20))) {
            try {
                JsonNode n = json.valueToTree(e.cuerpo);
                String t = e.clase.equals("MENSAJE") ? !interno(n) && permitido(n) ? voz(n.path("m")) : texto(n.path("m")) : "";   // la red, fuera de la transacción
                JsonNode hoja = e.clase.equals("FORMULARIO") ? redes.formulario(n.path("leadgen_id").asString("")) : null;
                String nombre = e.clase.equals("RED") && !n.at("/m/message/is_echo").asBoolean(false) && conocido(n).isEmpty() ? redes.nombre(n.path("canal").asString(""), n.at("/m/sender/id").asString("")) : "";
                tx.executeWithoutResult(s -> {
                    if (!entradas.toma(e.id).equals(Optional.of("PENDIENTE"))) return;      // durante un despliegue hay dos copias: solo una la procesa
                    switch (e.clase) { case "ESTADO" -> estado(n); case "RED" -> red(n, nombre); case "FORMULARIO" -> formulario(hoja); case "COMENTARIO" -> comentario(n); default -> mensaje(n, t); }
                    Entrada x = entradas.findById(e.id).orElseThrow(); x.estado = "HECHA";
                });
                if (e.clase.equals("MENSAJE") && wa.listo() && d.botActivo() && permitido(n)) Thread.startVirtualThread(() -> wa.leido(e.externo, !interno(n) && ia.listo()));      // aparte, para no retrasar la respuesta
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(Recepcion.class).error("Entrada {} falló: {}", e.id, ex.toString().split("\n")[0].replaceAll("\\d{7,}", "…"));
                tx.executeWithoutResult(t -> { Entrada x = entradas.findById(e.id).orElseThrow(); boolean hoja = x.clase.equals("FORMULARIO"); if (hoja) x.noAntes = d.reloj.ahora().plusSeconds(Math.min(21600, 30L << Math.min(12, x.intentos))); if (x.clase.equals("ESTADO")) x.noAntes = d.reloj.ahora().plusSeconds(2L << x.intentos); if (++x.intentos >= (hoja ? 20 : 5)) { x.estado = "FALLIDA"; if (hoja) d.aviso("FORMULARIO_SIN_LEER", "Llegó un formulario de Meta que no se pudo leer en varios intentos. Búsquenlo en el Centro de clientes potenciales de Meta con el número " + String.valueOf(x.cuerpo.get("leadgen_id")).replaceAll("\\D", "")); if (x.clase.equals("RED")) d.alertaDelDia("RED_SIN_PROCESAR", "Llegó un mensaje de Facebook o Instagram que el sistema no pudo procesar. Revisen la bandeja de la página."); if (x.clase.equals("MENSAJE")) d.alertaDelDia("MENSAJE_SIN_PROCESAR", "Llegó un mensaje de WhatsApp que el sistema no pudo procesar. Revisen la Bandeja y los registros."); } });
            }
        }
    }
    private Asesor asesor(JsonNode n) {
        String tel = Coordinador.telefono(n.at("/m/from").asString(""));
        return tel == null ? null : asesores.findByTelefono(tel).orElse(null);
    }
    private boolean deGuardia(JsonNode n) { String tel = Coordinador.telefono(n.at("/m/from").asString("")); return tel != null && d.guardia().filter(tel::equals).isPresent(); }
    private boolean interno(JsonNode n) { return avisos.desde() != null || deGuardia(n) || asesor(n) != null; }
    private boolean permitido(JsonNode n) { return solo.isEmpty() || solo.contains(Coordinador.telefono(n.at("/m/from").asString(""))); }

    /** Una nota de voz se transcribe; si no se puede, queda registrada como nota de voz. */
    private String voz(JsonNode m) {
        if (!m.path("type").asString("").equals("audio") || !ia.disponible() || !wa.listo()) return texto(m);
        try {
            String t = ia.transcribir(wa.audio(m.at("/audio/id").asString("")));
            return t.isBlank() ? texto(m) : "🎤 " + t.substring(0, Math.min(4000, t.length()));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(Recepcion.class).warn("No se transcribió una nota de voz: {}", e.getClass().getSimpleName());
            return texto(m);
        }
    }
    static String texto(JsonNode m) {
        String t = m.path("type").asString("");
        return switch (t) {
            case "text" -> m.at("/text/body").asString("");
            case "button" -> m.at("/button/text").asString("");
            case "interactive" -> m.at("/interactive/button_reply/title").asString(m.at("/interactive/list_reply/title").asString(""));
            default -> TIPOS.contains(t) ? (m.path(t).path("caption").asString("").strip() + " [" + Map.of("audio", "Nota de voz", "image", "Imagen", "document", "Documento", "video", "Video", "location", "Ubicación", "contacts", "Contacto", "sticker", "Sticker").get(t) + "]").strip() : "[Mensaje no compatible]";
        };
    }
    static String boton(JsonNode m) { return m.at("/button/payload").asString(m.at("/interactive/button_reply/id").asString("")); }

    private void mensaje(JsonNode n, String t) {
        JsonNode m = n.path("m");
        String id = boton(m);
        if (avisos.recibe(Coordinador.telefono(m.path("from").asString("")), id, m.at("/context/id").asString(""), m.path("type").asString(""))) return;       // contestan una ficha: ni cliente, ni reparto, ni bot
        boolean guardia = deGuardia(n); Asesor a = guardia ? null : asesor(n);
        if (guardia) {
            asesores.findAll().stream().filter(x -> !x.prueba).forEach(x -> x.entranteEn = d.reloj.ahora());      // comparten dispositivo: las 24 horas se abren para todos
            if (List.of("reaction", "system").contains(m.path("type").asString(""))) return;
            Salida cita = salidas.findByWaId(m.at("/context/id").asString("")).filter(s -> s.para.equals("ASESOR") && s.asesorId != null).orElse(null);      // el mensaje que se responde dice de quién es
            if (cita == null) {
                salidas.findFirstByParaAndTelefonoAndAsesorIdIsNotNullOrderByIdDesc("ASESOR", d.guardia().orElseThrow()).ifPresent(s -> d.textoAlAsesor(leads.findById(s.leadId).orElseThrow(), asesores.findById(s.asesorId).orElseThrow(),
                        "No lo entregué: no sé para qué cliente es. Mantén presionado el mensaje de ese cliente, toca «Responder» y escribe ahí."));
                return;
            }
            a = asesores.findById(cita.asesorId).orElseThrow();
        } else if (a != null && !a.prueba && d.guardia().isPresent()) return;       // desde su teléfono personal no se atiende: todo pasa por el dispositivo de guardia
        if (a != null) { final Asesor suyo = a;
            a.entranteEn = d.reloj.ahora();
            if (id.equals("acepto_lista:" + d.reloj.mx().toLocalDate())) motor.aceptarLista(a.id).forEach(l -> motor.datosAlAsesor(l, bot.ultimoDelCliente(l), front + "/clientes/" + l));
            else if (id.matches("acepto:\\d{1,18}")) {
                Long l = Long.valueOf(id.substring(7));
                if (motor.aceptar(l, a.id)) motor.datosAlAsesor(l, bot.ultimoDelCliente(l), front + "/clientes/" + l);
                else leads.findById(l).filter(x -> !suyo.id.equals(x.asesorId)).ifPresent(x -> d.textoAlAsesor(x, suyo, "Ese cliente ya no está contigo: se terminó el tiempo para aceptarlo."));
            }
            else if (id.matches("no:\\d{1,18}")) motor.noDisponible(Long.valueOf(id.substring(3)), a.id);
            else if (!id.isEmpty()) citas.respuesta(id, a.id, null);
            else if (!List.of("reaction", "system").contains(m.path("type").asString(""))) delAsesor(a, m);
            return;
        }
        if (!permitido(n) || List.of("reaction", "system").contains(m.path("type").asString(""))) return;
        if (List.of(d.ajuste("telefonos_equipo").split("[,\\s]+")).contains(String.valueOf(Coordinador.telefono(m.path("from").asString(""))))) return;       // alguien del equipo no es un cliente
        if (interno.compartido() && d.conAcceso(Coordinador.telefono(m.path("from").asString("")))) return;       // ni quien tiene acceso al asistente interno, aunque esté en pausa o se lo hayan quitado: en el número compartido nunca es un prospecto
        JsonNode r = m.path("referral"); String anuncio = java.util.stream.Stream.of("headline", "body").map(k -> r.path(k).asString("").replaceAll("\\s+", " ").strip()).filter(x -> !x.isEmpty()).distinct().collect(java.util.stream.Collectors.joining(" · ")), url = r.path("source_url").asString("");
        Lead l = bot.llega(new Coordinador.Llegada("WHATSAPP", n.path("nombre").asString(""), m.path("from").asString(""), null, t, null, null, anuncio.isEmpty() ? null : "Anuncio: " + anuncio.substring(0, Math.min(600, anuncio.length())),
                !anuncio.isEmpty() && url.length() <= 500 && url.matches("https://(www\\.)?(fb\\.me|facebook\\.com|instagram\\.com)/\\S*") ? url : null));
        citas.respuesta(id, null, l.clienteId);
    }
    /**
     * El asesor contesta desde su WhatsApp y Salvia se lo entrega al cliente: es atención de verdad y queda en la conversación.
     * Solo con clientes que ya aceptó, para que una respuesta automática de su teléfono no le llegue a nadie. Si hay duda de a quién, se pregunta.
     */
    private void delAsesor(Asesor a, JsonNode m) {
        d.cerrojo();
        List<Lead> suyos = leads.findByAsesorIdOrderByLlegoEnDesc(a.id, org.springframework.data.domain.PageRequest.of(0, 100)).stream().filter(l -> atiende(l) && (l.externoId == null || l.aceptadoEn != null)).toList();
        String cita = m.at("/context/id").asString("");
        Long citado = cita.isEmpty() ? null : salidas.findByWaId(cita).filter(s -> s.para.equals("ASESOR") && a.id.equals(s.asesorId)).map(s -> s.leadId).orElse(null);
        if (citado == null && suyos.isEmpty()) return;
        Lead l = citado != null ? leads.findById(citado).filter(x -> a.id.equals(x.asesorId) && atiende(x)).orElse(null) : cita.isEmpty() && suyos.size() == 1 ? suyos.getFirst() : null;
        if (l == null) {
            if (citado != null && leads.findById(citado).filter(x -> a.id.equals(x.asesorId) && x.reparto.equals("AVISADO")).isPresent()) { d.textoAlAsesor(leads.findById(citado).orElseThrow(), a, "No lo entregué: primero toca «Acepto el lead»."); return; }
            d.textoAlAsesor(citado != null ? leads.findById(citado).orElseThrow() : suyos.getFirst(), a, citado != null ? "No lo entregué: ese cliente ya no está contigo." : "No lo entregué: tienes varios clientes y no sé para quién es. Mantén presionado el mensaje de ese cliente, toca «Responder» y escribe ahí."); return;
        }
        Cliente c = clientes.findById(l.clienteId).orElseThrow(); String t = m.path("type").asString("").equals("text") ? m.at("/text/body").asString("").strip() : "";
        String no = t.isEmpty() ? "por aquí solo se entregan mensajes de texto" : l.reparto.equals("ACEPTADO") && com.jlprime.api.bot.Agente.CORTESIA.matcher(t).matches() ? "escribe el mensaje que quieres que reciba " + c.nombre
                : c.baja ? c.nombre + " pidió no recibir mensajes" : c.ultimoEntranteEn == null || c.ultimoEntranteEn.isBefore(d.reloj.ahora().minus(java.time.Duration.ofHours(24))) ? "pasaron más de 24 horas desde que " + c.nombre + " escribió y WhatsApp ya no lo permite. Pide a la oficina que lo contacte" : null;
        if (no != null) { d.textoAlAsesor(l, a, "No lo entregué: " + no + "."); return; }
        t = t.substring(0, Math.min(3900, t.length()));
        Salida s = d.alCliente(l, c, "TEXTO", "*" + a.nombre + "*\n" + t, "PERSONA", null, false);
        bot.guardar(l, "PERSONA", t, s.canal, null, s.id); motor.atendido(l, a.nombre);
    }
    private static boolean atiende(Lead l) { return !l.cerrado() && List.of("ACEPTADO", "ATENDIDO").contains(l.reparto); }
    private Optional<Cliente> conocido(JsonNode n) { String id = n.at("/m/sender/id").asString(""); return n.path("canal").asString("").equals("FACEBOOK") ? clientes.findByFacebookId(id) : clientes.findByInstagramId(id); }

    /** Un mensaje directo de Messenger o Instagram, o el eco de lo que alguien contestó desde la página. */
    private void red(JsonNode n, String nombre) {
        JsonNode m = n.path("m"), g = m.path("message"); String canal = n.path("canal").asString(""), dice = g.path("text").asString(m.at("/postback/title").asString(""));
        if (g.path("is_echo").asBoolean(false)) {                // lo escribió la oficina desde Meta u otro sistema: aquí el bot se calla
            String para = m.at("/recipient/id").asString("");
            if (dice.isBlank() || salidas.nuestra(para, g.path("mid").asString(""), dice.strip(), d.reloj.ahora().minusSeconds(600))) return;
            (canal.equals("FACEBOOK") ? clientes.findByFacebookId(para) : clientes.findByInstagramId(para)).flatMap(c -> leads.abierto(c.id)).ifPresent(l -> { bot.guardar(l, "PERSONA", dice, canal, null, null); salidas.cancelarAutomaticas(l.id, "Ya le escribió una persona"); });
            return;
        }
        String id = m.at("/sender/id").asString(""); if (id.isBlank() || redes.propia(id)) return;
        String t = !dice.isBlank() ? dice : "[" + Map.of("image", "Imagen", "audio", "Nota de voz", "video", "Video", "file", "Documento", "location", "Ubicación").getOrDefault(g.at("/attachments/0/type").asString(""), "Mensaje no compatible") + "]";
        JsonNode r = g.has("referral") ? g.path("referral") : m.has("referral") ? m.path("referral") : m.at("/postback/referral"); String anuncio = r.at("/ads_context_data/ad_title").asString("").replaceAll("\\s+", " ").strip();
        Lead l = bot.llega(new Coordinador.Llegada(canal, nombre.isBlank() ? null : nombre, null, null, t.substring(0, Math.min(4000, t.length())), null, null, !anuncio.isEmpty() ? "Anuncio: " + anuncio.substring(0, Math.min(600, anuncio.length())) : r.path("ad_id").asString("").isEmpty() ? null : "Anuncio de Meta " + r.path("ad_id").asString(""), null, id));
        citas.respuesta(g.at("/quick_reply/payload").asString(m.at("/postback/payload").asString("")), null, l.clienteId);
    }
    /** Un formulario de anuncio: entra al reparto aunque no haya conversación. */
    private void formulario(JsonNode f) {
        String nombre = "", tel = null, correo = null; List<String> resto = new ArrayList<>();
        for (JsonNode x : f.path("field_data")) {
            String k = x.path("name").asString(""), v = x.at("/values/0").asString("").strip(); if (v.isEmpty()) continue;
            if (k.matches("full_name|first_name|last_name|nombre.*")) nombre = (nombre + " " + v).strip();
            else if (tel == null && k.matches("phone.*|.*tel[eé]fono.*|.*whatsapp.*|.*celular.*") && Coordinador.telefono(v) != null) tel = Coordinador.telefono(v);
            else if (correo == null && v.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) correo = v;
            else resto.add(k.replace('_', ' ') + ": " + v);
        }
        String texto = String.join("\n", resto), anuncio = java.util.stream.Stream.of("campaign_name", "ad_name").map(k -> f.path(k).asString("").strip()).filter(x -> !x.isEmpty()).distinct().collect(java.util.stream.Collectors.joining(" · "));
        if (tel == null && correo == null) { d.aviso("FORMULARIO_SIN_DATOS", "Llegó un formulario de Meta sin teléfono ni correo válidos" + (nombre.isBlank() ? "" : ", de " + nombre) + ". Revísenlo en el Centro de clientes potenciales de Meta."); return; }
        bot.llega(new Coordinador.Llegada("FORMULARIO", nombre, tel, correo, texto.substring(0, Math.min(2000, texto.length())), null, null, anuncio.isEmpty() ? null : "Anuncio: " + anuncio.substring(0, Math.min(600, anuncio.length())), null));
    }
    /** Los comentarios no son clientes ni entran al reparto: se avisa para que Marketing los conteste. */
    private void comentario(JsonNode n) {
        JsonNode v = n.path("m"); String t = v.path("message").asString(v.path("text").asString("")).replaceAll("\\s+", " ").strip(), quien = v.at("/from/name").asString(v.at("/from/username").asString("alguien")), liga = v.path("permalink_url").asString(v.at("/post/permalink_url").asString(""));
        d.aviso("COMENTARIO", "Marketing: comentario de " + quien + " en " + (n.path("canal").asString("").equals("FACEBOOK") ? "Facebook" : "Instagram") + (t.isEmpty() ? "" : ": «" + (t.length() > 300 ? t.substring(0, 299) + "…" : t) + "»") + (liga.matches("https://(www\\.)?(facebook|instagram)\\.com/\\S+") ? " " + liga : ""));
    }
    private void estado(JsonNode s) {
        salidas.findByWaId(s.path("id").asString("")).ifPresentOrElse(x -> {
            String e = s.path("status").asString("");
            if (e.equals("failed")) {
                x.estado = "FALLIDA"; x.error = "Meta no lo entregó (" + s.at("/errors/0/code").asString("") + ")"; LoggerFactory.getLogger(Recepcion.class).warn("Envío {}: {}", x.id, x.error);
                if (x.leadId != null) d.alerta(leads.findById(x.leadId).orElseThrow(), "ENVIO_FALLIDO", "Un mensaje de WhatsApp no se entregó", true);
                if (x.uso.startsWith("AVISO") && x.para.equals("ASESOR") && x.leadId != null) motor.avisoNoLlego(x.leadId, x.asesorId);
                if (x.uso.equals(com.jlprime.api.piloto.Avisos.USO)) avisos.noSalio(x, x.error);
                if (x.para.equals("DIRECCION")) d.alertaDelDia(x.uso.equals("ALERTA") ? "ALERTA_NO_SALIO" : "REPORTE_NO_SALIO", (x.uso.equals("ALERTA") ? "Una alerta" : "El reporte") + " a dirección no se entregó por WhatsApp. " + x.error);
            } else if (e.equals("delivered") && x.estado.equals("ENVIADA")) { x.estado = "ENTREGADA"; x.entregadaEn = d.reloj.ahora(); }
            else if (e.equals("read") && !x.estado.equals("FALLIDA")) { x.estado = "LEIDA"; if (x.entregadaEn == null) x.entregadaEn = d.reloj.ahora(); }
        }, () -> { if (salidas.findByEstado("ENVIANDO").stream().findAny().isPresent()) throw new IllegalStateException("El acuse llegó antes de guardar el envío"); });
    }
}
