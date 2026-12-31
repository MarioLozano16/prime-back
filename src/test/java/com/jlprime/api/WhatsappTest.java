package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.modelo.Salida;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.Test;

/** El envío contra un servidor que contesta como Meta. */
class WhatsappTest {
    @Test void leeElJsonDeMetaAunqueVengaComoTextoYExplicaElError() throws Exception {
        List<String> pide = Collections.synchronizedList(new ArrayList<>()); HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        boolean[] suscrita = {false};
        s.createContext("/", x -> {
            String q = new String(x.getRequestBody().readAllBytes()); pide.add(x.getRequestMethod() + " " + x.getRequestURI() + " " + q); boolean mal = q.contains("5550000000");
            byte[] b = (mal ? "{\"error\":{\"code\":131030,\"message\":\"5550000000 no\"}}" : "{\"id\":\"1\",\"data\":[" + (suscrita[0] ? "{\"whatsapp_business_api_data\":{\"id\":\"1\"}}" : "{}") + "],\"messages\":[{\"id\":\"wamid.1\"}]}").getBytes();
            x.getResponseHeaders().add("Content-Type", "text/javascript; charset=UTF-8"); x.sendResponseHeaders(mal ? 400 : 200, b.length); x.getResponseBody().write(b); x.close();
        }); s.start();
        try {
            Whatsapp w = new Whatsapp(new Config(null, null, null, false, null, null, false, new Config.Whatsapp(true, "falso", "100", "200", "v", "s", "v0", null), null, null, null, null), "http://127.0.0.1:" + s.getAddress().getPort(), "");
            Salida m = new Salida(); m.telefono = "7770000001"; m.tipo = "TEXTO"; m.cuerpo = "Hola"; assertThat(w.enviar(m)).isEqualTo("wamid.1"); assertThat(pide.getLast()).startsWith("POST /v0/100/messages").contains("527770000001");
            m.tipo = "PLANTILLA"; m.extra = Map.of("plantilla", "ficha_prospecto_asignado_v2", "botones", new TreeMap<>(Map.of("ficha:1", "Ver ficha completa", "nopuede:1", "No disponible", "acepta:1", "Acepto el lead")).descendingMap()); w.enviar(m);
            assertThat(pide.getLast()).as("cada orden en el botón que dice lo mismo").containsSubsequence("acepta:1", "nopuede:1", "ficha:1"); m.tipo = "TEXTO"; m.extra = null;
            m.telefono = "5550000000"; assertThatThrownBy(() -> w.enviar(m)).hasMessage("Meta respondió 400 (código 131030)");
            w.leido("wamid.x", true); assertThat(pide.getLast()).contains("\"status\":\"read\"", "wamid.x", "typing_indicator"); w.leido("wamid.y", false); assertThat(pide.getLast()).doesNotContain("typing_indicator"); w.revisar(); assertThat(pide).anyMatch(x -> x.startsWith("GET /v0/1/subscriptions")); assertThat(pide.getLast()).startsWith("POST /v0/200/subscribed_apps");
            suscrita[0] = true; pide.clear(); w.revisar(); assertThat(pide).noneMatch(x -> x.startsWith("POST"));
        } finally { s.stop(0); }
    }
    @Test void activaSoloUnNumeroNuevoYConPin() throws Exception {
        List<String> pide = Collections.synchronizedList(new ArrayList<>()); String[] tipo = {"NOT_APPLICABLE"}; HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", x -> { pide.add(x.getRequestMethod() + " " + x.getRequestURI() + " " + new String(x.getRequestBody().readAllBytes())); byte[] b = ("{\"success\":true,\"platform_type\":\"" + tipo[0] + "\"}").getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); }); s.start();
        try {
            Config c = new Config(null, null, null, false, null, null, false, new Config.Whatsapp(true, "falso", "100", "200", "v", "s", "v0", null), null, null, null, null); String u = "http://127.0.0.1:" + s.getAddress().getPort();
            new Whatsapp(c, u, "").revisar(); assertThat(pide).noneMatch(x -> x.contains("/register"));
            new Whatsapp(c, u, "123456").revisar(); assertThat(pide).filteredOn(x -> x.contains("/register")).singleElement().asString().startsWith("POST /v0/100/register").contains("123456");
            pide.clear(); tipo[0] = "CLOUD_API"; new Whatsapp(c, u, "123456").revisar(); assertThat(pide).noneMatch(x -> x.contains("/register"));
        } finally { s.stop(0); }
    }
}
