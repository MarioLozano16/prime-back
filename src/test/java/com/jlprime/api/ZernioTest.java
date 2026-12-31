package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.piloto.Zernio;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;

/** Lo que de verdad viaja a Zernio, contra un servidor local. */
class ZernioTest {
    HttpServer s; Zernio z; final List<String> llego = new ArrayList<>(); int estado = 200; String responde = "{}";
    @BeforeEach void abre() throws Exception {
        s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", e -> { llego.add(e.getRequestMethod() + " " + e.getRequestURI() + "\n" + e.getRequestHeaders().getFirst("Authorization") + "\n" + e.getRequestHeaders().getFirst("Idempotency-Key") + "\n" + new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); byte[] b = responde.getBytes(StandardCharsets.UTF_8); e.getResponseHeaders().add("Content-Type", "application/json"); e.sendResponseHeaders(estado, b.length); e.getResponseBody().write(b); e.close(); });
        s.start(); z = new Zernio("llave", "http://127.0.0.1:" + s.getAddress().getPort() + "/v2", 1000);
    }
    @AfterEach void cierra() { s.stop(0); }
    @Test void leeSoloLaConversacionPedida() { z.mensajes("c1", "a1"); z.conversacion("5217770000000", "a1"); z.buscar("7770000000", "a1"); assertThat(llego.get(2)).startsWith("GET /v2/conversations/search?participant=7770000000&accountId=a1&limit=10"); assertThat(llego.get(0)).startsWith("GET /v2/conversations/c1/messages?accountId=a1&sort=sent-desc&include=metadata&limit=50\nBearer llave"); assertThat(llego.get(1)).startsWith("GET /v2/conversations/5217770000000?accountId=a1"); }
    @Test void losFormulariosSePidenEnSegundos() { z.formularios("2026-12-24T19:58:00Z", null); assertThat(llego.getLast()).startsWith("GET /v2/leads?platform=meta&since=1798142280&limit=100\n"); }
    @Test void enviaTextoFotoYPdfConClaveUnica() {
        responde = "{\"conversationId\":\"c1\",\"messageId\":\"m1\",\"messageIds\":[\"m1\",\"m2\"]}"; assertThat(z.texto("c1", "a1", "Hola 🏡", "k1")).containsExactly("m1", "m2"); assertThat(llego.getLast()).startsWith("POST /v2/messages\nBearer llave\nk1\n").contains("\"message\":\"Hola 🏡\"", "\"conversationId\":\"c1\"", "\"accountId\":\"a1\"");
        z.imagen("c1", "a1", "https://x.test/a.jpg", "", "k2"); assertThat(llego.getLast()).contains("\"attachmentType\":\"image\"").doesNotContain("\"message\"");
        z.pdf("c1", "a1", "%PDF".getBytes(), "Ficha-1.pdf", "Opción 01 · Casa", "k3"); assertThat(llego.getLast()).contains("\nk3\n", "name=\"attachment\"; filename=\"Ficha-1.pdf\"", "application/pdf", "name=\"conversationId\"", "Opción 01 · Casa", "%PDF");
    }
    @Test void losErroresSoloDicenSuCodigo() {
        responde = "{\"error\":{\"code\":\"rate_limited\",\"message\":\"+52 777 privado\"}}"; estado = 429; assertThatThrownBy(() -> z.mensajes("c", "a")).isInstanceOfSatisfying(Zernio.Error.class, e -> { assertThat(e.reintentar).isTrue(); assertThat(e).hasMessage("Zernio respondió 429 (rate_limited)"); });
        estado = 403; assertThatThrownBy(() -> z.cuenta("a")).isInstanceOfSatisfying(Zernio.Error.class, e -> assertThat(e.reintentar).isFalse()); s.stop(0); assertThatThrownBy(() -> z.cuenta("a")).hasMessage("Sin respuesta de Zernio");
    }
    @Test void soloBajaAudiosDeZernioODeWhatsapp() { for (String u : List.of("http://media.zernio.com/a", "https://malo.test/a", "https://zernio.com.malo.test/a", "https://x@media.zernio.com/a", "https://127.0.0.1/a")) assertThatThrownBy(() -> z.audio(u)).as(u).isInstanceOf(IllegalArgumentException.class); assertThat(llego).isEmpty(); }
}
