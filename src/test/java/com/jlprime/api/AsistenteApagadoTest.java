package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jlprime.api.asistente.*;
import com.jlprime.api.reparto.Datos;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/** Como queda en producción: sin sus variables, el asistente interno no existe para nadie y el bot de clientes sigue igual. */
class AsistenteApagadoTest extends Base {
    @Autowired Linea linea; @Autowired ObjectMapper json; @Autowired Datos d; @Autowired Config cfg;
    @Autowired Accesos accesos; Linea con(boolean enabled, String numero, boolean comparte) { return new Linea(cfg, enabled, true, false, numero, "", comparte, jdbc, json, d, accesos); }
    @Test void apagadoDeOrigen() { assertThat(linea.encendida()).isFalse(); assertThat(linea.envia()).isFalse(); assertThat(linea.esSuyo("100")).isFalse(); assertThat(linea.esSuyo("")).isFalse(); assertThat(linea.pruebasFijas()).isTrue(); assertThat(linea.faltan()).contains("INTERNAL_ASSISTANT_ENABLED", "INTERNAL_ASSISTANT_PHONE_NUMBER_ID", "INTERNAL_ASSISTANT_SEND_ENABLED"); }
    @Test void elNumeroDelBotNoSeTomaPorAccidente() { assertThat(con(true, "100", false).esSuyo("100")).isFalse(); assertThat(con(true, "100", false).faltan()).contains("INTERNAL_ASSISTANT_SHARED_NUMBER"); assertThat(con(true, "100", true).esSuyo("100")).isTrue(); assertThat(con(false, "100", true).esSuyo("100")).isFalse(); assertThat(con(true, "", true).esSuyo("100")).as("sin número propio, el de las fichas").isTrue(); assertThat(con(true, "", false).encendida()).isFalse(); }
    Map<String, Object> dice(String id, String de, String tipo, Object... mas) { var m = new java.util.HashMap<String, Object>(Map.of("id", id, "from", "521" + de, "type", tipo, "text", Map.of("body", "hola"))); for (int i = 0; i < mas.length; i += 2) m.put((String) mas[i], mas[i + 1]); return m; }
    boolean toma(Linea x, Map<String, Object> m) { return x.recibe(json.valueToTree(m)); }
    void modo(String v) { jdbc.update("update asistente_config set valor = ? where clave = 'estado'", v); }
    @Test void comparteElNumeroSinTocarLasFichas() {
        jdbc.execute("truncate asistente_acceso, asistente_entrada restart identity cascade"); jdbc.update("insert into asistente_acceso(nombre, telefono, rol, estado, prueba, creado_en, actualizado_en) values ('QA', '+527771110001', 'ASESOR', 'ACTIVO', true, now(), now()), ('Otra', '+527771110002', 'ASESOR', 'ACTIVO', false, now(), now()), ('Baja', '+527771110003', 'ASESOR', 'SUSPENDIDO', true, now(), now())");
        jdbc.update("insert into salida(para, telefono, tipo, cuerpo, automatica, uso, estado, wa_id, no_antes, creada_en) values ('ASESOR', '7771110001', 'TEXTO', 'Ficha', true, 'AVISO', 'ENTREGADA', 'wamid.ficha', now(), now())"); Linea x = con(true, "", true); String qa = "7771110001";
        for (String m : List.of("APAGADO", "PAUSA")) { modo(m); assertThat(toma(x, dice("a" + m, qa, "text"))).as(m).isFalse(); } modo("PRUEBAS"); assertThat(toma(x, dice("p1", qa, "text"))).isTrue(); assertThat(toma(x, dice("p1", qa, "text"))).as("duplicado").isTrue(); assertThat(toma(x, dice("p2", "7771110002", "text"))).as("en pruebas, solo los de prueba").isFalse();
        modo("ACTIVO"); assertThat(toma(x, dice("t2", "7771110002", "text"))).isTrue(); assertThat(toma(x, dice("t3", "7771110003", "text"))).as("suspendido").isFalse(); assertThat(toma(x, dice("t4", "7779990009", "text"))).as("desconocido").isFalse(); assertThat(toma(x, dice("t5", qa, "audio", "audio", Map.of("id", "5")))).isTrue();
        for (String t : List.of("button", "interactive", "reaction", "system", "sticker", "order")) assertThat(toma(x, dice("x" + t, qa, t))).as(t).isFalse(); assertThat(toma(x, dice("c1", qa, "text", "context", Map.of("id", "wamid.ficha")))).as("responde a su ficha").isFalse(); assertThat(toma(x, dice("c2", qa, "text", "context", Map.of("id", "wamid.otro")))).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from asistente_entrada", Integer.class)).isEqualTo(4); assertThat(x.estado(json.valueToTree(Map.of("id", "wamid.ficha", "status", "read")))).as("el recibo de una ficha no es del asistente").isFalse(); modo("APAGADO"); jdbc.execute("truncate asistente_acceso, asistente_entrada restart identity cascade");
    }
}
