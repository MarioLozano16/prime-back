package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jlprime.api.canal.*;
import com.jlprime.api.modelo.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.ObjectMapper;

/** Messenger, Instagram, formularios de anuncios y comentarios, con eventos como los manda Meta. */
@TestPropertySource(properties = {"jlprime.redes.enabled=true", "jlprime.redes.responde=true", "jlprime.redes.token=falso", "jlprime.redes.pagina=500", "jlprime.redes.instagram=600"})
class RedesTest extends Base {
    @MockitoSpyBean Redes redes;
    @BeforeEach void red() {
        guardia(asesor("G1", "7770000001"), "2026-12-16");
        doReturn("Persona Ficticia").when(redes).nombre(any(), any()); doAnswer(i -> { enviados.add(i.getArgument(0)); return "m_" + UUID.randomUUID(); }).when(redes).enviar(any());
    }
    void manda(String c) throws Exception { web.perform(post("/api/webhooks/whatsapp").content(c).header("X-Hub-Signature-256", "sha256=" + Webhook.hmac(c.getBytes(StandardCharsets.UTF_8), "secreto"))).andExpect(status().isOk()); recepcion.vuelta(); envia(); }
    static String directo(String objeto, String cuenta, String id, String de, String mensaje) { return "{\"object\":\"" + objeto + "\",\"entry\":[{\"id\":\"" + cuenta + "\",\"messaging\":[{\"sender\":{\"id\":\"" + de + "\"},\"recipient\":{\"id\":\"" + cuenta + "\"},\"message\":{\"mid\":\"" + id + "\"," + mensaje + "}}]}]}"; }
    static String cambio(String campo, String valor) { return "{\"object\":\"page\",\"entry\":[{\"id\":\"500\",\"changes\":[{\"field\":\"" + campo + "\",\"value\":" + valor + "}]}]}"; }
    List<Salida> alCliente() { return enviados.stream().filter(s -> s.para.equals("CLIENTE")).toList(); }

    @Test void messengerEntraSeReparteContestaPorAhiYPideElTelefono() throws Exception {
        propiedad("630595--656", null);
        String m = directo("page", "500", "m1", "9001", "\"text\":\"Quiero comprar, me interesa la clave 630595--656\",\"referral\":{\"ad_id\":\"77\",\"ads_context_data\":{\"ad_title\":\"Casa en Burgos\"}}"); manda(m); manda(m);
        Lead l = leads.findAll().getFirst(); Cliente c = clientes.findAll().getFirst();
        assertThat(leads.count()).isEqualTo(1); assertThat(l.canal).isEqualTo("FACEBOOK"); assertThat(l.origen).isEqualTo("Anuncio: Casa en Burgos"); assertThat(l.propiedadId).isNotNull(); assertThat(de(l)).isEqualTo("G1");
        assertThat(c.nombre).isEqualTo("Persona Ficticia"); assertThat(c.telefono).isNull(); assertThat(c.facebookId).isEqualTo("9001");
        assertThat(alCliente()).singleElement().satisfies(s -> { assertThat(s.canal).isEqualTo("FACEBOOK"); assertThat(s.telefono).isEqualTo("9001"); });
        for (String t : List.of("Hasta 3 millones", "En 3 meses", "De contado")) { pasan(1); manda(directo("page", "500", "m" + t.hashCode(), "9001", "\"text\":\"" + t + "\"")); }
        assertThat(alCliente().getLast().cuerpo).contains("número de WhatsApp");
        pasan(1); manda(directo("page", "500", "m9", "9001", "\"text\":\"Claro, 777 123 45 67\"")); assertThat(clientes.findById(c.id).orElseThrow().telefono).isEqualTo("7771234567");
        // Después escribe por WhatsApp: es la misma persona y el mismo caso.
        llega("7771234567", "Hola de nuevo", null); assertThat(clientes.count()).isEqualTo(1); assertThat(leads.count()).isEqualTo(1); assertThat(clientes.findById(c.id).orElseThrow().ultimoCanal).isEqualTo("WHATSAPP");
    }
    @Test void instagramYLoQueNoEsMensaje() throws Exception {
        manda(directo("instagram", "600", "i1", "8001", "\"attachments\":[{\"type\":\"image\"}]")); assertThat(leads.findAll()).singleElement().matches(l -> l.canal.equals("INSTAGRAM")); assertThat(mensajes.findAll().getFirst().texto).isEqualTo("[Imagen]");
        manda(directo("page", "999", "x1", "8002", "\"text\":\"Hola\"")); manda("{\"object\":\"page\",\"entry\":[{\"id\":\"500\",\"messaging\":[{\"sender\":{\"id\":\"8003\"},\"read\":{\"watermark\":1}}]}]}"); assertThat(clientes.count()).isEqualTo(1);
    }
    @Test void siContestaLaOficinaDesdeLaPaginaElBotSeCalla() throws Exception {
        manda(directo("page", "500", "m1", "9001", "\"text\":\"Hola\"")); assertThat(alCliente()).hasSize(1);
        String eco = "{\"object\":\"page\",\"entry\":[{\"id\":\"500\",\"messaging\":[{\"sender\":{\"id\":\"500\"},\"recipient\":{\"id\":\"9001\"},\"message\":{\"mid\":\"%s\",\"is_echo\":true,\"text\":\"%s\"}}]}]}";
        manda(eco.formatted("e1", "¿Busca comprar, rentar, vender o dar en renta un inmueble?")); assertThat(mensajes.findAll()).noneMatch(m -> m.autor.equals("PERSONA"));      // lo mandó este sistema
        manda(eco.formatted("e2", "Hola, soy Laura de la oficina")); assertThat(mensajes.findAll()).anyMatch(m -> m.autor.equals("PERSONA"));
        manda(directo("page", "500", "m2", "9001", "\"text\":\"Gracias\"")); assertThat(alCliente()).hasSize(1); assertThat(clientes.count()).isEqualTo(1);
    }
    @Test void soloRegistraMientrasNoSePermitaContestar() throws Exception {
        doReturn(false).when(redes).responde(); manda(directo("page", "500", "m1", "9001", "\"text\":\"Quiero comprar en Burgos\""));
        assertThat(alCliente()).isEmpty(); assertThat(leads.findAll()).singleElement().matches(l -> l.asesorId != null);
    }
    @Test void elFormularioEntraAlRepartoYSiMetaFallaSeVuelveAIntentar() throws Exception {
        doThrow(new IllegalStateException("Meta caída")).when(redes).formulario("123"); manda(cambio("leadgen", "{\"leadgen_id\":\"123\"}")); for (int i = 0; i < 8; i++) recepcion.vuelta();
        assertThat(leads.count()).isZero(); assertThat(jdbc.queryForObject("select intentos from entrada", Integer.class)).isEqualTo(1);
        doReturn(new ObjectMapper().readTree("{\"campaign_name\":\"Burgos\",\"field_data\":[{\"name\":\"full_name\",\"values\":[\"Persona Ficticia\"]},{\"name\":\"phone_number\",\"values\":[\"+527771110009\"]},{\"name\":\"email\",\"values\":[\"a@ejemplo.test\"]},{\"name\":\"¿qué_busca?\",\"values\":[\"Quiero comprar una casa\"]}]}")).when(redes).formulario("123");
        pasan(2); recepcion.vuelta(); envia();
        Lead l = leads.findAll().getFirst(); assertThat(l.canal).isEqualTo("FORMULARIO"); assertThat(l.tipo).isEqualTo("COMPRADOR"); assertThat(l.origen).isEqualTo("Anuncio: Burgos"); assertThat(de(l)).isEqualTo("G1"); assertThat(alCliente()).isEmpty();
        assertThat(clientes.findAll().getFirst().telefono).isEqualTo("7771110009"); assertThat(enviados).anyMatch(s -> s.para.equals("ASESOR") && s.uso.equals("AVISO"));
    }
    @Test void losComentariosVanAMarketingYNoSonClientes() throws Exception {
        manda(cambio("feed", "{\"item\":\"comment\",\"verb\":\"add\",\"comment_id\":\"c1\",\"from\":{\"id\":\"9\",\"name\":\"Persona Ficticia\"},\"message\":\"¿Precio?\"}")); manda(cambio("feed", "{\"item\":\"comment\",\"verb\":\"add\",\"comment_id\":\"c2\",\"from\":{\"id\":\"500\"},\"message\":\"Le escribimos\"}")); manda(cambio("feed", "{\"item\":\"reaction\",\"verb\":\"add\"}"));
        assertThat(clientes.count()).isZero(); assertThat(alertas.findAll()).singleElement().satisfies(a -> assertThat(a.texto).startsWith("Marketing: comentario de Persona Ficticia en Facebook: «¿Precio?»"));
    }
    @Test void elEnvioHablaComoMeta() throws Exception {
        List<String> pide = Collections.synchronizedList(new ArrayList<>()); int[] codigo = {200}; HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", x -> { pide.add(x.getRequestURI() + " " + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); byte[] b = (codigo[0] == 200 ? "{\"message_id\":\"m_1\"}" : "{\"error\":{\"code\":190}}").getBytes(); x.sendResponseHeaders(codigo[0], b.length); x.getResponseBody().write(b); x.close(); }); s.start();
        try {
            Redes r = new Redes(true, true, "falso", "500", "600", "v0", "http://127.0.0.1:" + s.getAddress().getPort()); Salida m = new Salida(); m.telefono = "9001"; m.canal = "INSTAGRAM"; m.tipo = "BOTONES"; m.cuerpo = "palabra ".repeat(200); m.extra = Map.of("botones", Map.of("cita_si:1", "Sí"));
            assertThat(r.enviar(m)).isEqualTo("m_1"); assertThat(pide).hasSize(2).allMatch(x -> x.startsWith("/v0/500/messages")); assertThat(pide.getFirst()).doesNotContain("quick_replies"); assertThat(pide.getLast()).contains("quick_replies", "cita_si:1", "\"id\":\"9001\"");
            codigo[0] = 401; m.cuerpo = "Hola"; assertThatThrownBy(() -> r.enviar(m)).isInstanceOfSatisfying(Whatsapp.Error.class, e -> assertThat(e.sinLlave && e.seguro).isTrue());
        } finally { s.stop(0); }
    }
}
