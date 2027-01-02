package com.jlprime.api.canal;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;

/** Entrada de Meta: comprueba la firma, guarda el evento una sola vez y contesta de inmediato. */
@RestController
@RequestMapping({"/api/webhooks/whatsapp", "/api/v1/webhooks/whatsapp"})
public class Webhook {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Webhook.class);
    private final Config.Whatsapp cfg; private final ObjectMapper json; private final JdbcTemplate jdbc; private final Reloj reloj; private final Redes redes; private final com.jlprime.api.asistente.Linea interno; private final Runnable plantillas;
    public Webhook(Config cfg, ObjectMapper json, JdbcTemplate jdbc, Reloj reloj, Redes redes, com.jlprime.api.asistente.Linea interno, Whatsapp wa) { this.plantillas = () -> Thread.startVirtualThread(wa::plantillas); this.interno = interno; this.redes = redes; this.cfg = cfg.whatsapp(); this.json = json; this.jdbc = jdbc; this.reloj = reloj; }

    @GetMapping
    public ResponseEntity<String> verificar(@RequestParam(name = "hub.mode", defaultValue = "") String modo, @RequestParam(name = "hub.verify_token", defaultValue = "") String token,
                                            @RequestParam(name = "hub.challenge", defaultValue = "") String reto) {
        boolean ok = modo.equals("subscribe") && !cfg.verifyToken().isBlank() && igual(token, cfg.verifyToken()) && reto.matches("[\\w-]{1,200}");
        return ok ? ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(reto) : ResponseEntity.status(403).build();
    }
    @PostMapping
    public ResponseEntity<Void> recibir(@RequestBody byte[] cuerpo, @RequestHeader(name = "X-Hub-Signature-256", defaultValue = "") String firma) {
        if (cfg.appSecret().isBlank() || !igual(firma, "sha256=" + hmac(cuerpo, cfg.appSecret()))) {
            if (!firma.isBlank()) LOG.warn("Webhook rechazado: la firma no corresponde a META_APP_SECRET");
            return ResponseEntity.status(401).build();
        }
        JsonNode raiz = json.readTree(cuerpo);
        String objeto = raiz.path("object").asString("");
        if (List.of("page", "instagram").contains(objeto)) { for (JsonNode e : raiz.path("entry")) redes(objeto, e); return ResponseEntity.ok().build(); }
        for (JsonNode e : raiz.path("entry")) for (JsonNode ch : e.path("changes")) {
            JsonNode v = ch.path("value");
            if (ch.path("field").asString("").equals("message_template_status_update")) { LOG.info("WhatsApp, plantilla {}: {}", v.path("message_template_name").asString("").replaceAll("\\W", ""), v.path("event").asString("").replaceAll("\\W", "")); plantillas.run(); continue; }
            String numero = v.at("/metadata/phone_number_id").asString(""); boolean mensajes = ch.path("field").asString("").equals("messages"), equipo = mensajes && interno.esSuyo(numero);       // el asistente del equipo se separa aquí, antes de todo lo de clientes
            if (equipo && !numero.equals(cfg.phoneId())) { v.path("messages").forEach(interno::recibe); v.path("statuses").forEach(interno::estado); continue; }
            if (!mensajes || !numero.equals(cfg.phoneId())) { LOG.warn("Webhook de otro número o campo ({}): no se procesa", ch.path("field").asString("").replaceAll("\\W", "")); continue; }
            LOG.info("Webhook: {} mensajes, {} estados", v.path("messages").size(), v.path("statuses").size());
            for (JsonNode m : v.path("messages")) {
                if (equipo && suyo(() -> interno.recibe(m))) { escribio(m); continue; }
                String nombre = "";
                for (JsonNode c : v.path("contacts")) if (c.path("wa_id").asString("").equals(m.path("from").asString(""))) nombre = c.at("/profile/name").asString("");
                guardar(m.path("id").asString(""), "MENSAJE", json.writeValueAsString(Map.of("nombre", nombre, "m", m)));
            }
            for (JsonNode s : v.path("statuses")) if (!equipo || !suyo(() -> interno.estado(s))) guardar(s.path("id").asString("") + ":" + s.path("status").asString(""), "ESTADO", json.writeValueAsString(s));
        }
        return ResponseEntity.ok().build();
    }
    /** Una falla del asistente nunca detiene una ficha ni un reporte: lo que no pudo tomar sigue su camino de siempre. */
    private static boolean suyo(java.util.function.BooleanSupplier x) { try { return x.getAsBoolean(); } catch (RuntimeException e) { LOG.error("Asistente interno, webhook: {}", e.getClass().getSimpleName()); return false; } }
    /** Escribirle al asistente también abre las 24 horas en que su ficha puede ir sin plantilla. */
    private void escribio(JsonNode m) { suyo(() -> jdbc.update("insert into aviso_contacto(telefono, escribio_en) values (?, ?) on conflict (telefono) do update set escribio_en = excluded.escribio_en", com.jlprime.api.bot.Coordinador.telefono(m.path("from").asString("")), java.sql.Timestamp.from(reloj.ahora())) > 0); }
    /** Mensajes directos, formularios de anuncios y comentarios de la página. */
    private void redes(String objeto, JsonNode e) {
        String canal = redes.canal(objeto, e.path("id").asString(""));
        if (canal == null) { LOG.warn("Webhook de una página que no está conectada: no se procesa"); return; }
        for (JsonNode m : e.path("messaging")) {
            String id = m.at("/message/mid").asString(m.at("/postback/mid").asString(""));
            if (!m.has("message") && !m.has("postback") || m.at("/message/is_deleted").asBoolean(false)) continue;       // leídos, entregas y reacciones no son mensajes
            guardar(id, "RED", json.writeValueAsString(Map.of("canal", canal, "m", m)));
        }
        for (JsonNode ch : e.path("changes")) {
            JsonNode v = ch.path("value"); String campo = ch.path("field").asString("");
            if (campo.equals("leadgen")) guardar("leadgen:" + v.path("leadgen_id").asString(""), "FORMULARIO", json.writeValueAsString(v));
            else if (campo.equals("comments") || campo.equals("feed") && v.path("item").asString("").equals("comment") && v.path("verb").asString("").equals("add"))
                if (!redes.propia(v.at("/from/id").asString(""))) guardar("comentario:" + v.path("comment_id").asString(v.path("id").asString("")), "COMENTARIO", json.writeValueAsString(Map.of("canal", canal, "m", v)));
        }
    }
    private void guardar(String externo, String clase, String cuerpo) {
        if (externo.isBlank()) return;
        jdbc.update("insert into entrada(externo, clase, cuerpo, recibida_en) values (?, ?, ?::jsonb, ?) on conflict (externo) do nothing", externo, clase, cuerpo, java.sql.Timestamp.from(reloj.ahora()));
    }
    static boolean igual(String a, String b) { return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }
    public static String hmac(byte[] cuerpo, String secreto) {
        try {
            Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(secreto.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(m.doFinal(cuerpo));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
