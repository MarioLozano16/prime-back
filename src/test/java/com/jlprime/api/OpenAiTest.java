package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.bot.*;
import com.jlprime.api.reparto.Datos;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

/** La puerta a OpenAI contra un servidor local que imita sus respuestas. */
class OpenAiTest extends Base {
    @Autowired Datos d; @Autowired Config cfg;
    HttpServer servidor; OpenAi puerta; final List<String> pedidos = Collections.synchronizedList(new ArrayList<>()); int codigo = 200;

    @BeforeEach void abrir() throws Exception {
        topes("2", "20");
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", x -> {
            pedidos.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = "{\"status\":\"completed\",\"output\":[],\"usage\":{\"input_tokens\":10000,\"output_tokens\":1000}}".getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json"); x.sendResponseHeaders(codigo, b.length); x.getResponseBody().write(b); x.close();
        });
        servidor.start();
        puerta = new OpenAi(new Config(cfg.jwtSecret(), null, null, false, null, null, true, cfg.whatsapp(), new Config.Openai(true, "llave-falsa", "gpt-6-luna", "gpt-6.2-sol", "low", "voz", "http://127.0.0.1:" + servidor.getAddress().getPort()), null, null, null), jdbc, d);
    }
    @AfterEach void cerrar() { servidor.stop(0); topes("2", "20"); }
    void topes(String dia, String mes) { jdbc.update("update ajuste set valor=? where clave='ia_tope_dia_usd'", dia); jdbc.update("update ajuste set valor=? where clave='ia_tope_mes_usd'", mes); }
    OpenAi.Respuesta pide(String modelo, String uso) { return puerta.responder(modelo, "x", List.of(Map.of("role", "user", "content", "hola")), List.of(), false, null, uso); }
    void gasto(String uso, double usd, String dia) { jdbc.update("insert into consumo(uso, modelo, costo_usd, en) values (?,'x',?,cast(? as timestamptz))", uso, usd, dia + "T12:00:00-06:00"); }

    @Test void cadaModeloSePideYSeCobraConSuTarifa() {
        assertThat(pide(puerta.modelo(), "cliente").costo()).isEqualByComparingTo("0.00175"); assertThat(pide(puerta.avanzado(), "cliente").costo()).isEqualByComparingTo("0.035");
        assertThat(pedidos.get(0)).contains("\"gpt-6-luna\""); assertThat(pedidos.get(1)).contains("\"gpt-6.2-sol\"", "\"store\":false");
        assertThat(jdbc.queryForList("select modelo from consumo order by id", String.class)).containsExactly("gpt-6-luna", "gpt-6.2-sol");
    }
    @Test void elTopeDelMesDetieneAunqueElDiaTengaSaldo() {
        gasto("cliente", 19.99, "2026-12-02"); assertThat(puerta.disponible()).isTrue(); assertThat(puerta.ahorro()).isTrue();
        assertThatThrownBy(() -> pide(puerta.avanzado(), "cliente")).hasMessageContaining("del mes"); assertThat(pedidos).isEmpty();      // no cabe ni el peor caso: no se llama
        gasto("cliente", 0.01, "2026-12-03"); assertThat(puerta.disponible()).isFalse(); assertThat(puerta.motivo(false)).contains("mes");
        a("2027-01-02T10:00"); assertThat(puerta.disponible()).isTrue();
    }
    @Test void nadiePuedeSubirElMesDeVeinte() { topes("500", "500"); assertThat(puerta.topeMes()).isEqualByComparingTo("20"); gasto("cliente", 20, "2026-12-02"); assertThat(puerta.disponible()).isFalse(); }
    @Test void elTopeDelDiaYLaCuotaDePruebasSiguen() {
        gasto("prueba", 0.5, "2026-12-16"); assertThat(puerta.disponible(true)).isFalse(); assertThat(puerta.disponible(false)).isTrue();
        assertThatThrownBy(() -> pide(puerta.modelo(), "prueba")).isInstanceOf(OpenAi.Error.class);
        gasto("cliente", 1.5, "2026-12-16"); assertThatThrownBy(() -> pide(puerta.modelo(), "cliente")).hasMessageContaining("del día"); assertThat(pedidos).isEmpty();
    }
    @Test void siElAvanzadoNoEstaPermitidoSeReintentaConElEconomico() {
        codigo = 403; assertThatThrownBy(() -> pide(puerta.avanzado(), "cliente")).isInstanceOfSatisfying(OpenAi.Error.class, e -> assertThat(e.reintentar).isTrue());
        assertThatThrownBy(() -> pide(puerta.modelo(), "cliente")).isInstanceOfSatisfying(OpenAi.Error.class, e -> assertThat(e.reintentar).isFalse());
        assertThat(Modelos.cliente("quiero poner una queja", "SIN_TIPO", true, false).avanzado()).isFalse();
    }
    @Test void seleccionAutomatica() {
        assertThat(Modelos.cliente("busco casa en Burgos", "COMPRADOR", false, false).avanzado()).isFalse();
        for (String s : List.of("Quiero poner una QUEJA", "la casa está intestada", "¿y el ISR?", "¿Cuánto? ¿Dónde? ¿Cuándo?", "a".repeat(501))) assertThat(Modelos.cliente(s, "COMPRADOR", false, false).avanzado()).as(s).isTrue();
        assertThat(Modelos.cliente("Quiero poner una queja", "COMPRADOR", false, true).avanzado()).isFalse();
        assertThat(Modelos.direccion("¿Cuántas visitas hay hoy?", false).avanzado()).isFalse(); assertThat(Modelos.direccion("¿Por qué bajaron los contactos?", false).avanzado()).isTrue();
    }
}
