package com.jlprime.api.asistente;

import com.jlprime.api.Config;
import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/**
 * El número del asistente interno y sus interruptores. Para contestar hacen falta los de Render y los de Salvia; si falta uno, no sale nada.
 * Lo que llega a este número se guarda aparte: nunca entra al flujo de clientes.
 */
@Component
public class Linea {
    static final List<String> ESTADOS = List.of("APAGADO", "PRUEBAS", "ACTIVO", "PAUSA", "MANTENIMIENTO");
    private final boolean enabled, envia, pruebas, sustituye; private final String numero, bot; private final Whatsapp wa; private final boolean conLlave; private final JdbcTemplate jdbc; private final ObjectMapper json; private final Datos d;
    public Linea(Config cfg, @Value("${jlprime.asistente.enabled:false}") boolean enabled, @Value("${jlprime.asistente.envia:false}") boolean envia, @Value("${jlprime.asistente.pruebas:true}") boolean pruebas, @Value("${jlprime.asistente.phone-id:}") String numero,
                 @Value("${jlprime.asistente.token:}") String token, @Value("${jlprime.asistente.sustituye-bot:false}") boolean sustituye, JdbcTemplate jdbc, ObjectMapper json, Datos d) {
        this.enabled = enabled; this.envia = envia; this.pruebas = pruebas; this.sustituye = sustituye; this.numero = numero.strip(); this.jdbc = jdbc; this.json = json; this.d = d;
        var w = cfg.whatsapp(); this.bot = w.phoneId() == null ? "" : w.phoneId(); String llave = token.isBlank() ? w.token() : token.strip();
        var suyo = new Config.Whatsapp(true, llave, this.numero, null, null, w.appSecret(), w.version(), null); this.conLlave = suyo.listo();
        this.wa = new Whatsapp(new Config(null, null, null, false, null, null, false, suyo, null, null, null, null), "https://graph.facebook.com", "");
    }
    /** Con el mismo número del bot de clientes no se enciende por accidente: hay que pedir expresamente que lo sustituya. */
    private boolean choca() { return numero.equals(bot) && !sustituye; }
    public boolean encendida() { return enabled && !numero.isEmpty() && !choca(); }
    public boolean esSuyo(String phoneId) { return encendida() && numero.equals(phoneId); }
    public List<String> faltan() {
        List<String> f = new ArrayList<>(); if (!enabled) f.add("INTERNAL_ASSISTANT_ENABLED"); if (numero.isEmpty()) f.add("INTERNAL_ASSISTANT_PHONE_NUMBER_ID"); else if (choca()) f.add("INTERNAL_ASSISTANT_REPLACES_BOT"); if (!envia) f.add("INTERNAL_ASSISTANT_SEND_ENABLED"); if (!conLlave && !numero.isEmpty()) f.add("WHATSAPP_ACCESS_TOKEN"); return f;
    }
    public boolean pruebasFijas() { return pruebas; }
    public String valor(String clave) { return jdbc.queryForObject("select valor from asistente_config where clave = ?", String.class, clave); }
    int numero(String clave) { return Integer.parseInt(valor(clave).strip()); }
    BigDecimal monto(String clave) { return new BigDecimal(valor(clave).strip()); }
    boolean si(String clave) { return valor(clave).equals("si"); }
    Set<String> apagadas() { return new HashSet<>(Arrays.asList(valor("herramientas_apagadas").split("\\s*,\\s*"))); }
    /** El de Salvia, salvo que Render obligue a quedarse en pruebas. */
    public String estado() { String e = valor("estado"); return e.equals("ACTIVO") && pruebas ? "PRUEBAS" : e; }
    public boolean envia() { return encendida() && envia && conLlave && si("envios") && !List.of("APAGADO", "PAUSA").contains(estado()); }

    /** Guarda un mensaje una sola vez. Devuelve false si no era para el asistente: solo pasa cuando ocupa el número del bot y alguien contesta un aviso de la operación. */
    public boolean recibe(JsonNode m) {
        String id = m.path("id").asString(""), tipo = m.path("type").asString(""), citado = m.at("/context/id").asString("");
        if (numero.equals(bot) && (tipo.equals("button") || tipo.equals("interactive") || !citado.isEmpty() && jdbc.queryForObject("select count(*) from salida where wa_id = ? and para <> 'CLIENTE'", Integer.class, citado) > 0)) return false;
        String tel = Accesos.e164(m.path("from").asString("")); if (id.isBlank() || tel == null) return true;
        String t = m.at("/text/body").asString(""); Map<String, Object> c = new LinkedHashMap<>(); c.put("tipo", tipo); c.put("texto", t.substring(0, Math.min(4000, t.length()))); c.put("audio", m.at("/audio/id").asString(""));
        jdbc.update("insert into asistente_entrada(externo, telefono, cuerpo, recibida_en) values (?, ?, ?::jsonb, ?) on conflict (externo) do nothing", id, tel, json.writeValueAsString(c), Timestamp.from(d.reloj.ahora())); return true;
    }
    /** Entregado, leído o fallido. False si ese envío no es del asistente. */
    public boolean estado(JsonNode s) {
        String id = s.path("id").asString(""); if (id.isEmpty() || jdbc.queryForObject("select count(*) from asistente_envio where wa_id = ?", Integer.class, id) == 0) return !numero.equals(bot);
        switch (s.path("status").asString("")) {
            case "delivered" -> jdbc.update("update asistente_envio set estado = 'ENTREGADO' where wa_id = ? and estado = 'ENVIADO'", id);
            case "read" -> jdbc.update("update asistente_envio set estado = 'LEIDO' where wa_id = ? and estado in ('ENVIADO','ENTREGADO')", id);
            case "failed" -> jdbc.update("update asistente_envio set estado = 'FALLIDO', error = ? where wa_id = ?", "Meta no lo entregó (" + s.at("/errors/0/code").asString("").replaceAll("\\D", "") + ")", id);
            default -> { }
        }
        return true;
    }
    /** La única salida del asistente: texto, a un solo número. */
    public String enviar(String e164, String cuerpo) { Salida s = new Salida(); s.telefono = e164.substring(1); s.tipo = "TEXTO"; s.cuerpo = cuerpo; return wa.enviar(s); }
    public byte[] audio(String id) { return wa.audio(id); }
    public void leido(String waId) { wa.leido(waId, true); }

    private static final Map<String, String> FORMA = Map.ofEntries(Map.entry("modelo", "AUTO|ECONOMICO|AVANZADO"), Map.entry("presupuesto_dia_usd", "\\d{1,2}(\\.\\d{1,2})?"), Map.entry("presupuesto_mes_usd", "\\d{1,3}(\\.\\d{1,2})?"), Map.entry("limite_dia", "\\d{1,5}"), Map.entry("limite_persona_dia", "\\d{1,4}"), Map.entry("limite_persona_mes", "\\d{1,5}"), Map.entry("memoria", "si|no"),
        Map.entry("memoria_horas", "[1-9]|[1-9]\\d|1[0-5]\\d|16[0-8]"), Map.entry("resultados", "[345]"), Map.entry("audios", "si|no"), Map.entry("retencion_dias", "[1-9]\\d{0,2}"), Map.entry("mensaje_mantenimiento", "(?s).{5,500}"), Map.entry("herramientas_apagadas", "[a-z_, ]{0,1000}"));
    public List<Map<String, Object>> configuracion() { return jdbc.queryForList("select clave, valor, nota from asistente_config order by clave"); }
    public void configurar(String clave, String valor, Usuario u) {
        String v = valor == null ? "" : valor.strip(); if (!FORMA.containsKey(clave)) throw new IllegalArgumentException("Eso no se cambia aquí"); if (!v.matches(FORMA.get(clave))) throw new IllegalArgumentException("Ese valor no es válido");
        if (clave.equals("herramientas_apagadas")) for (String h : v.split("\\s*,\\s*")) if (!h.isEmpty() && Caja.TODAS.stream().noneMatch(x -> x.nombre().equals(h))) throw new IllegalArgumentException("La herramienta «" + h + "» no existe");
        jdbc.update("update asistente_config set valor = ? where clave = ?", v, clave); d.auditar(u, "ASISTENTE_CONFIG", clave, Formato.corta(v, 200));
    }
    public void estado(String estado, Usuario u) { if (!ESTADOS.contains(estado)) throw new IllegalArgumentException("Estado desconocido"); jdbc.update("update asistente_config set valor = ? where clave = 'estado'", estado); d.auditar(u, "ASISTENTE_ENCENDIDO", "Asistente interno", estado.toLowerCase()); }
    /** Al parar, lo que estaba por salir se retiene y ya no se manda después. */
    public void envios(boolean si, Usuario u) { jdbc.update("update asistente_config set valor = ? where clave = 'envios'", si ? "si" : "no"); if (!si) jdbc.update("update asistente_envio set estado = 'RETENIDO' where estado = 'PENDIENTE'"); d.auditar(u, "ASISTENTE_ENVIOS", "Asistente interno", si ? "permitidos" : "detenidos"); }
}
