package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.tv.Televisores;
import jakarta.servlet.http.Cookie;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.*;

/** Vincular, usar y administrar televisiones. Todo ficticio. */
class TelevisoresTest extends Base {
    @Autowired Televisores tvs; private static long n = 1000; private final Usuario jefa = usuario("DIRECCION", false);
    static Usuario usuario(String rol, boolean prueba) { Usuario u = new Usuario(); u.id = ++n; u.nombre = "Persona de prueba"; u.rol = rol; u.prueba = prueba; return u; }
    static RequestPostProcessor como(Usuario u) { return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + u.rol)))); }
    /** Un navegador con sus cookies. */
    class Tele {
        final Map<String, String> cookies = new HashMap<>(); String codigo;
        MockHttpServletResponse pide(MockHttpServletRequestBuilder q) throws Exception {
            if (!cookies.isEmpty()) q.cookie(cookies.entrySet().stream().map(e -> new Cookie(e.getKey(), e.getValue())).toArray(Cookie[]::new)); var r = web.perform(q.header("User-Agent", "Mozilla/5.0 (Linux; Tizen 7.0) SamsungBrowser/4.0 Chrome/94 TV Safari")).andReturn().getResponse();
            for (Cookie c : r.getCookies()) if (c.getName().startsWith("jl_")) { if (c.getMaxAge() == 0) cookies.remove(c.getName()); else cookies.put(c.getName(), c.getValue()); } return r;
        }
        Tele pideCodigo() throws Exception { var r = pide(post("/api/v1/tv/solicitud").with(csrf())); assertThat(r.getStatus()).isEqualTo(200); codigo = r.getContentAsString().replaceAll(".*\"codigo\":\"([^\"]+)\".*", "$1"); return this; }
        String avance() throws Exception { return pide(get("/api/v1/tv/solicitud")).getContentAsString().replaceAll(".*\"estado\":\"(\\w+)\".*", "$1"); }
        MockHttpServletResponse ve() throws Exception { return pide(get("/api/v1/tv/pantalla")); }
        boolean dentro() throws Exception { var r = ve(); return r.getStatus() == 200 && r.getContentAsString().contains("\"conteos\""); }
        String llave() { return cookies.get("jl_tv"); }
    }
    Tele vinculada(String nombre) throws Exception { Tele t = new Tele().pideCodigo(); tvs.autorizar(jefa, t.codigo, nombre, "Recepción"); assertThat(t.avance()).isEqualTo("LISTA"); assertThat(t.dentro()).isTrue(); return t; }
    UUID id(Tele t) { return UUID.fromString(t.llave().split("\\.")[0]); }
    Map<String, Object> fila(UUID id) { return tvs.todas().stream().filter(x -> x.get("id").equals(id)).findFirst().orElseThrow(); }
    long acciones(String a) { return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, a); }
    MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder q, String cuerpo) { return q.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cuerpo.replace('\'', '"')); }

    @Test void seVinculaDePrincipioAFin() throws Exception {
        Tele t = new Tele(); assertThat(t.ve().getStatus()).isEqualTo(401); t.pideCodigo(); assertThat(t.codigo).matches("[B-DF-HJ-NP-TV-XZ2-9]{4}-[B-DF-HJ-NP-TV-XZ2-9]{4}"); assertThat(t.avance()).isEqualTo("PENDIENTE"); assertThat(t.dentro()).as("sin permiso no hay datos").isFalse();
        web.perform(json(post("/api/v1/televisiones/solicitud"), "{'codigo':'" + t.codigo.toLowerCase().replace("-", " ") + "'}").with(como(jefa))).andExpect(status().isOk()).andExpect(jsonPath("$.navegador").value("Samsung Internet en TV Samsung"));
        assertThat(t.avance()).as("ver el código no la autoriza").isEqualTo("PENDIENTE");
        web.perform(json(post("/api/v1/televisiones/autorizar"), "{'codigo':'" + t.codigo + "','nombre':' TV Recepción ','ubicacion':'Entrada'}").with(como(jefa))).andExpect(status().isOk());
        var r = t.pide(get("/api/v1/tv/solicitud")); assertThat(r.getContentAsString()).contains("LISTA").as("la llave solo va en la cookie").doesNotContain(t.llave());
        assertThat(r.getHeader("Set-Cookie")).contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/tv"); assertThat(t.dentro()).isTrue(); var f = fila(id(t)); assertThat(f).containsEntry("nombre", "TV Recepción").containsEntry("conectada", true).containsEntry("estado", "ACTIVA").containsEntry("autorizada_por", "Persona de prueba");
        assertThat(jdbc.queryForObject("select string_agg(x::text, ' ') from (select t::text x from televisor t union all select s::text from televisor_solicitud s union all select a::text from auditoria a) y", String.class)).as("ni la llave, ni el secreto, ni el código quedan escritos").doesNotContain(t.llave().split("\\.")[1], t.cookies.get("jl_tv_solicitud"), t.codigo, t.codigo.replace("-", ""));
        assertThat(acciones("TV_AUTORIZADA")).isEqualTo(1); assertThat(acciones("TV_CONECTADA")).isEqualTo(1);
    }
    @Test void elCodigoVenceSirveUnaVezYNoSeAdivina() throws Exception {
        Tele t = new Tele().pideCodigo(); String viejo = t.codigo; pasan(6); assertThat(t.avance()).isEqualTo("VENCIDA"); assertThatThrownBy(() -> tvs.buscar(jefa, viejo)).isInstanceOf(IllegalArgumentException.class);
        t.pideCodigo(); tvs.autorizar(jefa, t.codigo, "Una", ""); String usado = t.codigo; assertThatThrownBy(() -> tvs.autorizar(jefa, usado, "Otra", "")).isInstanceOf(IllegalArgumentException.class); assertThat(tvs.todas()).hasSize(1);
        Tele otra = new Tele().pideCodigo(); String primero = otra.codigo; otra.pideCodigo(); assertThatThrownBy(() -> tvs.buscar(jefa, primero)).as("pedir otro anula el anterior").isInstanceOf(IllegalArgumentException.class);
        Usuario u = usuario("ADMIN", false); for (int i = 0; i < 10; i++) assertThatThrownBy(() -> tvs.buscar(u, "ZZZZ-ZZZZ")).isInstanceOf(IllegalArgumentException.class); assertThatThrownBy(() -> tvs.buscar(u, otra.codigo)).as("ni el bueno, hasta que pase el castigo").isInstanceOf(IllegalStateException.class); pasan(11); otra.pideCodigo(); tvs.buscar(u, otra.codigo);
    }
    @Test void conocerElCodigoNoDaLaLlave() throws Exception {
        Tele t = new Tele().pideCodigo(), curioso = new Tele(); tvs.autorizar(jefa, t.codigo, "Una", ""); assertThat(curioso.avance()).isEqualTo("VENCIDA"); curioso.pideCodigo(); assertThat(curioso.avance()).isEqualTo("PENDIENTE"); assertThat(curioso.dentro()).isFalse(); assertThat(t.avance()).isEqualTo("LISTA"); assertThat(t.dentro()).isTrue();
        assertThat(t.avance()).as("ya usada, no se entrega otra").isEqualTo("VENCIDA");
    }
    @Test void siLaRespuestaConLaLlaveSePierdeSeEntregaOtra() throws Exception {
        Tele t = new Tele().pideCodigo(); tvs.autorizar(jefa, t.codigo, "Una", ""); t.avance(); t.cookies.remove("jl_tv"); assertThat(t.avance()).isEqualTo("LISTA"); assertThat(t.dentro()).isTrue(); assertThat(tvs.todas()).hasSize(1);
    }
    @Test void sePuedeRechazarYHayTopeDeSolicitudes() throws Exception {
        Tele t = new Tele().pideCodigo(); tvs.rechazar(jefa, t.codigo); assertThat(t.avance()).isEqualTo("RECHAZADA"); assertThat(acciones("TV_RECHAZADA")).isEqualTo(1);
        for (int i = 0; i < 39; i++) new Tele().pideCodigo(); assertThat(new Tele().pide(post("/api/v1/tv/solicitud").with(csrf())).getStatus()).isEqualTo(409); pasan(6); new Tele().pideCodigo();
    }
    @Test void dosPersonasALaVezSoloCreanUna() throws Exception {
        Tele t = new Tele().pideCodigo(); try (var hilos = Executors.newFixedThreadPool(4)) { var fs = new ArrayList<Future<?>>(); for (int i = 0; i < 4; i++) fs.add(hilos.submit(() -> tvs.autorizar(jefa, t.codigo, "Una", ""))); int bien = 0; for (var f : fs) try { f.get(); bien++; } catch (ExecutionException e) { } assertThat(bien).isEqualTo(1); } assertThat(tvs.todas()).hasSize(1);
        Tele a = new Tele().pideCodigo(), b = new Tele().pideCodigo(); tvs.autorizar(jefa, b.codigo, "B", ""); tvs.autorizar(jefa, a.codigo, "A", ""); a.avance(); b.avance(); assertThat(a.dentro() && b.dentro()).isTrue(); assertThat(fila(id(a))).containsEntry("nombre", "A"); assertThat(fila(id(b))).containsEntry("nombre", "B");
    }
    @Test void laVinculacionDuraYLaLlaveCambiaSola() throws Exception {
        Tele t = vinculada("Una"); String primera = t.llave(); for (int dia = 0; dia < 100; dia++) { pasan(1440); assertThat(t.dentro()).as("día " + dia).isTrue(); } assertThat(t.llave()).isNotEqualTo(primera);
        pasan(89 * 1440); assertThat(t.dentro()).isTrue(); pasan(91 * 1440); assertThat(t.dentro()).as("90 días sin usarse").isFalse(); assertThat(t.llave()).isNull(); assertThat(acciones("TV_CADUCADA")).isEqualTo(1);
    }
    @Test void unCorteAlCambiarLaLlaveNoLaDesvincula() throws Exception {
        Tele t = vinculada("Una"); pasan(1500); String vieja = t.llave(); assertThat(t.dentro()).isTrue(); assertThat(t.llave()).isNotEqualTo(vieja);
        t.cookies.put("jl_tv", vieja); assertThat(t.dentro()).as("otra pestaña que iba en camino").isTrue(); assertThat(t.llave()).isEqualTo(vieja); pasan(600); assertThat(t.dentro()).as("se fue la luz antes de guardarla").isTrue(); assertThat(t.llave()).isNotEqualTo(vieja); assertThat(t.dentro()).isTrue();
    }
    @Test void unaLlaveCopiadaSeDetecta() throws Exception {
        Tele t = vinculada("Una"), ladron = new Tele(); ladron.cookies.put("jl_tv", t.llave()); pasan(1500); t.ve(); for (int i = 0; i < 5; i++) { pasan(1); assertThat(t.dentro()).isTrue(); }
        assertThat(ladron.dentro()).isFalse(); assertThat(t.dentro()).as("por seguridad se vuelve a vincular").isFalse(); assertThat(acciones("TV_LLAVE_REUSADA")).isEqualTo(1);
        Tele falsa = new Tele(); for (String x : List.of("", "x", UUID.randomUUID() + ".x", id(vinculada("Dos")) + ".x")) { falsa.cookies.put("jl_tv", x); assertThat(falsa.ve().getStatus()).isEqualTo(401); }
    }
    @Test void suspenderReactivarYDesvincularValenDesdeLaSiguienteConsulta() throws Exception {
        Tele t = vinculada("Una"), otra = vinculada("Dos"); UUID id = id(t); tvs.hacer(jefa, id, "suspender"); assertThat(t.ve().getContentAsString()).isEqualTo("{\"estado\":\"SUSPENDIDA\"}"); assertThat(otra.dentro()).isTrue(); assertThatThrownBy(() -> tvs.hacer(jefa, id, "recargar")).isInstanceOf(IllegalStateException.class);
        tvs.hacer(jefa, id, "reactivar"); assertThat(t.dentro()).isTrue(); String llave = t.llave(); tvs.hacer(jefa, id, "desvincular"); assertThat(t.ve().getStatus()).isEqualTo(401); assertThat(t.llave()).isNull(); t.cookies.put("jl_tv", llave); assertThat(t.dentro()).isFalse(); assertThat(otra.dentro()).isTrue();
        assertThatThrownBy(() -> tvs.hacer(jefa, id, "reactivar")).isInstanceOf(IllegalArgumentException.class); t.pideCodigo(); tvs.autorizar(jefa, t.codigo, "Una otra vez", ""); t.avance(); assertThat(t.dentro()).isTrue(); assertThat(id(t)).isNotEqualTo(id);
        assertThat(tvs.historial(id)).extracting(x -> x.get("accion")).containsExactly("TV_DESVINCULADA", "TV_REACTIVADA", "TV_SUSPENDIDA", "TV_CONECTADA", "TV_AUTORIZADA");
    }
    @Test void lasOrdenesLleganUnaVezYVencen() throws Exception {
        Tele t = vinculada("Una"); UUID id = id(t); tvs.hacer(jefa, id, "recargar"); String x = t.ve().getContentAsString(); assertThat(x).contains("RECARGAR"); String orden = x.replaceAll(".*\"orden\":\\{\"id\":\"([^\"]+)\".*", "$1");
        assertThat(t.pide(get("/api/v1/tv/pantalla").param("recibida", orden)).getContentAsString()).contains("\"orden\":null"); assertThat(fila(id).get("orden_hecha_en")).isNotNull(); assertThat(t.ve().getContentAsString()).contains("\"orden\":null");
        tvs.hacer(jefa, id, "actualizar"); assertThat(t.ve().getContentAsString()).contains("ACTUALIZAR"); pasan(11); assertThat(t.ve().getContentAsString()).as("una orden vieja no sorprende a nadie").contains("\"orden\":null");
        tvs.cambiar(jefa, id, "TV Sala", "Planta alta"); assertThat(fila(id)).containsEntry("nombre", "TV Sala").containsEntry("ubicacion", "Planta alta");
    }
    @Test void diceSiEstaConectadaSinEscribirDeMas() throws Exception {
        Tele t = vinculada("Una"); UUID id = id(t); t.pide(get("/api/v1/tv/pantalla").param("mide", "1920x1080").param("sonido", "true").param("app", "2").param("version", "'; drop")); assertThat(fila(id)).containsEntry("pantalla", "1920x1080").containsEntry("sonido", true).containsEntry("version", "2"); t.pide(get("/api/v1/tv/pantalla").param("mide", "<b>")); assertThat(fila(id).get("pantalla")).isNull();
        var antes = fila(id).get("vista_en"); reloj.t = reloj.t.plusSeconds(15); t.ve(); assertThat(fila(id).get("vista_en")).isEqualTo(antes); pasan(1); t.ve(); assertThat(fila(id).get("vista_en")).isNotEqualTo(antes); pasan(3); assertThat(fila(id)).containsEntry("conectada", false);
    }
    @Test void unaTelevisionNoEntraAlCrmNiLaSesionDelCrmALaTelevision() throws Exception {
        Tele t = vinculada("Una"); for (String r : List.of("/api/v1/auth/yo", "/api/v1/leads", "/api/v1/tablero", "/api/v1/clientes", "/api/v1/propiedades", "/api/v1/usuarios", "/api/v1/ajustes", "/api/v1/auditoria", "/api/v1/finanzas", "/api/v1/integraciones", "/api/v1/calidad", "/api/v1/direccion", "/api/v1/televisiones", "/api/v1/televisiones/" + id(t) + "/historial")) assertThat(t.pide(get(r)).getStatus()).as(r).isEqualTo(401);
        t.cookies.put("jl_sesion", t.llave()); assertThat(t.pide(get("/api/v1/leads")).getStatus()).isEqualTo(401); t.cookies.remove("jl_sesion");
        for (String a : List.of("suspender", "recargar", "desvincular")) assertThat(t.pide(post("/api/v1/televisiones/" + id(t) + "/" + a).with(csrf())).getStatus()).isEqualTo(401);
        web.perform(get("/api/v1/tv/pantalla").with(como(jefa))).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.estado").value("SIN_VINCULO")); web.perform(get("/api/v1/tv").with(como(jefa))).andExpect(status().is4xxClientError());
        web.perform(post("/api/v1/tv/solicitud")).andExpect(status().isForbidden());
    }
    @Test void soloDireccionYAdministracionLasGestionan() throws Exception {
        Tele t = vinculada("Una"), nueva = new Tele().pideCodigo(); UUID id = id(t);
        for (Usuario u : List.of(usuario("OFICINA", false), usuario("ASESOR", false), usuario("CONSULTA", false), usuario("ADMIN", true), usuario("DIRECCION", true))) {
            web.perform(get("/api/v1/televisiones").with(como(u))).andExpect(status().isForbidden()); web.perform(json(post("/api/v1/televisiones/autorizar"), "{'codigo':'" + nueva.codigo + "','nombre':'X'}").with(como(u))).andExpect(status().isForbidden());
            web.perform(post("/api/v1/televisiones/" + id + "/desvincular").with(csrf()).with(como(u))).andExpect(status().isForbidden());
        }
        assertThat(t.dentro()).isTrue(); for (String rol : List.of("ADMIN", "DIRECCION")) web.perform(get("/api/v1/televisiones").with(como(usuario(rol, false)))).andExpect(status().isOk()).andExpect(jsonPath("$.televisiones[0].nombre").value("Una")).andExpect(jsonPath("$.televisiones[0].huella").doesNotExist());
        web.perform(json(post("/api/v1/televisiones/autorizar"), "{'codigo':'" + nueva.codigo + "','nombre':' '}").with(como(jefa))).andExpect(status().isBadRequest()); web.perform(post("/api/v1/televisiones/" + id + "/formatear").with(csrf()).with(como(jefa))).andExpect(status().is4xxClientError());
    }
    @Test void veinteTelevisionesALaVezCompartenLaMismaVersion() throws Exception {
        List<Tele> todas = new ArrayList<>(); for (int i = 0; i < 20; i++) todas.add(vinculada("TV " + i)); jdbc.execute("truncate c21_consumo");
        try (var hilos = Executors.newFixedThreadPool(20)) { var fs = todas.stream().map(t -> hilos.submit(() -> { for (int i = 0; i < 5; i++) if (!t.dentro()) return false; return true; })).toList(); for (var f : fs) assertThat(f.get()).isTrue(); } assertThat(jdbc.queryForObject("select count(*) from c21_consumo", Long.class)).isZero();
    }
}
