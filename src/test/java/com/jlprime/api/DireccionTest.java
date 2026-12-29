package com.jlprime.api;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.*;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** El tablero de Dirección. Hoy es miércoles 16 de diciembre de 2026, 10:00. */
class DireccionTest extends Base {
    RequestPostProcessor como(String rol, boolean prueba) { Usuario u = new Usuario(); u.nombre = "Persona de prueba"; u.rol = rol; u.prueba = prueba; return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)))); }
    void guarda(String tipo, String k, String datos) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, now(), now())", tipo, k, datos); }
    void lead(String k, String tel, String de, String casa, String medio, String entro, String etapa) { guarda("Lead", k, "{\"Phones\":[" + (tel == null ? "" : "{\"number\":\"" + tel + "\"}") + "],\"AssignedMemberKey\":" + j(de) + ",\"InterestListingKey\":" + j(casa) + ",\"ContactMedium\":" + j(medio) + ",\"Stage\":\"" + etapa + "\",\"OriginalEntryTimestamp\":\"" + entro + "\"}"); }
    void cliente(String k, String tel, String entro) { guarda("Client", k, "{\"Phones\":[{\"number\":\"" + tel + "\"}],\"OriginalEntryTimestamp\":\"" + entro + "\"}"); }
    static String j(String s) { return s == null ? "null" : "\"" + s + "\""; }
    ResultActions ve(String por) throws Exception { return web.perform(get("/api/v1/direccion?por=" + por).with(como("DIRECCION", false))); }
    @BeforeEach void arma() {
        Asesor ana = asesor("Ana Uno", "7770000001"); ana.externoId = "m1"; asesores.save(ana); for (String[] m : new String[][]{{"m1", "Ana Uno", "Active"}, {"m2", "Beto Dos", "Active"}, {"m3", "Se Fue", "Inactive"}}) guarda("Member", m[0], "{\"MemberFullName\":\"" + m[1] + "\",\"MemberStatus\":\"" + m[2] + "\",\"MemberPhotoURL\":\"https://fotos.test/" + m[0] + ".jpg\"}");
        propiedad("700001--656", ana); Propiedad b = propiedad("700002--656", null); b.operacion = "RENTA"; propiedades.save(b); Propiedad c = propiedad("700003--656", ana); c.estado = "CERRADA"; propiedades.save(c);
        cliente("c0", "7771110001", "2026-11-01T10:00:00Z"); cliente("c1", "7771110002", "2026-12-15T18:00:00Z");
        lead("l1", "7771110001", "m1", "700001", "WhatsApp", "2026-12-15T18:00:00Z", "Nuevo"); lead("l2", "7771110002", "m1", "700001", "WhatsApp", "2026-12-15T18:00:01Z", "Nuevo"); lead("l3", null, null, "888", null, "2026-12-16T15:00:00Z", "Nuevo");
        lead("l4", "7771110004", "m2", null, "Portal", "2026-12-08T15:00:00Z", "Cerrado Perdido"); lead("l5", "7771110005", null, null, "Portal", "2026-12-10T15:00:00Z", "Nuevo"); lead("l6", "7771110006", "m2", null, "Portal", "2026-11-20T15:00:00Z", "Nuevo");
    }

    @Test void cuentaSoloLoQueEstaRegistradoYComparaElMismoTramo() throws Exception {
        ve("semana").andExpect(status().isOk()).andExpect(jsonPath("$.prospectos.total").value(3)).andExpect(jsonPath("$.prospectos.anterior").value(1)).andExpect(jsonPath("$.yaTenianRegistro").value(1)).andExpect(jsonPath("$.sinTelefono").value(1)).andExpect(jsonPath("$.clientes").value(2)).andExpect(jsonPath("$.clientesNuevos.total").value(1)).andExpect(jsonPath("$.clientesNuevos.anterior").value(0))
            .andExpect(jsonPath("$.abiertos").value(5)).andExpect(jsonPath("$.sinResponsable").value(2)).andExpect(jsonPath("$.canales[0].canal").value("WhatsApp")).andExpect(jsonPath("$.canales[0].total").value(2)).andExpect(jsonPath("$.canales[?(@.canal == 'Portal')].anterior").value(1)).andExpect(jsonPath("$.canales[?(@.canal == 'Sin dato')].total").value(1))
            .andExpect(jsonPath("$.serie.length()").value(5)).andExpect(jsonPath("$.serie[4].prospectos").value(3)).andExpect(jsonPath("$.serie[3].prospectos").value(2)).andExpect(jsonPath("$.asignaciones.encendida").value(false)).andExpect(jsonPath("$.asignaciones.evaluadas").value(0));
    }
    @Test void dicePorAsesoraPropiedadesEInventario() throws Exception {
        ve("semana").andExpect(jsonPath("$.equipo.length()").value(2)).andExpect(jsonPath("$.equipo[0].nombre").value("Ana Uno")).andExpect(jsonPath("$.equipo[0].recibidos").value(2)).andExpect(jsonPath("$.equipo[0].propiedades").value(1)).andExpect(jsonPath("$.equipo[1].abiertos").value(1))
            .andExpect(jsonPath("$.interes[0].clave").value("700001")).andExpect(jsonPath("$.interes[0].prospectos").value(2)).andExpect(jsonPath("$.interes[1].id").isEmpty()).andExpect(jsonPath("$.inventario.disponibles").value(2)).andExpect(jsonPath("$.inventario.renta").value(1)).andExpect(jsonPath("$.inventario.sin_captadora").value(1)).andExpect(jsonPath("$.inventario.sin_foto").value(2));
    }
    @Test void sinHistoricoNoCompara() throws Exception { jdbc.update("delete from espejo21 where llave in ('l4','l5','l6','c0')"); ve("semana").andExpect(jsonPath("$.prospectos.total").value(3)).andExpect(jsonPath("$.prospectos.anterior").isEmpty()).andExpect(jsonPath("$.clientesNuevos.anterior").isEmpty()).andExpect(jsonPath("$.canales[0].anterior").isEmpty()).andExpect(jsonPath("$.serie.length()").value(1)); jdbc.update("delete from espejo21"); ve("mes").andExpect(status().isOk()).andExpect(jsonPath("$.prospectos.total").value(0)).andExpect(jsonPath("$.serie.length()").value(0)); }
    @Test void diaYMesTambien() throws Exception { ve("dia").andExpect(jsonPath("$.prospectos.total").value(1)).andExpect(jsonPath("$.prospectos.anterior").value(0)); ve("mes").andExpect(jsonPath("$.prospectos.total").value(5)).andExpect(jsonPath("$.prospectos.anterior").isEmpty()); ve("siglo").andExpect(status().isBadRequest()); }
    @Test void soloDireccion() throws Exception { for (String r : List.of("OFICINA", "ASESOR", "CONSULTA")) web.perform(get("/api/v1/direccion").with(como(r, false))).andExpect(status().isForbidden()); web.perform(get("/api/v1/direccion").with(como("DIRECCION", true))).andExpect(status().isForbidden()); web.perform(get("/api/v1/direccion")).andExpect(status().isUnauthorized()); }
    @Test void laFichaMuestraLoQue21OnlineSabeSinInventar() throws Exception {
        guarda("Property", "700001", "{\"ListingKey\":\"700001\",\"YearBuilt\":2015,\"AssociationAmenities\":[\"Alberca\",\"Gimnasio\"],\"PoolPrivateYN\":false,\"CoolingYN\":true,\"UnparsedAddress\":null,\"AssociationFee\":2500,\"AssociationFeeCurrency\":\"MXN\",\"OnMarketDate\":\"2026-10-05\",\"ListAgentEmail\":\"no@mostrar.test\"}"); long id = propiedades.porClave("700001").orElseThrow().id, sin = propiedades.porClave("700002").orElseThrow().id;
        String r = web.perform(get("/api/v1/propiedades/" + id + "/21online").with(como("ASESOR", false))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(r).contains("2015", "Alberca, Gimnasio", "Aire acondicionado", "$2,500 MXN", "05/10/2026").doesNotContain("Alberca propia", "Dirección", "no@mostrar"); web.perform(get("/api/v1/propiedades/" + sin + "/21online").with(como("ASESOR", false))).andExpect(content().json("[]"));
    }
    @Test void elEquipoTraeFotoYCifras() throws Exception { web.perform(get("/api/v1/asesores").with(como("DIRECCION", false))).andExpect(jsonPath("$[0].foto").value("https://fotos.test/m1.jpg")).andExpect(jsonPath("$[0].abiertos").value(0)).andExpect(jsonPath("$[0].faltas.length()").value(0)); }
}
