package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.*;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ApiTest extends Base {
    static final String CLAVE = "clave-ficticia-123";
    @BeforeEach void hora() { reloj.t = Instant.now(); }     // el JWT se valida con la hora real

    MockHttpServletRequestBuilder j(MockHttpServletRequestBuilder b, String cuerpo) { return b.contentType(MediaType.APPLICATION_JSON).content(cuerpo).with(csrf()); }
    Cookie[] admin() throws Exception {
        return web.perform(j(post("/api/v1/auth/primer-admin"), "{\"codigo\":\"codigo-de-prueba\",\"correo\":\"admin@ejemplo.test\",\"nombre\":\"Admin\",\"clave\":\"" + CLAVE + "\"}")).andExpect(status().isOk()).andReturn().getResponse().getCookies();
    }
    MockHttpServletResponse entrar(String correo, String clave, int esperado) throws Exception {
        return web.perform(j(post("/api/v1/auth/entrar"), "{\"correo\":\"" + correo + "\",\"clave\":\"" + clave + "\"}")).andExpect(status().is(esperado)).andReturn().getResponse();
    }
    Cookie[] usuario(Cookie[] ad, String rol, Long asesor) throws Exception {
        String correo = rol.toLowerCase() + "@ejemplo.test";
        web.perform(j(put("/api/v1/usuarios"), "{\"correo\":\"" + correo + "\",\"nombre\":\"" + rol + "\",\"rol\":\"" + rol + "\",\"asesorId\":" + asesor + ",\"activo\":true,\"clave\":\"" + CLAVE + "\"}").cookie(ad)).andExpect(status().isOk());
        Cookie[] c = entrar(correo, CLAVE, 200).getCookies();
        web.perform(get("/api/v1/leads").cookie(c)).andExpect(status().isForbidden());      // primero debe cambiar la clave temporal
        return web.perform(j(post("/api/v1/auth/clave"), "{\"actual\":\"" + CLAVE + "\",\"nueva\":\"otra-clave-ficticia\"}").cookie(c)).andExpect(status().isOk()).andReturn().getResponse().getCookies();
    }

    @Test void primerAdminSoloUnaVez() throws Exception {
        web.perform(j(post("/api/v1/auth/primer-admin"), "{\"codigo\":\"malo\",\"correo\":\"a@ejemplo.test\",\"nombre\":\"A\",\"clave\":\"" + CLAVE + "\"}")).andExpect(status().isForbidden());
        Cookie[] c = admin();
        for (Cookie x : c) if (x.getName().startsWith("jl_")) assertThat(x.isHttpOnly()).isTrue();
        web.perform(j(post("/api/v1/auth/primer-admin"), "{\"codigo\":\"codigo-de-prueba\",\"correo\":\"b@ejemplo.test\",\"nombre\":\"B\",\"clave\":\"" + CLAVE + "\"}")).andExpect(status().isForbidden());
        web.perform(get("/api/v1/auth/yo").cookie(c)).andExpect(jsonPath("$.rol").value("ADMIN"));
    }
    @Test void sinSesionNiCsrfNoPasaNada() throws Exception {
        web.perform(get("/api/v1/leads")).andExpect(status().isUnauthorized());
        web.perform(post("/api/v1/auth/entrar").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        web.perform(get("/actuator/env")).andExpect(status().is4xxClientError());
        web.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }
    @Test void refrescoRotaYReusarElViejoCierraTodo() throws Exception {
        Cookie[] c = admin();
        Cookie[] n = web.perform(post("/api/v1/auth/refrescar").with(csrf()).cookie(c)).andExpect(status().isNoContent()).andReturn().getResponse().getCookies();
        web.perform(get("/api/v1/leads").cookie(n)).andExpect(status().isOk());
        web.perform(post("/api/v1/auth/refrescar").with(csrf()).cookie(c)).andExpect(status().isUnauthorized());
        web.perform(get("/api/v1/leads").cookie(n)).andExpect(status().isUnauthorized());
    }
    @Test void elPilotoEsSoloDeDireccionYNaceApagado() throws Exception {
        jdbc.execute("truncate piloto_caso, piloto_evento restart identity cascade"); jdbc.update("update piloto_control set modo = 'APAGADO', paro = false"); Cookie[] ad = admin(), of = usuario(ad, "OFICINA", null);
        web.perform(get("/api/v1/piloto").cookie(of)).andExpect(status().isForbidden()); web.perform(j(post("/api/v1/piloto/paro"), "{\"paro\":true}").cookie(of)).andExpect(status().isForbidden());
        web.perform(get("/api/v1/piloto").cookie(ad)).andExpect(status().isOk()).andExpect(jsonPath("$.modo").value("APAGADO")).andExpect(jsonPath("$.envia").value(false)).andExpect(jsonPath("$.faltan[0]").value("ZERNIO_ENABLED"));
        web.perform(j(post("/api/v1/piloto/modo"), "{\"modo\":\"RESPONDE\"}").cookie(ad)).andExpect(status().isBadRequest()); web.perform(j(post("/api/v1/piloto/iniciar"), "{}").cookie(ad)).andExpect(status().isBadRequest());
        web.perform(j(post("/api/v1/piloto/ensayo"), "{}").cookie(ad)).andExpect(status().isOk()); web.perform(j(post("/api/v1/piloto/ensayo/mensajes"), "{\"texto\":\"Hola\",\"persona\":false}").cookie(ad)).andExpect(status().isOk());
        web.perform(get("/api/v1/piloto").cookie(ad)).andExpect(jsonPath("$.ensayo.mensajes[0].texto").value("Hola")).andExpect(jsonPath("$.caso").isEmpty());
        web.perform(j(post("/api/v1/piloto/paro"), "{\"paro\":true}").cookie(ad)).andExpect(status().isOk()); web.perform(j(post("/api/v1/piloto/ensayo/mensajes"), "{\"texto\":\"Hola\",\"persona\":false}").cookie(ad)).andExpect(status().isBadRequest());
        Cookie[] demo = web.perform(j(post("/api/v1/auth/demo"), "{\"rol\":\"ADMIN\"}")).andExpect(status().isOk()).andReturn().getResponse().getCookies(); web.perform(get("/api/v1/piloto").cookie(demo)).andExpect(status().is4xxClientError()); web.perform(j(post("/api/v1/piloto/paro"), "{\"paro\":false}").cookie(demo)).andExpect(status().is4xxClientError());
    }
    @Test void cadaAsesorAbreSoloSusProspectosDelAsistente() throws Exception {
        jdbc.execute("truncate piloto_caso, piloto_evento restart identity cascade"); jdbc.update("delete from espejo21"); Cookie[] ad = admin(); Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"), tres = asesor("G3", "7770000003"); jdbc.update("update asesor set externo_id = 'm' || id");
        for (long i = 1; i <= 2; i++) jdbc.update("insert into piloto_caso(conversacion_id, telefono, estado, motivo, desde, creado_en) values (?, ?, 'ENTREGADO', 'VISITA', now() - interval '1 hour', now())", "c" + i, "52777555000" + i);
        for (Object[] x : new Object[][]{{1L, uno}, {2L, dos}}) jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, no_antes, creado_en, cambiado_en) select id, prueba, ?, ?, 'Captó', 'Nota', now(), now(), now() from piloto_caso where id = ?", ((Asesor) x[1]).id, ((Asesor) x[1]).nombre, x[0]);
        for (String a : List.of("CLIENTE", "BOT", "DIAGNOSTICO")) jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (1, ?, ?, ?, now())", a, a, "dice " + a);
        jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Member', ?, ?::jsonb, now())", "m" + tres.id, "{\"MemberFullName\":\"G3\"}"); jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Lead', 'l1', ?::jsonb, now())", "{\"AssignedMemberKey\":\"m" + tres.id + "\",\"Phones\":[{\"number\":\"7775550001\"}]}");
        Cookie[] as = usuario(ad, "ASESOR", uno.id);
        web.perform(get("/api/v1/piloto/casos").cookie(as)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].nuevo").value(true)).andExpect(jsonPath("$[0].en21").value("G3")).andExpect(jsonPath("$[0].coincide").value(false)).andExpect(jsonPath("$[0].asesor_id").doesNotExist());
        web.perform(get("/api/v1/piloto/casos/2").cookie(as)).andExpect(status().isNotFound());
        web.perform(get("/api/v1/piloto/casos/1").cookie(as)).andExpect(status().isOk()).andExpect(jsonPath("$.mensajes.length()").value(2)).andExpect(jsonPath("$.telefono").value("527775550001")).andExpect(jsonPath("$.nota").value(org.hamcrest.Matchers.containsString("Falta preguntarle"))).andExpect(jsonPath("$.eventos").doesNotExist());
        web.perform(get("/api/v1/piloto/casos").cookie(as)).andExpect(jsonPath("$[0].nuevo").value(false)); web.perform(get("/api/v1/piloto/casos").cookie(ad)).andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[?(@.id == 1)].visto").isNotEmpty());
        for (String r : List.of("/pausar", "/reanudar")) web.perform(j(post("/api/v1/piloto/casos/1" + r), "{}").cookie(as)).andExpect(status().isForbidden()); web.perform(get("/api/v1/piloto").cookie(as)).andExpect(status().isForbidden());
        jdbc.update("update usuario set asesor_id = ? where rol = 'ASESOR'", tres.id); web.perform(get("/api/v1/piloto/casos").cookie(as)).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].nuevo").value(false));      // quien lo tiene en 21Online también lo lee
        Cookie[] of = usuario(ad, "OFICINA", null); web.perform(get("/api/v1/piloto/casos").cookie(of)).andExpect(status().isForbidden());
    }
    @Test void seisIntentosBloquean() throws Exception {
        admin(); for (int i = 0; i < 6; i++) entrar("admin@ejemplo.test", "incorrecta-xx", 401);
        entrar("admin@ejemplo.test", CLAVE, 401);
        reloj.t = reloj.t.plusSeconds(901); entrar("admin@ejemplo.test", CLAVE, 200);
    }
    @Test void cadaRolVeYHaceSoloLoSuyo() throws Exception {
        Cookie[] ad = admin(); Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002");
        Lead mio = llega("7771110001", "Hola", null), ajeno = llega("7771110002", "Hola", null);
        jdbc.update("update lead set asesor_id=?, reparto='AVISADO', reloj_en=now(), plazo_min=10 where id=?", uno.id, mio.id); jdbc.update("update lead set asesor_id=?, reparto='AVISADO' where id=?", dos.id, ajeno.id);
        Cookie[] as = usuario(ad, "ASESOR", uno.id), co = usuario(ad, "CONSULTA", null), of = usuario(ad, "OFICINA", null);
        web.perform(get("/api/v1/leads").cookie(as)).andExpect(jsonPath("$.length()").value(1));
        web.perform(get("/api/v1/leads/" + ajeno.id).cookie(as)).andExpect(status().isForbidden());
        web.perform(j(post("/api/v1/leads/" + mio.id + "/ordenes"), "{\"accion\":\"al_reparto\",\"motivo\":\"prueba\"}").cookie(as)).andExpect(status().isForbidden());
        web.perform(j(post("/api/v1/leads/" + mio.id + "/mensajes"), "{\"texto\":\"Buenas tardes\"}").cookie(co)).andExpect(status().isForbidden());
        web.perform(get("/api/v1/usuarios").cookie(of)).andExpect(status().isForbidden());
        // Lo que escribe la oficina no detiene el reloj; lo que escribe su asesor, sí.
        web.perform(j(post("/api/v1/leads/" + mio.id + "/mensajes"), "{\"texto\":\"Hola\"}").cookie(of)).andExpect(status().isOk()); assertThat(ver(mio).reparto).isEqualTo("AVISADO");
        web.perform(j(post("/api/v1/leads/" + mio.id + "/mensajes"), "{\"texto\":\"Hola\"}").cookie(as)).andExpect(status().isOk()); assertThat(ver(mio).reparto).isEqualTo("ATENDIDO"); assertThat(ver(mio).etapa).isEqualTo("CONTACTADO");
        web.perform(j(post("/api/v1/leads/" + mio.id + "/notas"), "{\"texto\":\"Prefiere tardes\"}").cookie(as)).andExpect(status().isOk());
        web.perform(j(post("/api/v1/leads/" + mio.id + "/bot/pausar"), "").cookie(as)).andExpect(status().isOk()); assertThat(ver(mio).botPausado).isTrue();
    }
    @Test void direccionDaDeAltaPeroNoTocaAdministradores() throws Exception {
        Cookie[] ad = admin(), di = usuario(ad, "DIRECCION", null); String u = "{\"correo\":\"%s\",\"nombre\":\"X\",\"rol\":\"%s\",\"asesorId\":null,\"activo\":true,\"clave\":\"" + CLAVE + "\"}";
        String jefe = jdbc.queryForObject("select correo from usuario where rol = 'ADMIN' and not prueba", String.class), antes = jdbc.queryForObject("select clave from usuario where correo = ?", String.class, jefe);
        web.perform(get("/api/v1/usuarios").cookie(di)).andExpect(status().isOk());
        web.perform(j(put("/api/v1/usuarios"), u.formatted("gerencia@ejemplo.test", "OFICINA")).cookie(di)).andExpect(status().isOk());
        for (String[] x : new String[][]{{"nuevo@ejemplo.test", "ADMIN"}, {"gerencia@ejemplo.test", "ADMIN"}, {"direccion@ejemplo.test", "ADMIN"}, {jefe, "ADMIN"}, {jefe, "CONSULTA"}, {"direccion@ejemplo.test", "CONSULTA"}})
            web.perform(j(put("/api/v1/usuarios"), u.formatted(x[0], x[1])).cookie(di)).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select clave from usuario where correo = ?", String.class, jefe)).isEqualTo(antes); assertThat(jdbc.queryForObject("select count(*) from usuario where rol = 'ADMIN' and not prueba", Integer.class)).isEqualTo(1);
        web.perform(j(put("/api/v1/usuarios"), u.formatted("nuevo@ejemplo.test", "ADMIN")).cookie(ad)).andExpect(status().isOk());
    }
    @Test void perderExigeMotivoYNoSePisanCambios() throws Exception {
        Cookie[] ad = admin(); Lead l = llega("7771110001", "Hola", null); long v = ver(l).version;
        String f = "{\"etapa\":\"%s\",\"motivo\":%s,\"version\":%d}";
        web.perform(j(put("/api/v1/leads/" + l.id), f.formatted("PERDIDO", "null", v)).cookie(ad)).andExpect(status().isBadRequest());
        web.perform(j(put("/api/v1/leads/" + l.id), f.formatted("VISITA", "null", v)).cookie(ad)).andExpect(status().isBadRequest());
        web.perform(j(put("/api/v1/leads/" + l.id), f.formatted("PROPUESTA", "null", v)).cookie(ad)).andExpect(status().isOk());
        web.perform(j(put("/api/v1/leads/" + l.id), f.formatted("NEGOCIACION", "null", v)).cookie(ad)).andExpect(status().isConflict());
        assertThat(ver(l).etapa).isEqualTo("PROPUESTA");
        for (String u : new String[]{"tablero", "asesores", "propiedades", "integraciones", "ajustes", "prompts", "auditoria", "usuarios", "leads/" + l.id, "citas?desde=2026-12-01&hasta=2026-12-31", "guardias?desde=2026-12-01&hasta=2026-12-31"})
            web.perform(get("/api/v1/" + u).cookie(ad)).andExpect(status().isOk());
        assertThat(web.perform(get("/api/v1/usuarios").cookie(ad)).andReturn().getResponse().getContentAsString()).doesNotContain("clave", "$2");
    }
    @Test void sinWhatsappNoSeFingeElEnvio() throws Exception {
        org.mockito.Mockito.doReturn(false).when(wa).listo(); Cookie[] ad = admin(); Lead l = llega("7771110001", "Hola", null); envia();
        web.perform(j(post("/api/v1/leads/" + l.id + "/mensajes"), "{\"texto\":\"Hola\"}").cookie(ad)).andExpect(status().isBadRequest());
        assertThat(salidas.findAll()).allMatch(s -> s.estado.equals("SIN_CANAL")); assertThat(enviados).isEmpty();
    }
    @Test void resumenCuentaPorDiaYRespetaAlAsesor() throws Exception {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"); guardia(uno, "2026-12-16");
        a("2026-12-15T23:30"); llega("7771110001", "Hola", null); a("2026-12-16T10:00"); Lead l = llega("7771110002", "Hola", null); llega("7771110002", "¿Siguen ahí?", null);
        for (Lead x : leads.findAll()) { x.asesorId = x.id.equals(l.id) ? uno.id : dos.id; leads.save(x); }
        reloj.t = java.time.Instant.now(); Cookie[] ad = admin(), as = usuario(ad, "ASESOR", uno.id); String q = "/api/v1/resumen?desde=2026-12-16&hasta=2026-12-16";
        web.perform(get(q).cookie(ad)).andExpect(status().isOk()).andExpect(jsonPath("$.nuevos.total").value(1)).andExpect(jsonPath("$.nuevos.anterior").value(1)).andExpect(jsonPath("$.dias[0].fecha").value("2026-12-16")).andExpect(jsonPath("$.cierres.total").value(0));
        web.perform(get(q).cookie(as)).andExpect(jsonPath("$.nuevos.total").value(1)).andExpect(jsonPath("$.nuevos.anterior").value(0));
        web.perform(get("/api/v1/resumen?desde=2026-01-01&hasta=2026-12-16").cookie(ad)).andExpect(status().isBadRequest());
        web.perform(get("/api/v1/leads").cookie(as)).andExpect(jsonPath("$[0].sinResponder").isNumber()).andExpect(jsonPath("$[0].ultimoEn").isNotEmpty());
        web.perform(j(put("/api/v1/propiedades"), "{\"clave\":\"P-1\",\"titulo\":\"Casa\",\"operacion\":\"VENTA\",\"tipo\":\"Casa\",\"zona\":\"Burgos\",\"precio\":100000,\"estado\":\"ACTIVA\",\"recamaras\":3,\"banos\":2.5,\"superficieM2\":280,\"fotoUrl\":\"http://x.test/a.jpg\"}").cookie(ad)).andExpect(status().isBadRequest());
        web.perform(j(put("/api/v1/propiedades"), "{\"clave\":\"P-1\",\"titulo\":\"Casa\",\"operacion\":\"VENTA\",\"tipo\":\"Casa\",\"zona\":\"Burgos\",\"precio\":100000,\"estado\":\"ACTIVA\",\"recamaras\":3,\"banos\":2.5,\"superficieM2\":280,\"fotoUrl\":\"https://x.test/a.jpg\"}").cookie(ad)).andExpect(status().isOk());
        web.perform(get("/api/v1/propiedades").cookie(ad)).andExpect(jsonPath("$[0].banos").value(2.5)).andExpect(jsonPath("$[0].superficieM2").value(280)).andExpect(jsonPath("$[0].fotoUrl").value("https://x.test/a.jpg"));
    }
}
