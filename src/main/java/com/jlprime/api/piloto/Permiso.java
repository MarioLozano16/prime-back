package com.jlprime.api.piloto;

import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.reparto.Reloj;
import java.time.*;
import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** La puerta del piloto. Cerrada salvo que todo coincida: teléfono completo, cuenta, perfil, número institucional, canal, conversación y participante. */
@Component
@EnableConfigurationProperties(Permiso.Datos.class)
public class Permiso {
    @ConfigurationProperties("jlprime.zernio")
    public record Datos(String apiKey, boolean enabled, boolean pilotEnabled, boolean sendEnabled, boolean emergencyStop, String accountId, String profileId, String numero, String testPhone, String conversationId) { }
    public record Conversacion(String id, JsonNode datos) { }
    private final Datos c; private final Zernio z; private final Reloj reloj; private Instant cuentaHasta = Instant.EPOCH;
    public Permiso(Datos c, Zernio z, Reloj reloj) { this.c = c; this.z = z; this.reloj = reloj; }
    private static boolean vacio(String s) { return s == null || s.isBlank(); }
    /** Con lada de país siempre: diez dígitos sueltos no identifican a nadie. */
    static String completo(String s) { String n = s == null || !s.matches("[+\\d ()-]*") ? "" : s.replaceAll("\\D", ""); return n.matches("521?\\d{10}") ? "52" + n.substring(n.length() - 10) : n.matches("(?!52)\\d{11,14}") ? n : null; }
    public String telefono() { return completo(c.testPhone()); }
    /** ¿Ese es el número que atiende a los clientes? */
    public boolean institucional(String n) { String x = completo(c.numero()); return x != null && n != null && n.endsWith(x.substring(x.length() - 10)); }
    public String cuenta() { return c.accountId().strip(); }
    public boolean envia() { return c.sendEnabled(); }
    public boolean paroFijo() { return c.emergencyStop(); }
    /** Lo que falta en Render, sin decir valores. */
    public List<String> faltan() {
        var f = new ArrayList<String>();
        if (!c.enabled()) f.add("ZERNIO_ENABLED"); if (!c.pilotEnabled()) f.add("ZERNIO_PILOT_ENABLED"); if (vacio(c.apiKey())) f.add("ZERNIO_API_KEY"); if (vacio(c.accountId())) f.add("ZERNIO_ACCOUNT_ID"); if (vacio(c.profileId())) f.add("ZERNIO_PROFILE_ID");
        if (completo(c.numero()) == null) f.add("ZERNIO_NUMERO"); if (telefono() == null) f.add("ZERNIO_TEST_PHONE"); else if (telefono().equals(completo(c.numero()))) f.add("ZERNIO_TEST_PHONE distinto del institucional");
        return f;
    }
    public boolean conLlave() { return !vacio(c.apiKey()); }
    /** La cuenta es de WhatsApp, del perfil JL Prime y del número institucional. Se vuelve a ver cada diez minutos. */
    void olvidar() { cuentaHasta = Instant.EPOCH; }
    public void cuentaCorrecta() {
        if (reloj.ahora().isBefore(cuentaHasta)) return;
        JsonNode a = z.cuenta(cuenta());
        if (!a.path("id").asString("").equals(cuenta()) || !a.path("platform").asString("").equals("whatsapp")) throw new IllegalStateException("La cuenta configurada no es de WhatsApp");
        if (!a.path("profileId").asString("").equals(c.profileId().strip())) throw new IllegalStateException("La cuenta no es del perfil configurado");
        if (telefonos(a).stream().noneMatch(completo(c.numero())::equals)) throw new IllegalStateException("La cuenta no muestra el número institucional configurado");
        cuentaHasta = reloj.ahora().plus(Duration.ofMinutes(10));
    }
    /** Busca directamente la conversación del teléfono autorizado; nunca recorre las de otros. */
    public Conversacion conversacion(String fija) {
        cuentaCorrecta(); String t = telefono();
        String id = !vacio(fija) ? fija : !vacio(c.conversationId()) ? c.conversationId().strip() : null;
        if (id == null) {        // se busca por los diez dígitos, y solo vale quien tenga exactamente el teléfono completo
            var hay = new ArrayList<JsonNode>(); z.buscar(t.substring(t.length() - 10), cuenta()).path("data").forEach(hay::add);
            id = hay.stream().filter(x -> ajena(x, null) == null).map(x -> x.path("id").asString("")).findFirst().orElse(null);
            if (id == null) throw new IllegalStateException(hay.isEmpty() ? "El teléfono autorizado todavía no tiene conversación en el número institucional" : hay.stream().allMatch(x -> telefonos(x).isEmpty()) ? "Zernio tiene la conversación sin teléfono comprobable" : "Ninguna conversación es exactamente la del teléfono autorizado");
        }
        JsonNode x = z.conversacion(id, cuenta()); String no = ajena(x, vacio(fija) && !vacio(c.conversationId()) ? null : id); if (no != null) throw new IllegalStateException(no); return new Conversacion(x.path("id").asString(""), x);
    }
    /** Por qué esta conversación no es la autorizada; null si lo es. */
    String ajena(JsonNode x, String fija) {
        String id = x.path("id").asString("");
        if (id.isEmpty() || !vacio(fija) && !id.equals(fija)) return "La conversación no es la autorizada";
        if (!deLaCuenta(x)) return "La conversación no es de la cuenta autorizada";
        return telefono().equals(participante(x)) ? null : "El participante no es el teléfono autorizado";
    }
    private boolean deLaCuenta(JsonNode x) { return x.path("platform").asString("").equals("whatsapp") && x.path("accountId").asString("").equals(cuenta()); }
    /** El teléfono completo del cliente; null si la conversación no es de esta cuenta o no se puede comprobar que sea de una sola persona. */
    String participante(JsonNode x) {
        if (!deLaCuenta(x) || x.path("isGroup").asBoolean(false)) return null; var quien = new HashSet<String>(); for (String k : List.of("participantId", "participantUsername", "platformConversationId")) quien.add(completo(x.path(k).asString("")));
        x.path("participants").forEach(p -> { quien.add(completo(p.path("id").asString(""))); quien.add(completo(p.path("username").asString(""))); });
        quien.remove(null); return quien.size() == 1 && !quien.contains(completo(c.numero())) ? quien.iterator().next() : null;
    }
    /** Quién mandó este mensaje del cliente. Sin teléfono comprobable no se procesa. */
    boolean de(String quien, JsonNode m, String conversacion) {
        String tel = m.path("senderPhoneNumber").asString(""), t = completo(tel.isEmpty() ? m.path("senderId").asString("") : tel);
        return quien != null && quien.equals(t) && conversacion.equals(m.path("conversationId").asString("")) && cuenta().equals(m.path("accountId").asString("")) && m.path("platform").asString("").equals("whatsapp");
    }
    private static Set<String> telefonos(JsonNode n) {
        var r = new HashSet<String>();
        if (n.isString()) { String s = n.asString(""); if (s.length() < 40 && s.matches("[+\\d ()-]{11,}") && completo(s) != null) r.add(completo(s)); } else n.forEach(x -> r.addAll(telefonos(x)));
        return r;
    }
}
