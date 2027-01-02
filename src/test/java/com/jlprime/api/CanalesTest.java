package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.*;

/** Instagram, Messenger y formularios con un Zernio de mentira. Nada de esto contesta: solo se mira. */
@TestPropertySource(properties = {"jlprime.zernio.enabled=true", "jlprime.zernio.pilot-enabled=true", "jlprime.zernio.api-key=falsa", "jlprime.zernio.account-id=cta", "jlprime.zernio.profile-id=perfil", "jlprime.zernio.numero=+52 1 777 000 0099", "jlprime.zernio.test-phone=+52 777 555 4321", "jlprime.asignacion.ejecucion=true"})
class CanalesTest extends Base {
    static final String IG = "17841400000000001", FB = "98765432109876543"; @Autowired Canales canales; @Autowired Supervision supervision; @Autowired Avisos avisos; @Autowired Relaciones relaciones; @MockitoBean Zernio z; @MockitoBean Destino21 destino; @Autowired ObjectMapper json;
    final Map<String, List<String>> conv = new HashMap<>(), msj = new HashMap<>(); final List<String> formas = new ArrayList<>(); Asesor ana, beto, caro;

    JsonNode datos(Collection<String> xs) { return json.readTree("{\"data\":[" + String.join(",", xs) + "]}"); }
    @BeforeEach void arma() {
        jdbc.execute("truncate asignacion_cambio, asesor_reparto"); control("-"); jdbc.update("update piloto_control set canales_desde = ?, fichas_desde = ?, paro = false", ts(reloj.t), ts(reloj.t)); ReflectionTestUtils.setField(canales, "cuentas", Instant.EPOCH); ReflectionTestUtils.setField(canales, "formularios", Instant.EPOCH);
        jdbc.update("update asignacion_control set valor = 'si' where clave in ('sombra','reparto_nuevo')"); jdbc.update("update asignacion_control set valor = ? where clave = 'sombra_desde'", reloj.t.toString()); jdbc.update("update asignacion_control set valor = 'SUPERVISION' where clave = 'modo'");
        ana = persona("m1", "Ana Uno", "7770000001"); beto = persona("m2", "Beto Dos", "7770000002"); caro = persona("m3", "Caro Tres", "7770000003"); guardia(caro, "2026-12-16"); guardia(ana, "2026-12-16"); propiedad("700001--656", beto);
        when(z.cuenta("cta")).thenReturn(json.readTree("{\"id\":\"cta\",\"platform\":\"whatsapp\",\"profileId\":\"perfil\"}"));
        when(z.redes()).thenReturn(datos(List.of("{\"id\":\"ig\",\"platform\":\"instagram\",\"profileId\":\"perfil\",\"username\":\"of\"}", "{\"id\":\"fb\",\"platform\":\"facebook\",\"profileId\":\"perfil\"}", "{\"id\":\"ajena\",\"platform\":\"facebook\",\"profileId\":\"otro\"}")));
        when(z.cambios(any(), any(), any())).thenAnswer(i -> datos(conv.getOrDefault(i.<String>getArgument(0), List.of()))); when(z.mensajes(any(), any())).thenAnswer(i -> datos(msj.getOrDefault(i.<String>getArgument(0), List.of()).reversed())); when(z.formularios(any(), any())).thenAnswer(i -> datos(formas));
    }
    @AfterEach void apaga() { control("-"); }
    void control(String x) { jdbc.update("update asignacion_control set valor = case clave when 'sombra_desde' then '-' when 'caducidad_minutos' then '120' when 'api_mes' then '100000' when 'modo' then 'DESACTIVADO' when 'autorizacion' then ? when 'operaciones' then '-' else 'no' end", x); }
    static Timestamp ts(Instant t) { return Timestamp.from(t); }
    Asesor persona(String k, String nombre, String tel) { Asesor a = asesor(nombre, tel); a.externoId = k; a.whatsapp = "52" + tel; a.whatsappValidadoEn = reloj.t; a.avisos = true; guarda("Member", k, "{\"MemberKey\":\"" + k + "\",\"MemberFullName\":\"" + nombre + "\",\"MemberStatus\":\"Active\"}"); return asesores.save(a); }
    void guarda(String tipo, String k, String datos) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos, visto_en = excluded.visto_en", tipo, k, datos, ts(reloj.t), ts(reloj.t)); jdbc.update("insert into espejo21_estado(tipo, intento_en, bien_en, fallas_seguidas) values ('Lead', ?, ?, 0) on conflict (tipo) do update set bien_en = excluded.bien_en", ts(reloj.t), ts(reloj.t)); }
    final Map<String, Instant> llego = new HashMap<>();
    void lead(String k, String de, String quien, String medio) { guarda("Lead", k, "{\"LeadKey\":\"" + k + "\",\"FirstName\":\"Cliente\",\"Phones\":[" + (quien.contains("@") ? "" : "{\"number\":\"" + quien + "\"}") + "],\"Emails\":[" + (quien.contains("@") ? "{\"address\":\"" + quien + "\"}" : "") + "],\"Stage\":\"Nuevo\",\"AssignedMemberKey\":" + (de == null ? "null" : "\"" + de + "\"") + ",\"ContactMedium\":\"" + medio + "\",\"OriginalEntryTimestamp\":\"" + llego.computeIfAbsent(k, x -> reloj.t) + "\"}"); }
    void escribe(String cuenta, String id, String quien, String... ms) { conv.put(cuenta, List.of("{\"id\":\"" + id + "\",\"participantId\":\"" + quien + "\",\"participantName\":\"Cliente IG\",\"updatedAt\":\"" + reloj.t + "\"}")); msj.computeIfAbsent(id, x -> new ArrayList<>()).addAll(List.of(ms)); }
    int serie; String m(String dir, String via, String texto) { return "{\"id\":\"m" + ++serie + "\",\"direction\":\"" + dir + "\",\"sentVia\":" + (via == null ? "null" : "\"" + via + "\"") + ",\"message\":\"" + texto + "\",\"sentAt\":\"" + reloj.t + "\"}"; }
    Map<String, Object> caso(String k) { supervision.revisar(); return jdbc.queryForMap("select * from asignacion where lead_key = ?", k); }
    long vencidos() { return jdbc.queryForObject("select count(*) from canal_vencido", Long.class); }

    @Test void instagramYMessengerSeRepartenConLasMismasReglas() {
        escribe("ig", "c1", IG, m("incoming", null, "Hola, me interesa la 700001")); escribe("fb", "c2", FB, m("incoming", null, "Hola")); lead("ig1", "m1", IG, "Instagram"); lead("fb1", "m3", FB, "Messenger"); canales.vuelta();
        assertThat(caso("ig1")).as("la captó Beto").containsEntry("toca_key", "m2").containsEntry("regla", "CAPTADOR"); assertThat(caso("fb1")).containsEntry("regla", "GUARDIA"); assertThat(jdbc.queryForList("select lead_key from canal_conversacion order by 1", String.class)).containsExactly("fb1", "ig1");
        assertThat(jdbc.queryForList("select cuenta from canal_lectura order by 1", String.class)).as("solo las del mismo perfil").containsExactly("fb", "formularios", "ig"); verify(z, never()).cambios(eq("ajena"), any(), any()); verify(z, never()).texto(any(), any(), any(), any());
    }
    @Test void unFormularioSeUnePorSuTelefonoOSuCorreoNuncaPorNombre() {
        formas.add("{\"leadgenId\":\"9\",\"formName\":\"Casa 700001\",\"publisherPlatform\":\"facebook\",\"createdTime\":\"" + reloj.t + "\",\"fields\":{\"full_name\":\"Cliente\",\"email\":\"Uno@Correo.test\"}}"); lead("f1", "m1", "uno@correo.test", "Formulario Facebook"); lead("f2", "m1", "7771234567", "Formulario Facebook"); canales.vuelta(); canales.vuelta();
        assertThat(caso("f1")).containsEntry("toca_key", "m2"); assertThat(caso("f2")).as("se llama igual, pero es otro").doesNotContainEntry("toca_key", "m2"); assertThat(jdbc.queryForObject("select count(*) from zernio_evento where id = 'lead:9'", Integer.class)).isEqualTo(1);
    }
    @Test void quienYaTeniaAsesorLoConservaAunqueVuelvaPorOtroCanal() {
        jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en, visto_desde) values ('Client', 'c', ?::jsonb, '2026-11-01T10:00:00Z', now(), '2026-11-02T00:00:00Z')", "{\"ClientKey\":\"c\",\"PrimaryMemberKey\":\"m1\",\"Phones\":[{\"number\":\"" + IG + "\"}],\"OriginalEntryTimestamp\":\"2026-06-01T10:00:00Z\"}");
        lead("otra", "m2", IG, "Instagram"); assertThat(caso("otra")).containsEntry("toca_key", "m1").containsEntry("regla", "SU_ASESOR");
    }
    @Test void soloUnaPersonaCuentaComoAtencion() {
        Instant t = reloj.t; for (Object[] x : new Object[][] {{"human", 5, "PERSONA"}, {"api", 60, "PERSONA"}, {"api", 3, "DUDA"}, {"comment_automation", 60, "SISTEMA"}, {"workflow", 60, "SISTEMA"}, {null, 60, "DUDA"}})
            assertThat((String) ReflectionTestUtils.invokeMethod(Canales.class, "autor", json.readTree(m("outgoing", (String) x[0], "Con gusto")), t, t.plusSeconds((Integer) x[1]))).as(x[0] + " a los " + x[1]).isEqualTo(x[2]);
    }
    @Test void sinRespuestaSeVenceUnaVezYQuienContestaSeRespeta() {
        escribe("ig", "c1", IG, m("incoming", null, "Hola")); lead("ig1", "m3", IG, "Instagram"); canales.vuelta(); caso("ig1"); pasan(3); canales.vuelta(); assertThat(vencidos()).isZero(); pasan(120); canales.vuelta(); canales.vuelta(); assertThat(vencidos()).isEqualTo(1);
        assertThat(alertas.findAll()).filteredOn(a -> a.tipo.equals("CANAL_SIN_ATENDER")).singleElement().satisfies(a -> assertThat(a.texto).contains("Caro Tres", "Instagram", "Ana Uno")); assertThat(faltas.count()).as("no son faltas").isZero(); verify(destino, never()).reasignar(any(), any(), any());
        escribe("fb", "c2", FB, m("incoming", null, "Hola")); lead("fb1", "m3", FB, "Messenger"); canales.vuelta(); caso("fb1"); pasan(2); escribe("fb", "c2", FB, m("outgoing", "api", "Buenas tardes, soy Caro")); pasan(150); canales.vuelta(); assertThat(vencidos()).as("Caro sí contestó").isEqualTo(1);
    }
    @Test void laFichaVaUnaVezAlAsesorQueMuestra21OnlineYSoloAEl() {
        escribe("ig", "c1", IG, m("incoming", null, "Me interesa la 700001")); lead("ig1", "m2", IG, "Instagram"); canales.vuelta(); caso("ig1"); doReturn("5217770000088").when(wa).numero(); doReturn(true).when(wa).aprobada(any()); pasan(5); avisos.vuelta(); avisos.vuelta(); envia();
        assertThat(enviados).singleElement().satisfies(s -> { assertThat(s.telefono).isEqualTo("527770000002"); assertThat(s.cuerpo).contains("Beto", "Instagram", "700001", "No ha dejado teléfono ni correo", "Bandeja Omnicanal"); });
        lead("ig1", "m1", IG, "Instagram"); caso("ig1"); avisos.vuelta(); envia(); assertThat(enviados).as("cambió de manos").hasSize(2).last().satisfies(s -> assertThat(s.telefono).isEqualTo("527770000001"));
    }
    @Test void siCambiaDeAsesorAntesDeSalirLaFichaNoSale() {
        lead("ig1", "m2", IG, "Instagram"); caso("ig1"); doReturn("5217770000088").when(wa).numero(); doReturn(true).when(wa).aprobada(any()); pasan(5); avisos.vuelta(); assertThat(salidas.count()).isEqualTo(1); lead("ig1", "m1", IG, "Instagram"); envia(); assertThat(enviados).isEmpty();
    }
    @Test void elPanelDiceQuePasoEnCadaCanal() { escribe("ig", "c1", IG, m("incoming", null, "Hola")); lead("ig1", "m3", IG, "Instagram"); canales.vuelta(); caso("ig1"); assertThat(ReflectionTestUtils.<Map<String, Object>>invokeMethod(canales, "ver", 30).toString()).contains("Instagram", "conversacion=1", "CLIENTE"); }
    /** Así llegan los reales: sin teléfono ni identificador. */
    void sinDatos(String k, String nombre, String medio) { guarda("Lead", k, "{\"LeadKey\":\"" + k + "\",\"FirstName\":\"" + nombre + "\",\"Stage\":\"Nuevo\",\"AssignedMemberKey\":\"m3\",\"ContactMedium\":\"" + medio + "\",\"OriginalEntryTimestamp\":\"" + reloj.t + "\"}"); }
    @Test void sinIdentificadorSoloSeUneSiCoincidenRedNombreYHoraYNoHayOtro() {
        escribe("ig", "c1", IG, m("incoming", null, "Hola")); sinDatos("otra-red", "Cliente  IG", "Facebook Messenger"); sinDatos("otro", "Cliente", "Instagram"); canales.vuelta(); assertThat(jdbc.queryForObject("select lead_key from canal_conversacion", String.class)).isNull();
        sinDatos("a", "cliente ig", "Instagram"); sinDatos("b", "Cliente IG", "Instagram"); canales.vuelta(); assertThat(jdbc.queryForObject("select lead_key from canal_conversacion", String.class)).as("dos posibles").isNull();
        jdbc.update("update espejo21 set retirado_en = now() where llave = 'b'"); canales.vuelta(); assertThat(jdbc.queryForObject("select lead_key from canal_conversacion", String.class)).isEqualTo("a");
    }
    @Test void siEscribioAOtraHoraNoSeUne() { escribe("ig", "c1", IG, m("incoming", null, "Hola")); canales.vuelta(); pasan(60); sinDatos("tarde", "Cliente IG", "Instagram"); canales.vuelta(); assertThat(jdbc.queryForObject("select lead_key from canal_conversacion", String.class)).isNull(); }
    @SuppressWarnings("unchecked") @Test void loDeWhatsappSeCuentaDondeEsta() throws Exception {
        lead("w1", "m3", "7770009991", "WhatsApp"); caso("w1"); Long id = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, simulado, desde, creado_en) values ('w1', '527770009991', false, ?, ?) returning id", Long.class, ts(reloj.t), ts(reloj.t));
        try { jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, 'p', 'PERSONA', 'Buenas', ?)", id, ts(reloj.t.plusSeconds(60)));
            assertThat((List<Map<String, Object>>) ((Map<String, Object>) ReflectionTestUtils.invokeMethod(canales, "ver", 7)).get("llegaron")).singleElement().satisfies(x -> assertThat(x).containsEntry("conversacion", 1L).containsEntry("atendidos", 1L).containsEntry("fichas", 0L));
        } finally { jdbc.execute("truncate piloto_caso restart identity cascade"); }
    }
    @Test void unaConversacionQueNoSePuedeLeerNoDetieneALasDemas() {
        escribe("ig", "c1", IG, m("incoming", null, "Hola")); lead("ig1", "m3", IG, "Instagram"); canales.vuelta(); caso("ig1");
        doThrow(new Zernio.Error("No existe", 404, false)).when(z).mensajes(eq("rota"), any()); conv.put("ig", List.of("{\"id\":\"rota\",\"participantId\":\"999\",\"participantName\":\"Otra\",\"updatedAt\":\"1\"}"));
        pasan(120); canales.vuelta(); assertThat(jdbc.queryForObject("select error from canal_lectura where cuenta = 'ig'", String.class)).isNull(); assertThat(vencidos()).as("el plazo del otro cliente sigue corriendo").isEqualTo(1);
    }
}
