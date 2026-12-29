package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.c21.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** La API Externa de 21Online con un servidor inventado y personas ficticias. */
class Espejo21Test extends Base {
    @Autowired TransactionTemplate tx; HttpServer s; Lat21 lat; Espejo21 espejo; final List<String> pedidos = Collections.synchronizedList(new ArrayList<>()); final Map<String, String> da = new HashMap<>(); final Map<String, Integer> codigo = new HashMap<>();
    @BeforeEach void abre() throws Exception {
        jdbc.execute("truncate espejo21"); s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", x -> {
            String u = x.getRequestURI().toString(), tipo = x.getRequestURI().getPath().replaceAll(".*/", ""); byte[] b; int c = 200;
            if (u.equals("/oauth2/token")) b = "{\"access_token\":\"pase\",\"expires_in\":3600}".getBytes();
            else { pedidos.add(x.getRequestMethod() + " " + u + " " + x.getRequestHeaders().getFirst("Authorization")); c = codigo.getOrDefault(tipo, 200); b = da.getOrDefault(u.contains("cursor=") ? tipo + "2" : tipo, "{\"value\":[],\"nextLink\":null}").getBytes(); }
            x.sendResponseHeaders(c, b.length); x.getResponseBody().write(b); x.close(); }); s.start();
        lat = new Lat21("http://127.0.0.1:" + s.getAddress().getPort(), "yo", "clave-falsa"); espejo = new Espejo21(lat, jdbc, tx, reloj);
    }
    @AfterEach void cierra() { s.stop(0); }
    static String lista(String siguiente, String... xs) { return "{\"value\":[" + String.join(",", xs) + "],\"nextLink\":" + (siguiente == null ? "null" : "\"" + siguiente + "\"") + "}"; }
    static String x(String tipo, String k) { return "{\"" + tipo + "Key\":\"" + k + "\",\"FirstName\":\"Persona Ficticia\",\"ModificationTimestamp\":\"2026-12-16T15:00:00+00:00\"}"; }
    int vivos(String tipo) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null", Integer.class, tipo); }

    @Test void copiaTodasLasPaginasSoloLeyendoYSinSalirDelServidor() {
        da.put("Client", lista("https://otro.example/api/v1/external/Client?cursor=abc", x("Client", "a"), x("Client", "b"))); da.put("Client2", lista(null, x("Client", "c")));
        espejo.copiar(lat); espejo.copiar(lat);
        assertThat(((Map<?, String>) org.springframework.test.util.ReflectionTestUtils.getField(Espejo21.class, "UNIONES")).values()).allSatisfy(q -> assertThat(jdbc.queryForList(q, String.class)).isNotNull());
        assertThat(vivos("Client")).isEqualTo(3); assertThat(pedidos).allMatch(p -> p.startsWith("GET /api/v1/external/") && p.endsWith("Bearer pase"));
        assertThat(pedidos).anyMatch(p -> p.contains("Client?cursor=abc")).anyMatch(p -> p.contains("Client?top=200&ModificationTimestamp.gt=2026-12-16T14%3A50%3A00Z"));
    }
    @Test void loQueSaleSeRetiraSinGuardarDatosPersonales() {
        da.put("Client", lista(null, x("Client", "a"), x("Client", "b"))); da.put("Property", lista(null, x("Listing", "p"), x("Listing", "q"))); espejo.copiar(lat);
        da.put("Client", lista(null, x("Client", "a"))); da.put("Property", lista(null, x("Listing", "p"))); pasan(6 * 60 + 1); espejo.copiar(lat);
        assertThat(vivos("Client")).isEqualTo(1); assertThat(vivos("Property")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select datos::text from espejo21 where llave = 'b'", String.class)).isEqualTo("{}"); assertThat(jdbc.queryForObject("select datos->>'ListingKey' from espejo21 where llave = 'q'", String.class)).isEqualTo("q");
    }
    @Test void siLlegaIncompletoNoRetiraNiGuarda() {
        da.put("Member", lista(null, x("Member", "a"), x("Member", "b"), x("Member", "c"))); espejo.copiar(lat); da.put("Member", lista(null, x("Member", "z"))); espejo.copiar(lat);
        assertThat(vivos("Member")).isEqualTo(3); assertThat(espejo.estado().get(1).get("falla").toString()).contains("no se retira nada");
        da.put("Member", lista("/api/v1/external/Member?cursor=x", x("Member", "a"))); da.put("Member2", lista("/api/v1/external/Member?cursor=x", x("Member", "b"))); espejo.copiar(lat);
        assertThat(espejo.estado().get(1).get("falla")).isEqualTo("La paginación no avanza"); assertThat(vivos("Member")).isEqualTo(3);
    }
    @Test void sinPermisoDeProspectosLoDemasSigue() {
        codigo.put("Lead", 403); da.put("Office", lista(null, x("Office", "o"))); espejo.copiar(lat);
        assertThat(vivos("Office")).isEqualTo(1); assertThat(espejo.estado().getLast()).containsEntry("tipo", "Lead").containsEntry("falla", "Falta el permiso en 21Online");
    }
    @Test void unEnlaceQueNoEsDeLaApiNoSeSigue() { assertThatThrownBy(() -> lat.leer("https://otro.example/robar")).hasMessageContaining("no es de su API"); assertThatThrownBy(() -> lat.leer("/api/v1/external/../../otra")).hasMessageContaining("no es de su API"); assertThat(pedidos).isEmpty(); }
}
