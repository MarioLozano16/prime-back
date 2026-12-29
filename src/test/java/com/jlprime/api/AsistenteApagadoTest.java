package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jlprime.api.asistente.Linea;
import com.jlprime.api.reparto.Datos;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/** Como queda en producción: sin sus variables, el asistente interno no existe para nadie y el bot de clientes sigue igual. */
class AsistenteApagadoTest extends Base {
    @Autowired Linea linea; @Autowired ObjectMapper json; @Autowired Datos d; @Autowired Config cfg;
    Linea con(boolean enabled, String numero, boolean sustituye) { return new Linea(cfg, enabled, true, false, numero, "", sustituye, jdbc, json, d); }
    @Test void apagadoDeOrigen() { assertThat(linea.encendida()).isFalse(); assertThat(linea.envia()).isFalse(); assertThat(linea.esSuyo("100")).isFalse(); assertThat(linea.esSuyo("")).isFalse(); assertThat(linea.pruebasFijas()).isTrue(); assertThat(linea.faltan()).contains("INTERNAL_ASSISTANT_ENABLED", "INTERNAL_ASSISTANT_PHONE_NUMBER_ID", "INTERNAL_ASSISTANT_SEND_ENABLED"); }
    @Test void elNumeroDelBotNoSeTomaPorAccidente() { assertThat(con(true, "100", false).esSuyo("100")).isFalse(); assertThat(con(true, "100", false).faltan()).contains("INTERNAL_ASSISTANT_REPLACES_BOT"); assertThat(con(true, "100", true).esSuyo("100")).isTrue(); assertThat(con(false, "100", true).esSuyo("100")).isFalse(); }
    @Test void siSustituyeAlBotLosAvisosDeLaOperacionSiguenSuCamino() {
        Linea x = con(true, "100", true); assertThat(x.recibe(json.valueToTree(Map.of("id", "w1", "from", "5217771110001", "type", "button")))).isFalse(); assertThat(x.recibe(json.valueToTree(Map.of("id", "w2", "from", "5217771110001", "type", "text", "text", Map.of("body", "hola"))))).isTrue(); assertThat(x.estado(json.valueToTree(Map.of("id", "ajeno", "status", "read")))).isFalse(); jdbc.update("delete from asistente_entrada");
    }
}
