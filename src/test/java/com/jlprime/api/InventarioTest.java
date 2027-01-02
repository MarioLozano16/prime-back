package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.ResultActions;

/** Importador con archivos inventados que tienen la forma del inventario básico de 21Online. */
class InventarioTest extends Base {
    static final String[] COL = {"ID", "Clave", "Estado", "Operación", "Tipo", "Subtipo", "Calle", "Número", "Interior", "Colonia", "Municipio / Ciudad", "Precio", "Moneda", "m² construcción", "m² terreno", "Recámaras", "Baños", "Medios baños", "Estacionamientos", "Asesor"};
    static String[] fila(String id, String clave, String estado, String precio, String calle) { return new String[]{id, clave, estado, "Venta", "Habitacional", "Casa", calle, "5", "", "Burgos", "Temixco", precio, "MXN", "180.0", "250.5", "3", "2", "1", "2", "Asesora Uno"}; }
    static byte[] libro(String[]... filas) throws IOException {
        StringBuilder s = new StringBuilder("<worksheet><sheetData>"); int n = 0;
        for (String[] f : java.util.stream.Stream.concat(java.util.stream.Stream.<String[]>of(COL), Arrays.stream(filas)).toList()) {
            s.append("<row>"); n++;
            for (int i = 0; i < f.length; i++) if (!f[i].isEmpty()) s.append("<c r=\"").append((char) ('A' + i)).append(n).append("\" t=\"inlineStr\"><is><t>").append(f[i]).append("</t></is></c>");
            s.append("</row>");
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) { z.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml")); z.write(s.append("</sheetData></worksheet>").toString().getBytes(StandardCharsets.UTF_8)); }
        return b.toByteArray();
    }
    ResultActions ficha(long id, String cuerpo, String rol) throws Exception {
        Usuario u = new Usuario(); u.nombre = "Prueba"; u.rol = rol;
        return web.perform(put("/api/v1/propiedades/" + id + "/ficha21").contentType(MediaType.APPLICATION_JSON).content(cuerpo).with(csrf()).with(authentication(UsernamePasswordAuthenticationToken.authenticated(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol))))));
    }
    @Test void soloDireccionAnotaLoQueDiceLaFichaYNoContradiceALaApi() throws Exception {
        Asesor ana = asesor("Ana Uno", "7770000001"); Propiedad sin = propiedad("700001--656", null), con = propiedad("700002--656", ana);
        ficha(sin.id, "{\"claveGi\":\"GI-1234567\"}", "MARKETING").andExpect(status().isForbidden()); ficha(sin.id, "{\"claveGi\":\"700001\"}", "DIRECCION").andExpect(status().isBadRequest());
        ficha(sin.id, "{\"claveGi\":\"GI-1234567\",\"captadorId\":" + ana.id + "}", "DIRECCION").andExpect(status().isOk()); assertThat(propiedades.porClave("GI-1234567").orElseThrow()).satisfies(p -> { assertThat(p.id).isEqualTo(sin.id); assertThat(p.captadorId).isEqualTo(ana.id); });
        ficha(con.id, "{\"captadorId\":" + ana.id + "}", "DIRECCION").andExpect(status().isBadRequest()); ficha(con.id, "{\"claveGi\":\"GI-1234567\"}", "DIRECCION").andExpect(status().isBadRequest()); assertThat(jdbc.queryForObject("select count(*) from auditoria where accion = 'FICHA_21'", Integer.class)).isEqualTo(1);
    }
    ResultActions sube(byte[] b, String huella, boolean prueba, String rol) throws Exception {
        Usuario u = new Usuario(); u.nombre = "Prueba"; u.rol = rol; u.prueba = prueba;
        var q = multipart("/api/v1/propiedades/importacion" + (huella == null ? "" : "/aplicar")).file(new MockMultipartFile("archivo", "x.xlsx", MediaType.APPLICATION_OCTET_STREAM_VALUE, b));
        if (huella != null) q.param("huella", huella);
        return web.perform(q.with(csrf()).with(authentication(UsernamePasswordAuthenticationToken.authenticated(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol))))));
    }
    String revisa(byte[] b) throws Exception { return com.jayway.jsonpath.JsonPath.read(sube(b, null, false, "ADMIN").andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.huella"); }

    @Test void vistaPreviaNoEscribeYAplicarActualizaPorId() throws Exception {
        Asesor uno = asesor("Asesora UNO", "7770000001"); byte[] b = libro(fila("id-1", "100001--656", "Activo", "3000000", "Calle A"));
        String h = revisa(b); assertThat(propiedades.count()).isZero();
        sube(b, h, false, "ADMIN").andExpect(status().isOk()).andExpect(jsonPath("$.cuenta.NUEVA").value(1));
        Propiedad p = propiedades.findAll().getFirst(); assertThat(p.origenId).isEqualTo("id-1"); assertThat(p.titulo).isEqualTo("Casa en venta en Burgos"); assertThat(p.zona).isEqualTo("Burgos, Temixco"); assertThat(p.banos).isEqualByComparingTo("2.5"); assertThat(p.captadorId).isEqualTo(uno.id);
        assertThat(p.caracteristicas).isEqualTo("Construcción: 180 m². Terreno: 250.5 m². Estacionamientos: 2.").doesNotContain("Calle A");
        sube(b, null, false, "ADMIN").andExpect(jsonPath("$.cuenta.IGUAL").value(1));
        p.titulo = "Título a mano"; p.fotoUrl = "https://x.test/a.jpg"; propiedades.save(p);
        byte[] c = libro(fila("id-1", "100001--656", "Apartada", "2900000", "Calle A"));
        sube(c, h, false, "ADMIN").andExpect(status().isConflict());                                                  // otra cosa que la revisada
        sube(c, revisa(c), false, "ADMIN").andExpect(jsonPath("$.cuenta.CAMBIA").value(1)).andExpect(jsonPath("$.filas[0].cambios.length()").value(2));
        Propiedad q = propiedades.findAll().getFirst(); assertThat(propiedades.count()).isEqualTo(1); assertThat(q.precio).isEqualByComparingTo("2900000"); assertThat(q.estado).isEqualTo("EN_CONTRATO"); assertThat(q.titulo).isEqualTo("Título a mano"); assertThat(q.fotoUrl).isNotNull();
        byte[] e = libro(fila("id-1", "100001--656", "Cancelado", "", "Calle A")); sube(e, revisa(e), false, "ADMIN"); assertThat(propiedades.findAll().getFirst().estado).isEqualTo("CANCELADA");
    }
    @Test void separaLoMaloYSenalaDuplicados() throws Exception {
        propiedad("P-1", null);
        byte[] b = libro(fila("a", "1--656", "Activo", "3000000", "Calle A"), fila("b", "2--656", "Activo", "3000000", "calle a"), fila("c", "3--656", "Activo", "100", "X"), fila("d", "4--656", "Activo", "3000000", "Y"), fila("d", "5--656", "Activo", "3000000", "Y"),
                fila("e", "6--656", "Activo", "3000000", "Z"), fila("f", "6--656", "Activo", "3000000", "W"), fila("g", "'--656", "Borrador", "", ""), fila("h", "7--656", "Cancelado", "3000000", "V"), fila("i", "P-1", "Activo", "3000000", "U"));
        sube(b, null, false, "DIRECCION").andExpect(jsonPath("$.cuenta.NUEVA").value(2)).andExpect(jsonPath("$.cuenta.ERROR").value(5)).andExpect(jsonPath("$.cuenta.OMITIDA").value(2)).andExpect(jsonPath("$.cuenta.CAMBIA").value(1)).andExpect(jsonPath("$.asesoresSinAlta[0]").value("Asesora Uno")).andExpect(jsonPath("$.avisos").value(2))
                .andExpect(jsonPath("$.filas[0].motivo").value(org.hamcrest.Matchers.containsString("Posible duplicado"))).andExpect(jsonPath("$.filas[2].motivo").value(org.hamcrest.Matchers.containsString("Precio fuera")));
    }
    @Test void rechazaArchivosMalosYSoloDireccionPuede() throws Exception {
        for (byte[] b : List.of("hola".getBytes(), new byte[0], libro())) sube(b, null, false, "ADMIN").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
        for (String r : List.of("OFICINA", "ASESOR", "CONSULTA")) sube(libro(), null, false, r).andExpect(status().isForbidden());
        reloj.t = java.time.Instant.now(); var c = web.perform(post("/api/v1/auth/demo").contentType(MediaType.APPLICATION_JSON).content("{\"rol\":\"ADMIN\"}").with(csrf())).andReturn().getResponse().getCookies();
        web.perform(multipart("/api/v1/propiedades/importacion").file(new MockMultipartFile("archivo", libro())).with(csrf()).cookie(c)).andExpect(status().isForbidden());       // la demostración, nunca
    }
    /** El archivo real nunca entra al repositorio: se prueba solo donde exista, y solo se miran totales. */
    @Test void archivoRealSiEstaDisponible() throws Exception {
        String ruta = System.getenv("INVENTARIO_REAL"); org.junit.jupiter.api.Assumptions.assumeTrue(ruta != null);
        byte[] b = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(ruta)); String h = revisa(b);
        String r = sube(b, h, false, "ADMIN").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        System.out.println("REAL " + com.jayway.jsonpath.JsonPath.read(r, "$.cuenta") + " avisos " + com.jayway.jsonpath.JsonPath.read(r, "$.avisos"));
        List<String> ms = com.jayway.jsonpath.JsonPath.read(r, "$.filas[*].motivo"); Map<String, Integer> t = new TreeMap<>(); ms.stream().filter(Objects::nonNull).forEach(m -> t.merge(m, 1, Integer::sum)); System.out.println("REAL " + t);
        sube(b, null, false, "ADMIN").andExpect(jsonPath("$.cuenta.NUEVA").value(0)).andExpect(jsonPath("$.cuenta.CAMBIA").value(0));
    }
}
