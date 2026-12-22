package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.bot.Herramientas;
import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/** 21Online con una fuente y un servidor inventados: su API real todavía no se conoce. */
class C21Test extends Base {
    @Autowired Sincronizador c21; @Autowired Importador importador; @Autowired Herramientas manos; final ObjectMapper json = new ObjectMapper();
    static Map<String, String> fila(String id, String precio, String estado) {
        return Map.ofEntries(Map.entry("id", id), Map.entry("clave", id + "--656"), Map.entry("estado", estado), Map.entry("operación", "Venta"), Map.entry("tipo", "Habitacional"), Map.entry("subtipo", "Casa"), Map.entry("colonia", "Burgos"),
                Map.entry("municipio / ciudad", "Temixco"), Map.entry("precio", precio), Map.entry("moneda", "MXN"), Map.entry("asesor", "Asesora Uno"));
    }
    Object usa(Lead l, String h, Map<String, ?> a) { return manos.ejecutar(h, json.valueToTree(a), l); }

    @Test void sincronizaSoloLoNuevoSinDuplicarYRetomaTrasUnFallo() {
        List<Instant> desde = new ArrayList<>(); Instant primera = reloj.t;
        Fuente21 dos = (d, p) -> { desde.add(d); return p == null ? new Fuente21.Pagina(List.of(fila("a", "3000000", "Activo"), fila("b", "2000000", "Activo")), "2") : new Fuente21.Pagina(List.of(fila("b", "2100000", "Activo")), null); };
        c21.sincronizar(dos); assertThat(propiedades.count()).isEqualTo(2); assertThat(propiedades.findByClaveIgnoreCase("b--656").orElseThrow().precio).isEqualByComparingTo("2100000"); assertThat(desde).containsExactly(null, null);
        pasan(60); c21.sincronizar((d, p) -> { if (p != null) throw new Cliente21.Error("21Online respondió 503"); return new Fuente21.Pagina(List.of(fila("a", "1", "Cancelado")), "2"); });
        assertThat(propiedades.findByClaveIgnoreCase("a--656").orElseThrow().estado).isEqualTo("ACTIVA");                                      // a medias no se aplica nada
        assertThat(jdbc.queryForObject("select resultado from sincronizacion where not bien", String.class)).isEqualTo("21Online respondió 503");
        pasan(60); c21.sincronizar((d, p) -> { desde.add(d); return new Fuente21.Pagina(List.of(fila("a", "1", "Cancelado")), null); });
        assertThat(desde.getLast()).isEqualTo(primera.minusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MICROS)); assertThat(propiedades.count()).isEqualTo(2); assertThat(propiedades.findByClaveIgnoreCase("a--656").orElseThrow().estado).isEqualTo("CANCELADA");
        c21.sincronizar((d, p) -> new Fuente21.Pagina(List.of(), "x")); assertThat(jdbc.queryForObject("select count(*) from sincronizacion where resultado like 'La paginación%'", Integer.class)).isEqualTo(1);
    }
    @Test void apagadaDeFabricaYDiceQueFalta() {
        c21.vuelta(); assertThat(importador.ultima(null)).isEmpty();
        assertThat(c21.estado(true).toString()).contains("listo=false", "C21_ENABLED", "C21_API_KEY", "Documentación oficial");
    }
    @Test void laIaAvisaCuandoElInventarioEsViejoYOfreceHorasLibres() {
        Asesor uno = asesor("Asesora Uno", "7770000001"); guardia(uno, "2026-12-16"); c21.sincronizar((d, p) -> new Fuente21.Pagina(List.of(fila("a", "3000000", "Activo")), null));
        Lead l = llega("7771110009", "Busco casa en Burgos", null); Map<String, String> q = Map.of("operacion", "VENTA", "zona", "Burgos");
        assertThat(usa(l, "buscar_propiedades", q).toString()).contains("a--656").doesNotContain("Dato de hace");
        pasan(49 * 60); assertThat(usa(l, "buscar_propiedades", q).toString()).contains("Dato de hace 2 día(s)");
        l = ver(l); l.asesorId = null; assertThat(usa(l, "consultar_horarios_visita", Map.of("fecha", "2026-12-21")).toString()).contains("Todavía no tiene asesor");
        l.asesorId = uno.id; Cita c = new Cita(); c.leadId = l.id; c.asesorId = uno.id; c.lugar = "Oficina"; c.inicio = LocalDateTime.parse("2026-12-21T12:00").atZone(com.jlprime.api.reparto.Horario.ZONA).toInstant(); citasRepo.save(c);
        assertThat(usa(l, "consultar_horarios_visita", Map.of("fecha", "2026-12-21")).toString()).contains("09:00", "10:00", "14:00", "17:00").doesNotContain("11:00", "12:00", "13:00");
        assertThat(usa(l, "consultar_horarios_visita", Map.of("fecha", "2026-12-25")).toString()).contains("Ese día no hay horas");
        Lead f = l; assertThatThrownBy(() -> usa(f, "consultar_horarios_visita", Map.of("fecha", "2026-12-01"))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void elClienteSoloLeeEsperaYNoRevelaLaLlave() throws Exception {
        Deque<Integer> r = new ArrayDeque<>(List.of(429, 200, 401)); List<String> vistos = new ArrayList<>(); HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", x -> { vistos.add(x.getRequestMethod() + " " + x.getRequestURI() + " " + x.getRequestHeaders().getFirst("Authorization")); byte[] b = "{\"ok\":true}".getBytes(); x.getResponseHeaders().add("Retry-After", "1"); x.sendResponseHeaders(r.poll(), b.length); x.getResponseBody().write(b); x.close(); }); s.start();
        try {
            Cliente21 c = new Cliente21(new Config(null, null, null, false, null, null, false, null, null, new Config.C21(true, "http://127.0.0.1:" + s.getAddress().getPort() + "/", "llave-falsa", "656"), null, null));
            assertThat(c.leer("/x", Map.of("q", "á b")).path("ok").asBoolean()).isTrue(); assertThat(vistos).hasSize(2).allMatch(v -> v.equals("GET /x?q=%C3%A1+b Bearer llave-falsa"));
            assertThatThrownBy(() -> c.leer("/x", Map.of())).hasMessageContaining("401").hasMessageNotContaining("llave-falsa"); assertThat(vistos).hasSize(3);
        } finally { s.stop(0); }
    }
}
