package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Filtro;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Fallas que encontró la revisión del 1 de enero de 2027. Cada una quedó corregida y aquí se comprueba que no regrese. */
class AuditoriaTest extends Base {
    private static final String HOY = "2026-12-16"; @Autowired Repos.Usuarios usuarios; @Autowired PasswordEncoder claves;
    @BeforeEach void limpia() { jdbc.execute("truncate asesor_reparto"); }
    Salida ultima() { return salidas.findAll().stream().filter(s -> s.para.equals("ASESOR")).max(Comparator.comparing(s -> s.id)).orElseThrow(); }
    void acuse(String waId, String estado) { jdbc.update("insert into entrada(externo, clase, estado, cuerpo, intentos, recibida_en) values (?, 'ESTADO', 'PENDIENTE', ?::jsonb, 0, ?)", UUID.randomUUID().toString(), "{\"m\":{\"id\":\"x\"},\"id\":\"" + waId + "\",\"status\":\"" + estado + "\"}", java.sql.Timestamp.from(reloj.ahora())); recepcion.vuelta(); }

    @Test void siMetaLoRechazaDespuesDeAceptarloNoHayFalta() {
        guardia(asesor("G1", "7770000001"), HOY); guardia(asesor("G2", "7770000002"), HOY); Lead l = llega("7771110001", "Hola", null); envia(); assertThat(ver(l).avisoEn).isNotNull();
        acuse(ultima().waId, "failed"); assertThat(ver(l).avisoEn).isNull(); corre(11); assertThat(de(l)).isEqualTo("G2"); assertThat(faltas.count()).isZero();
    }
    @Test void elAvisoDeUnClienteNoDaPorEntregadoElDeOtro() {
        guardia(asesor("G1", "7770000001"), HOY); org.mockito.Mockito.doReturn(false).when(wa).listo(); Lead uno = llega("7771110001", "Hola", null); envia(); assertThat(ver(uno).relojEn).isNotNull(); assertThat(ver(uno).avisoEn).isNull();
        org.mockito.Mockito.doReturn(true).when(wa).listo(); Lead dos = llega("7771110002", "Hola", null); envia(); assertThat(ver(dos).avisoEn).isNotNull(); assertThat(ver(uno).avisoEn).as("ese nunca salió").isNull();
    }
    @Test void unEnvioCortadoSeAvisaYNoSeQuedaParaSiempre() {
        guardia(asesor("G1", "7770000001"), HOY); Lead l = llega("7771110001", "Hola", null); jdbc.update("update salida set estado = 'ENVIANDO', no_antes = ? where para = 'ASESOR'", java.sql.Timestamp.from(reloj.ahora()));
        buzon.alArrancar(); assertThat(ultima().estado).as("todavía puede estar saliendo").isEqualTo("ENVIANDO"); pasan(6); buzon.alArrancar(); assertThat(ultima().estado).isEqualTo("FALLIDA");
        assertThat(alertas.findAll()).anyMatch(a -> a.tipo.equals("ENVIO_FALLIDO")); assertThat(ver(l).relojEn).as("el cliente sigue al que toca").isNotNull(); assertThat(ver(l).avisoEn).isNull();
    }
    @Test void quienEstaAusenteONoParticipaNoRecibe() {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"), tres = asesor("G3", "7770000003"); for (Asesor a : List.of(uno, dos, tres)) guardia(a, HOY);
        jdbc.update("insert into asesor_reparto(asesor_id, participa, ausente_desde, ausente_hasta, quien, en) values (?, true, ?::date, ?::date, 'D', now()), (?, false, null, null, 'D', now())", uno.id, HOY, HOY, dos.id);
        for (int i = 0; i < 4; i++) assertThat(de(llega("777111000" + i, "Hola", null))).isEqualTo("G3");
    }
    @Test void laMismaEntradaNoSeProcesaDosVeces() throws Exception {
        for (int i = 0; i < 6; i++) jdbc.update("insert into entrada(externo, clase, estado, cuerpo, intentos, recibida_en) values (?, 'MENSAJE', 'PENDIENTE', ?::jsonb, 0, ?)", "w" + i, "{\"nombre\":\"Cliente\",\"m\":{\"id\":\"w" + i + "\",\"from\":\"52177711100" + (10 + i) + "\",\"type\":\"text\",\"text\":{\"body\":\"Hola\"}}}", java.sql.Timestamp.from(reloj.ahora()));
        try (var x = Executors.newFixedThreadPool(2)) { for (var f : x.invokeAll(List.<Callable<Void>>of(() -> { recepcion.vuelta(); return null; }, () -> { recepcion.vuelta(); return null; }))) f.get(); }
        assertThat(mensajes.findAll().stream().filter(m -> m.autor.equals("CLIENTE")).count()).isEqualTo(6); assertThat(leads.count()).isEqualTo(6);
    }
    @Test void cienProspectosALaVezQuedanConUnSoloAsesorYParejos() throws Exception {
        for (int i = 1; i <= 4; i++) guardia(asesor("G" + i, "777000000" + i), HOY);
        try (var x = Executors.newFixedThreadPool(4)) { var fs = IntStream.range(0, 100).mapToObj(i -> x.submit(() -> llega("77711" + (10000 + i), "Hola", null))).toList(); for (var f : fs) f.get(60, TimeUnit.SECONDS); }
        assertThat(leads.count()).isEqualTo(100); assertThat(leads.findAll().stream().collect(Collectors.groupingBy(this::de, Collectors.counting())).values()).containsExactly(25L, 25L, 25L, 25L);
        assertThat(jdbc.queryForObject("select max(n) from (select count(*) n from lead_evento where tipo = 'ASIGNADO' group by lead_id) x", Integer.class)).isEqualTo(1);
    }
    @Test void unaAltaTorrencialDeIntentosBloqueaSinDeshacerUnaBaja() throws Exception {
        Usuario u = new Usuario(); u.correo = "alguien@qa.invalid"; u.nombre = "QA"; u.rol = "CONSULTA"; u.clave = claves.encode("la-buena-de-prueba"); usuarios.saveAndFlush(u);
        try (var x = Executors.newFixedThreadPool(4)) {
            var fs = IntStream.range(0, 8).mapToObj(i -> x.submit(() -> web.perform(post("/api/v1/auth/entrar").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"correo\":\"alguien@qa.invalid\",\"clave\":\"mala\"}")).andReturn().getResponse().getStatus())).toList();
            jdbc.update("update usuario set activo = false, rol = 'MARKETING' where id = ?", u.id); for (var f : fs) assertThat(f.get()).isIn(401, 429);
        }
        assertThat(jdbc.queryForMap("select activo, rol from usuario where id = ?", u.id)).containsEntry("activo", false).containsEntry("rol", "MARKETING"); assertThat(jdbc.queryForObject("select bloqueado_hasta is not null from usuario where id = ?", Boolean.class, u.id)).isTrue();
    }
    @Test void unCuerpoEnormeSeCortaAntesDeLeerlo() throws Exception {
        for (String r : List.of("/api/webhooks/whatsapp", "/api/v1/auth/entrar")) web.perform(post(r).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(new byte[2_000_001])).andExpect(status().is(413));
    }
    @Test void elPrecioDeLaDescripcionNoCompiteConElDelInventario() {
        assertThat(Filtro.sinPrecio("Casa con alberca. Precio: $4,500,000 a tratar. Mantenimiento de $900 al mes. Cerca de todo.")).isEqualTo("Casa con alberca. Mantenimiento de $900 al mes. Cerca de todo.");
        assertThat(Filtro.sinPrecio("Terreno plano. En 3 millones. Con vista")).isEqualTo("Terreno plano. Con vista");
    }
}
