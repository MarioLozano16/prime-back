package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.jlprime.api.bot.OpenAi;
import com.jlprime.api.piloto.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/** Cinco, diez y veinte clientes escriben a la vez, dos mensajes cada uno: tres en paralelo, una respuesta por mensaje y ninguna cruzada. */
@TestPropertySource(properties = {"jlprime.zernio.enabled=true", "jlprime.zernio.pilot-enabled=true", "jlprime.zernio.send-enabled=true", "jlprime.zernio.api-key=falsa", "jlprime.zernio.account-id=cta", "jlprime.zernio.profile-id=perfil",
    "jlprime.zernio.numero=+52 1 777 000 0099", "jlprime.zernio.test-phone=+52 777 555 4321", "jlprime.zernio.pausa-ms=0", "jlprime.zernio.a-la-vez=3"})
class PilotoSimultaneoTest extends Base {
    @Autowired Piloto piloto; @Autowired ObjectMapper json; @MockitoBean Zernio z;
    final Map<String, List<Map<String, Object>>> chats = new ConcurrentHashMap<>(); final Queue<Map<String, Object>> cambian = new ConcurrentLinkedQueue<>(); final Queue<String> salio = new ConcurrentLinkedQueue<>(); final AtomicInteger ahora = new AtomicInteger(), tope = new AtomicInteger(), n = new AtomicInteger();
    void mensaje(String tel, String dir, String texto) {
        var m = new HashMap<String, Object>(Map.of("id", "m" + n.incrementAndGet(), "conversationId", tel, "accountId", "cta", "platform", "whatsapp", "direction", dir, "message", texto, "sentAt", reloj.t.toString())); if (dir.equals("incoming")) m.put("senderPhoneNumber", "+" + tel); else m.put("sentVia", "api");
        chats.computeIfAbsent(tel, k -> new CopyOnWriteArrayList<>()).add(m); cambian.add(Map.of("id", tel, "platform", "whatsapp", "accountId", "cta", "participantId", tel, "updatedAt", "u" + n.get()));
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(ints = {5, 10, 20}) void variosALaVezSinCruzarseNiRepetir(int cuantos) throws Exception {
        jdbc.execute("truncate piloto_caso, piloto_evento restart identity cascade"); jdbc.update("update piloto_control set modo = 'APAGADO', paro = false, dueno = null, hasta = null, alcance = 'PILOTO', abierto_desde = null, cambios_desde = null");
        when(z.cuenta(any())).thenReturn(json.valueToTree(Map.of("id", "cta", "platform", "whatsapp", "profileId", "perfil", "username", "+52 1 777 000 0099")));
        when(z.cambios(any(), any(), any())).thenAnswer(i -> { var l = new ArrayList<Object>(); for (Object x; (x = cambian.poll()) != null; ) l.add(x); return json.valueToTree(Map.of("data", l)); });
        when(z.mensajes(any(), any())).thenAnswer(i -> json.valueToTree(Map.of("data", List.copyOf(chats.get((String) i.getArgument(0))).reversed())));
        when(z.texto(any(), any(), any(), any())).thenAnswer(i -> { String tel = i.getArgument(0); salio.add(tel + "|" + i.getArgument(2)); mensaje(tel, "outgoing", i.getArgument(2)); return List.of((String) chats.get(tel).getLast().get("id")); });
        doReturn(true).when(ia).listo();
        doAnswer(i -> {
            tope.accumulateAndGet(ahora.incrementAndGet(), Math::max); Thread.sleep(120); String visto = i.getArgument(2).toString(); ahora.decrementAndGet(); var suyos = new TreeSet<String>(); var x = java.util.regex.Pattern.compile("soy-(\\d+)").matcher(visto); while (x.find()) suyos.add(x.group(1));
            return new OpenAi.Respuesta(json.valueToTree(List.of(Map.of("type", "function_call", "call_id", "c", "name", "responder_cliente", "arguments", json.writeValueAsString(Map.of("mensaje", "Para " + String.join("+", suyos)))))), true, 10, 10, new BigDecimal("0.0002"));
        }).when(ia).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
        piloto.modo("RESPONDE", "D"); piloto.alcance("TODOS", "D"); reloj.t = reloj.t.plusSeconds(5); var tels = new ArrayList<String>(); for (int k = 10; k < 10 + cuantos; k++) tels.add("5277755500" + k);
        for (int ronda = 1; ronda <= 2; ronda++) {
            for (String t : tels) mensaje(t, "incoming", "Hola, soy-" + t.substring(10)); int debe = ronda * tels.size(); long empezo = System.nanoTime();
            for (long fin = System.nanoTime() + 20_000_000_000L; salio.size() < debe && System.nanoTime() < fin; Thread.sleep(20)) { reloj.t = reloj.t.plusSeconds(3); piloto.vuelta(); }
            System.out.println("CARGA " + cuantos + " clientes, ronda " + ronda + ": " + (System.nanoTime() - empezo) / 1_000_000 + " ms");
            for (int k = 0; k < 20; k++) { reloj.t = reloj.t.plusSeconds(3); piloto.vuelta(); Thread.sleep(20); } assertThat(salio).hasSize(debe);
        }
        for (String t : tels) assertThat(salio.stream().filter(s -> s.startsWith(t + "|"))).hasSize(2).allMatch(s -> s.contains("Para " + t.substring(10)) && !s.contains("+" + "1") && !s.contains("+2")); assertThat(tope.get()).isBetween(2, 3);
        assertThat(jdbc.queryForObject("select count(*) from piloto_caso where estado <> 'IA' and not simulado", Long.class)).isZero(); assertThat(piloto.error()).isNull();
    }
}
