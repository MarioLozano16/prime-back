package com.jlprime.api.asignacion;

import com.jlprime.api.bot.Lectura;
import com.jlprime.api.reparto.Reloj;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;

/**
 * Un segundo destino de avisos de Zernio, aparte del que ya se usa, para saber qué propiedad pidió quien escribe. Sin su secreto no existe.
 * No contesta, no asigna y no guarda el mensaje: solo la clave de la propiedad y si se vio completo.
 */
@RestController
@RequestMapping("/api/v1/webhooks/zernio-prospectos")
public class EventosZernio {
    private static final Duration VIGENCIA = Duration.ofMinutes(5);
    private final String secreto; private final JdbcTemplate jdbc; private final Reloj reloj; private final ObjectMapper json;
    public EventosZernio(@Value("${jlprime.asignacion.zernio-secreto:}") String secreto, JdbcTemplate jdbc, Reloj reloj, ObjectMapper json) { this.secreto = secreto.strip(); this.jdbc = jdbc; this.reloj = reloj; this.json = json; }

    @PostMapping public ResponseEntity<Void> recibir(@RequestBody byte[] cuerpo, @RequestHeader(name = "webhook-id", defaultValue = "") String id, @RequestHeader(name = "webhook-timestamp", defaultValue = "") String hora, @RequestHeader(name = "webhook-signature", defaultValue = "") String firma) {
        if (secreto.isEmpty()) return ResponseEntity.notFound().build(); if (id.isBlank() || id.length() > 200 || !hora.matches("\\d{9,11}") || Duration.between(Instant.ofEpochSecond(Long.parseLong(hora)), reloj.ahora()).abs().compareTo(VIGENCIA) > 0 || !firmado(id, hora, cuerpo, firma)) return ResponseEntity.status(401).build();
        JsonNode r; try { r = json.readTree(cuerpo); } catch (tools.jackson.core.JacksonException e) { return ResponseEntity.badRequest().build(); } if (!r.path("type").asString("").equals("message.received")) return ResponseEntity.noContent().build();
        JsonNode x = r.path("data"), m = x.path("object"), ref = x.at("/metadata/referral"); String toco = x.at("/metadata/referredProduct/product_retailer_id").asString("").strip(), producto = toco.isEmpty() ? null : delInventario(toco); if (m.path("direction").asString("incoming").startsWith("out")) return ResponseEntity.noContent().build(); String texto = m.path("message").asString(""), tel = Relaciones.diez(x.at("/sender/phoneNumber").asString(m.path("senderPhoneNumber").asString("")));
        String anuncio = String.join(" ", ref.path("headline").asString(""), ref.path("body").asString(""), ref.path("source_url").asString(""), ref.path("ref").asString(""), ref.at("/ads_context_data/ad_title").asString(""), x.at("/metadata/ad/name").asString("")).strip(); String dijo = clave(texto), trae = clave(anuncio), clave = dijo != null ? dijo : producto != null ? producto : trae;
        boolean ve = !texto.isBlank() || !anuncio.isBlank() || !toco.isEmpty(); Instant en = Instant.ofEpochSecond(Long.parseLong(hora)); for (String c : List.of("createdAt", "sentAt")) { Instant i = Relaciones.fecha(m.path(c).asString(null)); if (i != null) en = i; }
        jdbc.update("insert into zernio_evento(id, tipo, conversacion, telefono, clave, origen, dudas, dicho_en, recibido_en, anuncio, anuncio_nombre, campana) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (id) do nothing", id, "message.received", x.at("/conversation/id").asString(null), tel, clave, dijo != null ? "MENSAJE" : producto != null ? "PRODUCTO" : trae != null ? "ANUNCIO" : ref.isObject() ? "ANUNCIO" : null,
            tel == null ? "Sin teléfono: no se puede unir al prospecto" : !ve ? "No traía texto" : clave == null && ref.isObject() ? "Vino de un anuncio que no dice qué propiedad" : clave == null && !toco.isEmpty() ? "Tocó un producto del catálogo que no está en el inventario" : null, Timestamp.from(en), Timestamp.from(reloj.ahora()), corto(x.at("/metadata/ad/adId"), ref.path("source_id"), x.at("/metadata/ad/platformPostId")), corto(x.at("/metadata/ad/name"), ref.path("headline")), corto(x.at("/metadata/ad/campaignName"), x.at("/metadata/ad/campaignId"))); return ResponseEntity.noContent().build();
    }
    /** El catálogo de WhatsApp trae el identificador tal cual, sin la palabra «propiedad» que busca Lectura. */
    private String delInventario(String id) { return jdbc.queryForList("select clave from propiedad where not prueba and lower(regexp_replace(clave, '--\\d+$', '')) = lower(regexp_replace(?, '--\\d+$', ''))", String.class, id).stream().findFirst().orElse(null); }
    /** El primero que traiga algo. */
    private static String corto(JsonNode... xs) { for (JsonNode n : xs) { String s = n.asString("").strip(); if (!s.isEmpty()) return s.substring(0, Math.min(200, s.length())); } return null; }
    /** «propiedad bonita» no es una clave: tiene que traer números o ser de las que da 21Online. */
    private static String clave(String s) { String k = s.isBlank() ? null : Lectura.de(s).clave(); return k != null && k.matches("(?i).*\\d{4,}.*|GI-.+") ? k : null; }
    /** «v1,firma», y puede traer varias mientras se cambia el secreto. */
    private boolean firmado(String id, String hora, byte[] cuerpo, String firma) {
        try {
            byte[] k = secreto.startsWith("whsec_") ? Base64.getDecoder().decode(secreto.substring(6)) : secreto.getBytes(StandardCharsets.UTF_8); Mac h = Mac.getInstance("HmacSHA256"); h.init(new SecretKeySpec(k, "HmacSHA256")); h.update((id + "." + hora + ".").getBytes(StandardCharsets.UTF_8)); byte[] bien = Base64.getEncoder().encode(h.doFinal(cuerpo));
            for (String s : firma.split(" ")) if (s.startsWith("v1,") && MessageDigest.isEqual(bien, s.substring(3).getBytes(StandardCharsets.UTF_8))) return true; return false;
        } catch (GeneralSecurityException | IllegalArgumentException e) { return false; }
    }
}
