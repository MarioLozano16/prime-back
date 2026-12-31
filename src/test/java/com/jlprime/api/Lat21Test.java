package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.c21.Lat21;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

class Lat21Test {
    HttpServer s; final List<String> vistos = new ArrayList<>(); int codigo = 200; String cuerpo = "{\"access_token\":\"pase-1\",\"expires_in\":3600,\"scope\":\"leads:write clients:read\"}";
    @BeforeEach void abre() throws Exception { s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/oauth2/token", x -> { vistos.add(x.getRequestHeaders().getFirst("Authorization") + " " + new String(x.getRequestBody().readAllBytes())); byte[] b = cuerpo.getBytes(); x.sendResponseHeaders(codigo, b.length); x.getResponseBody().write(b); x.close(); }); s.start(); }
    @AfterEach void cierra() { s.stop(0); }
    @Test void laNotaSeMandaUnaVezYSoloConSuPermiso() {
        var cuerpos = new ArrayList<String>(); int[] c = {201}; s.createContext("/api/v1/external/Lead/k1/notes", x -> { cuerpos.add(x.getRequestMethod() + new String(x.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); x.sendResponseHeaders(c[0], -1); x.close(); });
        var l = lat("yo"); assertThat(l.permite("leads:notes")).isTrue(); l.nota("k1", "Presupuesto: \"5 millones\""); assertThat(l.permite("leads:write")).isTrue(); assertThat(l.permite("leads:notes")).isFalse(); assertThat(cuerpos).containsExactly("POST{\"text\":\"Presupuesto: \\\"5 millones\\\"\"}");
        c[0] = 500; assertThatThrownBy(() -> l.nota("k1", "x")).hasMessageContaining("500"); assertThat(cuerpos).hasSize(2); assertThatThrownBy(() -> l.nota("../k1", "x")).hasMessageContaining("no es válido"); assertThatThrownBy(() -> l.nota("k1", "x".repeat(501))).hasMessageContaining("500 letras"); assertThat(cuerpos).hasSize(2);
    }
    Lat21 lat(String id) { return new Lat21("http://127.0.0.1:" + s.getAddress().getPort() + "/", id, " clave-falsa "); }
    String pase(Lat21 l) { return ReflectionTestUtils.invokeMethod(l, "pase"); }
    @Test void pideElPaseUnaVezYDiceLosPermisos() { var l = lat("yo"); assertThat(pase(l)).isEqualTo("pase-1"); assertThat(pase(l)).isEqualTo("pase-1"); assertThat(vistos).containsExactly("Basic " + Base64.getEncoder().encodeToString("yo:clave-falsa".getBytes()) + " grant_type=client_credentials"); assertThat(l.estado()).isEqualTo("Credencial aceptada. Permisos: leads:write clients:read"); }
    @Test void siLaRechazaLoDiceSinMostrarNada() { codigo = 401; cuerpo = "{\"error\":\"invalid_client\",\"error_description\":\"clave-falsa\"}"; var l = lat("yo"); assertThatThrownBy(() -> pase(l)).hasMessageContaining("401 (invalid_client)"); assertThat(l.estado()).doesNotContain("clave-falsa"); }
    @Test void sinCredencialNoLlamaANadie() { var l = lat(""); l.alArrancar(); assertThat(l.configurada()).isFalse(); assertThat(l.estado()).isEqualTo("Falta la credencial"); assertThat(vistos).isEmpty(); }
}
