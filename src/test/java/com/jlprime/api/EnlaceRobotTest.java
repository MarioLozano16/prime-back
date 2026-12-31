package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.piloto.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

/** La conexión real con un robot de mentira que pregunta por HTTP, como el del servidor. */
@TestPropertySource(properties = "jlprime.robot.secreto=0123456789012345678901234567890123456789")
class EnlaceRobotTest extends Base {
    static final String LLAVE = "Bearer 0123456789012345678901234567890123456789"; @Autowired Robot21 robot; @Autowired Enlace21 enlace; final ObjectMapper json = new ObjectMapper(); final List<Map<String, Object>> ops = new CopyOnWriteArrayList<>(); volatile boolean vivo; Thread hilo;
    final Map<String, String> contesta = new ConcurrentHashMap<>(Map.of("/estado", "{\"falta\":null,\"navegador\":true}"));

    @BeforeEach void nuevo() { ReflectionTestUtils.setField(enlace, "visto", null); ReflectionTestUtils.setField(robot, "hasta", java.time.Instant.EPOCH); ReflectionTestUtils.invokeMethod(ReflectionTestUtils.getField(robot, "leido"), "clear"); for (String[] x : new String[][] {{"m1", "Ana Úno"}, {"m2", "Beto Dos"}, {"m3", "Beto Dos"}}) jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values ('Member', ?, ?::jsonb, now(), now())", x[0], "{\"MemberFullName\":\"" + x[1] + "\"}"); }
    @AfterEach void apaga() throws Exception { vivo = false; if (hilo != null) { hilo.interrupt(); hilo.join(30_000); } }
    @SuppressWarnings("unchecked") void enciende() throws Exception {
        vivo = true; hilo = new Thread(() -> { while (vivo) try {
            var r = web.perform(post("/api/webhooks/robot/trabajo").header("Authorization", LLAVE)).andReturn().getResponse(); if (r.getStatus() != 200) continue; Map<String, Object> t = json.readValue(r.getContentAsString(), Map.class); String que = (String) t.get("ruta"); int codigo = 200;
            if (que.equals("/op")) { Map<String, Object> o = json.readValue((String) t.get("cuerpo"), Map.class); ops.add(o); que = (String) o.get("tipo"); } String c = contesta.getOrDefault(que, "{\"hecho\":true}"); if (c.startsWith("409")) { codigo = 409; c = c.substring(3); }
            web.perform(post("/api/webhooks/robot/respuesta").header("Authorization", LLAVE).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("id", t.get("id"), "codigo", codigo, "cuerpo", c)))).andExpect(status().isNoContent());
        } catch (Exception e) { return; } }); hilo.start(); for (int i = 0; i < 100 && ReflectionTestUtils.getField(enlace, "visto") == null; i++) Thread.sleep(50);
    }
    @Test void sinSuSecretoNadiePideNiContesta() throws Exception {
        for (String h : List.of("Bearer otro", "", LLAVE + "x")) { web.perform(post("/api/webhooks/robot/trabajo").header("Authorization", h)).andExpect(status().isUnauthorized()); web.perform(post("/api/webhooks/robot/respuesta").header("Authorization", h).contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"1\",\"codigo\":200}")).andExpect(status().isUnauthorized()); }
        web.perform(post("/api/webhooks/robot/respuesta").header("Authorization", LLAVE).contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"1\",\"codigo\":200}")).andExpect(status().isNotFound());
    }
    @Test void otroServidorNoRecibeTrabajoMientrasElPrimeroSigaVivo() throws Exception {
        var cola = ReflectionTestUtils.getField(enlace, "cola"); for (String id : List.of("1", "2")) ReflectionTestUtils.invokeMethod(cola, "add", new Enlace21.Trabajo(id, "/estado", null));
        var viejo = post("/api/webhooks/robot/trabajo").header("Authorization", LLAVE); var nuevo = post("/api/webhooks/robot/trabajo").header("Authorization", LLAVE).header("X-Robot", "mx");
        web.perform(viejo).andExpect(status().isOk()); web.perform(nuevo).andExpect(status().isConflict()); assertThat((Collection<?>) cola).as("el rechazado no se lleva la orden").hasSize(1);
        ReflectionTestUtils.setField(enlace, "visto", java.time.Instant.now().minusSeconds(71)); web.perform(nuevo).andExpect(status().isOk()); web.perform(viejo).andExpect(status().isConflict());
    }
    @Test void desconectadoLoDiceYConstaQueNoHizoNada() { assertThat(robot.falta()).isEqualTo("El robot no está conectado"); assertThatThrownBy(() -> robot.reasignar("l1", "m1", "m2")).isInstanceOfSatisfying(Destino21.Error.class, e -> { assertThat(e.nada).isTrue(); assertThat(e.reintentar).isTrue(); }); }
    @Test void traduceNombresYLlavesYNoAdivina() throws Exception {
        enciende(); assertThat(robot.falta()).isNull(); contesta.put("RESPONSABLE", "{\"responsable\":\"ana  uno\"}"); assertThat(robot.responsable("l1")).isEqualTo("m1"); robot.responsable("l1"); assertThat(ops).as("mirar dos veces seguidas no abre la página dos veces").hasSize(1);
        robot.reasignar("l1", null, "m1"); assertThat(ops.getLast()).containsEntry("tipo", "ASIGNAR").containsEntry("de", "").containsEntry("a", "Ana Úno").containsKey("vence"); contesta.put("RESPONSABLE", "{\"responsable\":\"Beto Dos\"}"); assertThat(robot.responsable("l1")).as("dos se llaman igual").isEqualTo("?Beto Dos"); contesta.put("RESPONSABLE", "{\"responsable\":null}"); assertThat(robot.responsable("l2")).isNull();
        contesta.put("ASIGNAR", "409{\"error\":\"Cambió de asesor\",\"tipo\":\"NEGOCIO\",\"reintentar\":false,\"pedido\":false}"); assertThatThrownBy(() -> robot.reasignar("l1", "m1", "m2")).isInstanceOfSatisfying(Destino21.Error.class, e -> { assertThat(e.nada).isTrue(); assertThat(e.reintentar).isFalse(); });
        contesta.put("ASIGNAR", "409{\"error\":\"No confirmó\",\"reintentar\":true,\"pedido\":true}"); assertThatThrownBy(() -> robot.reasignar("l1", "m1", "m2")).isInstanceOfSatisfying(Destino21.Error.class, e -> assertThat(e.nada).as("ya se había pedido: hay que comprobar").isFalse());
    }
    @Test void unaSesionVencidaDetieneYAlRenovarlaSigue() throws Exception {
        enciende(); contesta.put("/estado", "{\"falta\":\"La sesión de 21Online venció\"}"); assertThat(robot.falta()).contains("venció"); assertThat(robot.estado()).containsEntry("configurado", true).containsKey("ultimaConexion"); contesta.put("/estado", "{\"falta\":null}"); ReflectionTestUtils.setField(robot, "hasta", java.time.Instant.EPOCH); assertThat(robot.falta()).isNull();
    }
    @Test void elParoDeSalviaLeLlegaAlRobotEnCadaVuelta() throws Exception {
        ReflectionTestUtils.invokeMethod(ReflectionTestUtils.getField(enlace, "cola"), "add", new Enlace21.Trabajo("1", "/estado", null)); web.perform(post("/api/webhooks/robot/trabajo").header("Authorization", LLAVE)).andExpect(header().string("X-Robot-Paro", "no"));
        jdbc.update("update asignacion_control set valor = 'si' where clave = 'emergencia'"); try { ReflectionTestUtils.invokeMethod(ReflectionTestUtils.getField(enlace, "cola"), "add", new Enlace21.Trabajo("2", "/estado", null)); web.perform(post("/api/webhooks/robot/trabajo").header("Authorization", LLAVE)).andExpect(status().isOk()).andExpect(header().string("X-Robot-Paro", "si")); }
        finally { jdbc.update("update asignacion_control set valor = 'no' where clave = 'emergencia'"); }
    }
}
