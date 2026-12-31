package com.jlprime.api.asignacion;

import com.jlprime.api.reparto.Reloj;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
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
    private final String secreto; private final Reloj reloj; private final ObjectMapper json; private final Identificador cual;
    public EventosZernio(@Value("${jlprime.asignacion.zernio-secreto:}") String secreto, Reloj reloj, ObjectMapper json, Identificador cual) { this.secreto = secreto.strip(); this.reloj = reloj; this.json = json; this.cual = cual; }

    @PostMapping public ResponseEntity<Void> recibir(@RequestBody byte[] cuerpo, @RequestHeader(name = "webhook-id", defaultValue = "") String id, @RequestHeader(name = "webhook-timestamp", defaultValue = "") String hora, @RequestHeader(name = "webhook-signature", defaultValue = "") String firma) {
        if (secreto.isEmpty()) return ResponseEntity.notFound().build(); if (id.isBlank() || id.length() > 200 || !hora.matches("\\d{9,11}") || Duration.between(Instant.ofEpochSecond(Long.parseLong(hora)), reloj.ahora()).abs().compareTo(VIGENCIA) > 0 || !firmado(id, hora, cuerpo, firma)) return ResponseEntity.status(401).build();
        JsonNode r; try { r = json.readTree(cuerpo); } catch (tools.jackson.core.JacksonException e) { return ResponseEntity.badRequest().build(); } if (!r.path("type").asString("").equals("message.received")) return ResponseEntity.noContent().build();
        JsonNode x = r.path("data"), m = x.path("object"); if (m.path("direction").asString("incoming").startsWith("out")) return ResponseEntity.noContent().build(); Instant en = Instant.ofEpochSecond(Long.parseLong(hora)); for (String c : List.of("createdAt", "sentAt")) { Instant i = Relaciones.fecha(m.path(c).asString(null)); if (i != null) en = i; }
        cual.anota(id, x.at("/conversation/id").asString(null), Relaciones.diez(x.at("/sender/phoneNumber").asString(m.path("senderPhoneNumber").asString(""))), m.path("message").asString(""), x.path("metadata"), null, en, reloj.ahora());
        return ResponseEntity.noContent().build();
    }
    /** «v1,firma», y puede traer varias mientras se cambia el secreto. */
    private boolean firmado(String id, String hora, byte[] cuerpo, String firma) {
        try {
            byte[] k = secreto.startsWith("whsec_") ? Base64.getDecoder().decode(secreto.substring(6)) : secreto.getBytes(StandardCharsets.UTF_8); Mac h = Mac.getInstance("HmacSHA256"); h.init(new SecretKeySpec(k, "HmacSHA256")); h.update((id + "." + hora + ".").getBytes(StandardCharsets.UTF_8)); byte[] bien = Base64.getEncoder().encode(h.doFinal(cuerpo));
            for (String s : firma.split(" ")) if (s.startsWith("v1,") && MessageDigest.isEqual(bien, s.substring(3).getBytes(StandardCharsets.UTF_8))) return true; return false;
        } catch (GeneralSecurityException | IllegalArgumentException e) { return false; }
    }
}
