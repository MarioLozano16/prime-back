package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.bot.Herramientas;
import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/** El sitio de la oficina y Cloudinary, con un servidor inventado. */
class PortalTest extends Base {
    @Autowired Portal portal; @Autowired Anterior anterior; @Autowired Importador importador; @Autowired Herramientas manos;
    final Map<String, String> paginas = new LinkedHashMap<>(); final List<String> subidas = Collections.synchronizedList(new ArrayList<>()); HttpServer s; String base; int respuesta = 200, visitas; boolean prohibido;
    @BeforeEach void abre() throws Exception {
        s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); base = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/", x -> {
            String ruta = x.getRequestURI().getPath(), r; int c = 200;
            if (ruta.startsWith("/v1_1/")) { subidas.add(ruta + " " + java.net.URLDecoder.decode(new String(x.getRequestBody().readAllBytes()), java.nio.charset.StandardCharsets.UTF_8)); c = respuesta; r = "{\"secure_url\":\"https://res.example/" + subidas.size() + ".jpg\"}"; }
            else if (ruta.equals("/sitemap.xml")) r = String.join("", paginas.keySet().stream().map(k -> "<loc>" + base + "/propiedad/" + k + "</loc>").toList()) + "<loc>" + base + "/blog/x</loc><loc>https://otro.example/propiedad/Z-1</loc>";
            else if (prohibido) { c = 403; r = "no"; visitas++; } else r = paginas.get(ruta.substring(ruta.lastIndexOf('/') + 1));
            byte[] b = r.getBytes(); x.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8"); x.sendResponseHeaders(c, b.length); x.getResponseBody().write(b); x.close();
        }); s.start();
    }
    @AfterEach void cierra() { s.stop(0); }
    static String id(int n) { return "00000000-0000-0000-0000-00000000000" + n; }
    static String ficha(int n, String precio, String estado) {
        String f = "https://fotos.example/properties/" + id(n) + "/";
        return "<script>x</script><script type=\"application/ld+json\">{\"@graph\":[{\"@id\":\"u#listing\",\"name\":\"Casa con alberca en Burgos\",\"description\":\"Jardín amplio. Informes 777 123 4567 o a@b.mx\",\"image\":[\"" + f + "a.jpg\",\"" + f + "b.jpg\"]},"
                + "{\"@id\":\"u#place\",\"address\":{\"streetAddress\":\"Calle Secreta 5\",\"addressLocality\":\"Temixco\",\"addressRegion\":\"Morelos\"},\"floorSize\":{\"value\":200},\"numberOfBedrooms\":3,\"numberOfFullBathrooms\":2,\"numberOfPartialBathrooms\":1,\"additionalProperty\":[{\"propertyID\":\"lotSize\",\"value\":350}]},"
                + "{\"@id\":\"u#offer\",\"price\":" + precio + ",\"priceCurrency\":\"MXN\",\"businessFunction\":\"http://x#Sell\"}]}</script><p>" + estado + "</p> <b>Casa</b> <i>Venta</i>";
    }
    @Test void cargaElSitioSinDuplicarNiGuardarDatosPersonales() {
        paginas.put("GI-1", ficha(1, "3000000", "Activo")); paginas.put("GI-2", ficha(2, "100", "Activo")); paginas.put("GI-3", ficha(3, "2000000", "Apartada"));
        portal.sincronizar(base, 0); assertThat(propiedades.count()).isEqualTo(2);
        Propiedad p = propiedades.findByClaveIgnoreCase("GI-1").orElseThrow();
        assertThat(p.origenId).isEqualTo(id(1)); assertThat(p.precio).isEqualByComparingTo("3000000"); assertThat(p.tipo).isEqualTo("Casa"); assertThat(p.zona).isEqualTo("Temixco, Morelos"); assertThat(p.recamaras).isEqualTo(3); assertThat(p.banos).isEqualByComparingTo("2.5"); assertThat(p.fotoUrl).endsWith("a.jpg");
        assertThat(p.descripcion).contains("Jardín amplio").doesNotContain("4567", "@"); assertThat(p.caracteristicas).isEqualTo("Construcción: 200 m². Terreno: 350 m²."); assertThat(propiedades.findByClaveIgnoreCase("GI-3").orElseThrow().estado).isEqualTo("EN_CONTRATO");
        assertThat(importador.ultima("SITIO").orElseThrow().resultado()).contains("2 nuevas", "Precio fuera de lo normal=1");
        assertThat(manos.ejecutar("buscar_propiedades", new ObjectMapper().valueToTree(Map.of("operacion", "VENTA", "zona", "Burgos")), llega("7771110009", "Busco casa", null)).toString()).contains("GI-1", "Jardín amplio", "/propiedad/GI-1");

        paginas.remove("GI-3"); paginas.put("GI-1", ficha(1, "2900000", "Activo")); paginas.remove("GI-2"); portal.sincronizar(base, 0);
        assertThat(propiedades.count()).isEqualTo(2); assertThat(propiedades.findByClaveIgnoreCase("GI-1").orElseThrow().precio).isEqualByComparingTo("2900000"); assertThat(jdbc.queryForObject("select count(*) from foto", Integer.class)).isEqualTo(4);
        paginas.clear(); portal.sincronizar(base, 0); assertThat(propiedades.findByClaveIgnoreCase("GI-1").orElseThrow().estado).isEqualTo("ACTIVA");      // un sitio vacío es una falla, no un inventario vacío
    }
    @Test void loQueSeQuitaDelSitioDejaDeOfrecerse() {
        paginas.put("GI-1", ficha(1, "3000000", "Activo")); paginas.put("GI-2", ficha(2, "3000000", "Activo")); portal.sincronizar(base, 0); paginas.remove("GI-2"); portal.sincronizar(base, 0);
        assertThat(propiedades.findByClaveIgnoreCase("GI-2").orElseThrow().estado).isEqualTo("PENDIENTE"); assertThat(propiedades.findByClaveIgnoreCase("GI-1").orElseThrow().estado).isEqualTo("ACTIVA");
    }
    @Test void laApiAnteriorSoloCompletaLoQueYaTenemos() {
        importador.aplicar(List.of(C21Test.fila("555555", "3000000", "Activo")), null, "EXCEL", reloj.t, null); List<Map<String, String>> pedido = new ArrayList<>();
        Cliente21 api = new Cliente21(new Config(null, null, null, false, null, null, false, null, null, new Config.C21(true, "https://x", "k", "656"), null, null)) {
            @Override public tools.jackson.databind.JsonNode leer(String ruta, Map<String, String> q) {
                pedido.add(q); if (q.get("page").equals("1")) return new ObjectMapper().readTree("[{\"id\":7,\"clave\":\"999998--656\"}]"); return new ObjectMapper().readTree("""
                    [{"id":555555,"clave":"","precioVenta":"1.00","status":"cancelada","descripcion":"<p>Casa con roof garden. 777 123 4567. Precio de oferta $2,500,000. También se renta amueblada. Ya está apartada.</p>","alberca":true,"ocultarPrecioInternet":true,"calle":"Calle Secreta",
                      "fotos":[{"orden":2,"path":"https://f.example/2.jpg"},{"orden":1,"path":"https://f.example/1.jpg"},{"orden":3,"path":"uploads/656/x.jpg"}]},{"clave":"999999--656","descripcion":"No pedida"}]""");
            }
        };
        anterior.completar(api); anterior.completar(api); assertThat(pedido).containsExactly(Map.of("page", "1", "status", "enPromocion", "idAfiliados", ""), Map.of("page", "2", "status", "enPromocion", "idAfiliados", ""), Map.of("page", "3", "status", "enPromocion", "idAfiliados", "")); assertThat(propiedades.count()).isEqualTo(1);
        Propiedad p = propiedades.findByClaveIgnoreCase("555555--656").orElseThrow(); assertThat(p.precio).isEqualByComparingTo("3000000"); assertThat(p.estado).isEqualTo("ACTIVA"); assertThat(p.fotoUrl).isEqualTo("https://f.example/1.jpg");
        assertThat(p.descripcion).contains("roof garden", "Con alberca").doesNotContain("4567", "Secreta", "2,500,000", "renta", "apartada"); assertThat(importador.ultima(null).orElseThrow().fuente()).isEqualTo("EXCEL");
        importador.aplicar(List.of(C21Test.fila("555555", "3000000", "Activo")), null, "EXCEL", reloj.t, null); p = propiedades.findByClaveIgnoreCase("555555--656").orElseThrow(); assertThat(propiedades.count()).isEqualTo(1); assertThat(p.descripcion).contains("roof garden"); assertThat(p.fotoUrl).isNotNull();
        Lead l = llega("7771110009", "Busco casa", null); assertThat(manos.ejecutar("consultar_propiedad", new ObjectMapper().valueToTree(Map.of("clave", "555555--656")), l).toString()).contains("roof garden", "precio no se publica").doesNotContain("3000000");

        assertThat(manos.ejecutar("enviar_fotos", new ObjectMapper().valueToTree(Map.of("clave", "555555--656")), l).toString()).contains("enviadas=0");
        jdbc.update("update foto set url = 'https://res.cloudinary.com/n/image/upload/v1/' || orden || '.jpg'"); enviados.clear();
        assertThat(manos.ejecutar("enviar_fotos", new ObjectMapper().valueToTree(Map.of("clave", "555555--656")), l).toString()).contains("enviadas=2"); assertThat(manos.ejecutar("enviar_fotos", new ObjectMapper().valueToTree(Map.of("clave", "555555--656")), l).toString()).contains("enviadas=0");
        envia(); assertThat(enviados.stream().filter(x -> x.tipo.equals("IMAGEN")).map(x -> x.extra.get("url"))).hasSize(2).allMatch(u -> u.toString().contains("/upload/c_limit,w_1600,q_auto,f_jpg/v1/"));
    }
    @Test void siElSitioLoProhibeNoInsisteYSoloEnlaza() {
        prohibido = true; paginas.put("GI-1", ""); paginas.put("555", ""); importador.aplicar(List.of(C21Test.fila("555", "3000000", "Activo")), null, "EXCEL", reloj.t, null);
        portal.sincronizar(base, 0); assertThat(visitas).isEqualTo(1); assertThat(portal.enlazar()).isEqualTo(1);
        assertThat(propiedades.findByClaveIgnoreCase("555--656").orElseThrow().fichaUrl).isEqualTo(base + "/propiedad/555"); assertThat(importador.ultima("SITIO")).isEmpty();
    }
    @Test void seSubenFotosDesdeElCrm() {
        importador.aplicar(List.of(C21Test.fila("555", "3000000", "Activo")), null, "EXCEL", reloj.t, null); Long id = propiedades.findByClaveIgnoreCase("555--656").orElseThrow().id;
        Cloudinary c = new Cloudinary("cloudinary://123456:falso@nube", jdbc, base); byte[] jpg = HexFormat.of().parseHex("ffd8ffe000104a46494600010100");
        c.agregar(id, jpg); c.agregar(id, jpg); assertThat(c.de(id)).hasSize(1); assertThat(propiedades.findById(id).orElseThrow().fotoUrl).startsWith("https://res.example/");
        assertThatThrownBy(() -> c.agregar(id, "<svg onload=x>".getBytes())).hasMessageContaining("JPG"); assertThatThrownBy(() -> new Cloudinary("", jdbc, base).agregar(id, jpg)).hasMessageContaining("Falta conectar");
    }
    @Test void lasFotosSeGuardanEnCloudinaryYNoSeRepiten() {
        paginas.put("GI-1", ficha(1, "3000000", "Activo")); portal.sincronizar(base, 0);
        new Cloudinary("", jdbc, base).vuelta(); assertThat(subidas).isEmpty(); assertThat(new Cloudinary("cloudinary://123456:*****@nube", jdbc, base).listo()).isFalse(); assertThat(new Cloudinary("\"123456:falso@nube\"\n", jdbc, base).listo()).isTrue();
        Cloudinary c = new Cloudinary("CLOUDINARY_URL=cloudinary://123456:falso@nube", jdbc, base); respuesta = 401; c.vuelta(); assertThat(subidas).hasSize(1); subidas.clear(); respuesta = 200;      // con la llave mala no insiste
        c = new Cloudinary("cloudinary://123456:falso@nube", jdbc, base); c.vuelta(); c.vuelta();
        assertThat(subidas).hasSize(2); assertThat(subidas.getFirst()).startsWith("/v1_1/nube/image/upload").contains("a.jpg", "api_key=123456", "signature=").doesNotContain("falso");
        assertThat(propiedades.findByClaveIgnoreCase("GI-1").orElseThrow().fotoUrl).isEqualTo("https://res.example/1.jpg"); assertThat(c.estado(true)).containsEntry("guardadas", 2L);
        portal.sincronizar(base, 0); assertThat(propiedades.findByClaveIgnoreCase("GI-1").orElseThrow().fotoUrl).isEqualTo("https://res.example/1.jpg");
    }
    @Test void cloudinaryAceptaLosDatosPorSeparado() {
        String k = "123456789012345", x = "abcdefghijklmnopqrstuvwxyz1", todo = k + ":" + x + "@nube";
        assertThat(Cloudinary.direccion("", k, x, "nube")).isEqualTo(todo); assertThat(Cloudinary.direccion(k, "", x, "nube")).isEqualTo(todo); assertThat(Cloudinary.direccion(" CLOUDINARY_API_SECRET=" + x, k + "\n", "", "nube")).isEqualTo(todo);
        assertThat(Cloudinary.direccion(x, "", k, "nube")).isEqualTo(todo); assertThat(Cloudinary.direccion("cloudinary://1:2@otra", k, x, "nube")).isEqualTo("cloudinary://1:2@otra");
        assertThat(Cloudinary.direccion(k, "", "", "nube")).isEmpty(); assertThat(Cloudinary.direccion("", k, k, "nube")).isEmpty(); assertThat(new Cloudinary(todo, jdbc, "http://x").listo()).isTrue();
    }

    // ---- La API oficial es la única fuente
    @Autowired com.jlprime.api.c21.Cloudinary nube; @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Test void delSitioSoloSeTomaElEnlaceSinAbrirNingunaFicha() {
        Propiedad p = propiedad("GI-1", null), q = propiedad("GI-2", null); p.origenId = id(1); q.origenId = id(2); propiedades.saveAll(List.of(p, q)); prohibido = true; paginas.put("GI-1", "x");
        new Portal(new Config(null, null, null, false, null, null, false, null, null, new Config.C21(false, null, null, "656"), base, null), propiedades, importador, jdbc, tx, reloj, nube).vuelta();
        assertThat(visitas).isZero(); assertThat(propiedades.findById(p.id).orElseThrow().fichaUrl).isEqualTo(base + "/propiedad/GI-1"); assertThat(propiedades.findById(q.id).orElseThrow().fichaUrl).as("si no está publicada no se inventa").isNull(); assertThat(propiedades.count()).isEqualTo(2);
    }
    @Test void laApiAnteriorNoCorreSiNadieLaEnciende() {
        var vieja = org.mockito.Mockito.mock(Anterior.class); var t = new com.jlprime.api.reparto.Tareas(motor, citas, null, null, null, reloj, null, null, wa, null, null, vieja, null, null, null, null, null, null, null, avisos); t.anterior(); org.mockito.Mockito.verifyNoInteractions(vieja);
        org.springframework.test.util.ReflectionTestUtils.setField(t, "antiguas", true); t.anterior(); org.mockito.Mockito.verify(vieja).vuelta(); assertThat(alertas.findAll()).as("encenderla deja constancia").anyMatch(a -> a.tipo.equals("API_ANTERIOR"));
    }
    @Autowired com.jlprime.api.reparto.Datos avisos;
}
