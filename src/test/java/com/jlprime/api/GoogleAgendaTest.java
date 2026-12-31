package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.c21.GoogleAgenda;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Horario;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** El calendario de Comercialización contra un Google de mentiras: ningún evento sale de esta computadora. */
class GoogleAgendaTest extends Base {
    @Autowired TransactionTemplate tx; @Autowired com.jlprime.api.reparto.Datos datos; final ObjectMapper json = new ObjectMapper(); HttpServer s; GoogleAgenda g; final Map<String, JsonNode> eventos = new TreeMap<>(); final List<String> pedidos = new ArrayList<>(), ajenos = new ArrayList<>(); int falla = 0; boolean seCorta = false; Asesor ana;

    @BeforeEach void abre() throws Exception {
        jdbc.execute("truncate google_cita"); jdbc.update("update google_estado set leida_en = null, copiada_en = null, error = null, desde = null, sin_asesor = 0"); var k = KeyPairGenerator.getInstance("RSA"); k.initialize(2048);
        s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); String url = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/", e -> {
            String m = e.getRequestMethod(), ruta = e.getRequestURI().getPath(), q = Objects.toString(e.getRequestURI().getQuery(), ""), cuerpo = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), r = "{}"; int c = 200;
            if (ruta.equals("/token")) r = "{\"access_token\":\"llave-corta\",\"expires_in\":3600}";
            else if (falla > 0) c = falla;
            else if (!"Bearer llave-corta".equals(e.getRequestHeaders().getFirst("Authorization")) || !ruta.startsWith("/calendars/ventas@oficina.test/events")) c = 401;
            else if (m.equals("GET")) r = q.contains("pageToken") ? "{\"items\":[" + String.join(",", ajenos) + "]}" : "{\"items\":[" + String.join(",", eventos.values().stream().map(Object::toString).toList()) + "],\"nextPageToken\":\"dos\"}";
            else { pedidos.add(m); String id = m.equals("POST") ? json.readTree(cuerpo).path("id").asString() : ruta.substring(ruta.lastIndexOf('/') + 1);
                if (m.equals("POST") && eventos.containsKey(id)) c = 409; else if (!m.equals("POST") && !eventos.containsKey(id)) c = 404; else if (m.equals("DELETE")) { eventos.remove(id); c = 204; } else { eventos.put(id, json.readTree(cuerpo)); if (seCorta) c = 500; } }
            byte[] b = c == 204 ? new byte[0] : r.getBytes(StandardCharsets.UTF_8); e.sendResponseHeaders(c, c == 204 ? -1 : b.length); e.getResponseBody().write(b); e.close();
        }); s.start();
        g = new GoogleAgenda(json.writeValueAsString(Map.of("client_email", "salvia@prueba.test", "token_uri", url + "/token", "private_key", "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(k.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n")), "ventas@oficina.test", url, jdbc, tx, datos);
        ana = asesor("Ana Uno Pérez", "7770000001");
    }
    @AfterEach void cierra() { s.stop(0); }
    void ajeno(String titulo, String de, String a) { ajenos.add(json.writeValueAsString(Map.of("id", "x" + ajenos.size(), "summary", titulo, "start", Map.of("dateTime", de), "end", Map.of("dateTime", a)))); }
    Cita visita(String dia) {
        guardia(ana, "2026-12-16"); Lead l = llega("7771110001", "Busco casa", null); assertThat(de(l)).isEqualTo("Ana Uno Pérez"); Cita c = citas.proponer(l.id, LocalDateTime.parse(dia).atZone(Horario.ZONA).toInstant(), "Oficina"); return c;
    }
    void confirma(Cita c) { for (String q : List.of("cliente", "asesor", "acceso")) citas.cambiar(c.id, q, "x"); }

    @Test void loAnotadoEnGoogleOcupaAlAsesorYNoAOtro() {
        Asesor beto = asesor("Beto Dos", "7770000002"); ajeno("Visita con ANA UNO en Palmira", "2026-12-17T11:00:00-06:00", "2026-12-17T12:00:00-06:00"); ajeno("Junta general", "2026-12-17T15:00:00-06:00", "2026-12-17T16:00:00-06:00"); g.vuelta(); LocalDate d = LocalDate.parse("2026-12-17");
        assertThat(citas.libres(ana.id, d)).doesNotContain(LocalTime.of(11, 0)).contains(LocalTime.of(15, 0)); assertThat(citas.libres(beto.id, d)).contains(LocalTime.of(11, 0)); assertThat(jdbc.queryForObject("select sin_asesor from google_estado", Integer.class)).isEqualTo(1);
        ajenos.clear(); g.vuelta(); assertThat(citas.libres(ana.id, d)).contains(LocalTime.of(11, 0));
    }
    @Test void laVisitaSeCopiaSoloConfirmadaUnaVezYSeQuitaAlCancelar() {
        Cita c = visita("2026-12-17T12:00"); g.vuelta(); assertThat(eventos).isEmpty(); confirma(c); g.vuelta(); g.vuelta(); g.vuelta(); assertThat(pedidos).containsExactly("POST");
        assertThat(eventos.values()).singleElement().satisfies(e -> { assertThat(e.path("summary").asString()).isEqualTo("Visita · Ana Uno Pérez"); assertThat(e.path("start").path("dateTime").asString()).isEqualTo("2026-12-17T12:00-06:00"); assertThat(e.path("start").path("timeZone").asString()).isEqualTo("America/Mexico_City"); assertThat(e.toString()).doesNotContain("7771110001", "Cliente", "attendees"); });
        jdbc.update("update cita set lugar = 'Palmira'"); g.vuelta(); assertThat(pedidos).containsExactly("POST", "PUT"); citas.cambiar(c.id, "cancelar", "x"); g.vuelta(); assertThat(eventos).isEmpty(); assertThat(pedidos).containsExactly("POST", "PUT", "DELETE"); g.vuelta(); assertThat(pedidos).hasSize(3);
    }
    @Test void siSeCortaDespuesDeCrearlaNoLaRepite() {
        confirma(visita("2026-12-17T12:00")); seCorta = true; g.vuelta(); assertThat(eventos).hasSize(1); assertThat(jdbc.queryForObject("select count(*) from google_cita", Long.class)).isZero(); seCorta = false; g.vuelta(); g.vuelta();
        assertThat(pedidos).containsExactly("POST", "POST", "PUT"); assertThat(eventos).hasSize(1);
        eventos.clear(); jdbc.update("update cita set lugar = 'Otro'"); g.vuelta(); assertThat(eventos).as("la borraron en Google y cambió: vuelve").hasSize(1);
    }
    @Test void laDe21OnlineTambienVaYNoDosVeces() {
        Cita c = visita("2026-12-17T12:00"); confirma(c); for (String h : List.of("2026-12-17T12:00", "2026-12-18T10:00")) { var t = java.sql.Timestamp.from(LocalDateTime.parse(h).atZone(Horario.ZONA).toInstant()); jdbc.update("insert into cita21(asesor_id, uid, inicio, fin, titulo, de) values (?, ?, ?, ?::timestamptz + interval '45 minutes', 'Visita de Juan', 'AGENDA')", ana.id, h, t, t); }
        g.vuelta(); assertThat(eventos).hasSize(2); assertThat(eventos.toString()).doesNotContain("Juan");
    }
    @Test void siGoogleFallaSeConservaLoLeidoYSeAvisaUnaVez() {
        ajeno("Ana Uno, comida", "2026-12-17T11:00:00-06:00", "2026-12-17T12:00:00-06:00"); g.vuelta(); falla = 403; g.vuelta(); assertThat(citas.libres(ana.id, LocalDate.parse("2026-12-17"))).doesNotContain(LocalTime.of(11, 0)); assertThat(alertas.count()).isZero(); pasan(61); g.vuelta(); g.vuelta();
        assertThat(alertas.findAll()).filteredOn(x -> x.tipo.equals("GOOGLE_CALENDAR")).hasSize(1); falla = 0; g.vuelta(); assertThat(jdbc.queryForObject("select error from google_estado", String.class)).isNull();
    }
    @Test void losRecordatoriosSalenUnaVezCadaUnoYNingunoSiSeCancelo() {
        Cita c = visita("2026-12-18T12:00"); confirma(c); envia(); enviados.clear(); String t = "Le recordamos su visita"; citas.vuelta(); envia(); assertThat(enviados).isEmpty(); a("2026-12-17T12:01"); citas.vuelta(); citas.vuelta(); envia(); assertThat(enviados.stream().filter(x -> x.cuerpo.contains(t))).hasSize(1);
        a("2026-12-18T11:01"); citas.vuelta(); citas.vuelta(); envia(); assertThat(enviados.stream().filter(x -> x.cuerpo.contains(t))).hasSize(2);
    }
    /** Durante el cambio, 21Online puede seguir escribiendo en el mismo calendario. */
    @Test void loQueYaEstaEnGoogleNoSeDuplica() {
        ajeno("Cita con Ana Uno", "2026-12-17T12:00:00-06:00", "2026-12-17T13:00:00-06:00"); confirma(visita("2026-12-17T12:00")); g.vuelta(); g.vuelta(); assertThat(pedidos).isEmpty(); assertThat(eventos).isEmpty();
        ajenos.clear(); g.vuelta(); assertThat(pedidos).as("si la quitan de allá, Salvia pone la suya").containsExactly("POST");
    }
}
