package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import org.springframework.test.util.ReflectionTestUtils;
import com.jlprime.api.piloto.Destino21;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Los 14 días de observación, con personas ficticias. La ejecución está permitida en el servidor a propósito: así se prueba que la campaña la bloquea. */
@TestPropertySource(properties = "jlprime.asignacion.ejecucion=true")
class SupervisionTest extends Base {
    @Autowired Supervision supervision; @Autowired Campana campana; @Autowired Control control; @Autowired Ejecutor ejecutor; @MockitoBean Destino21 destino; @MockitoSpyBean Lat21 lat; Asesor ana, beto, caro; Usuario jefa;
    @BeforeEach void arma() {
        jdbc.execute("truncate espejo21, espejo21_cambio, asignacion, zernio_evento, entrada21, asignacion_cambio, c21_consumo, asesor_reparto restart identity cascade"); jdbc.update("update asignacion_control set valor = case clave when 'sombra_desde' then '-' when 'caducidad_minutos' then '120' when 'api_mes' then '100000' when 'modo' then 'DESACTIVADO' when 'autorizacion' then '-' when 'operaciones' then '-' else 'no' end"); jdbc.update("update ajuste set valor = '-' where clave = 'whatsapp_institucional'");
        ana = persona("m1", "Ana Uno", "7770000001"); beto = persona("m2", "Beto Dos", "7770000002"); caro = persona("m3", "Caro Tres", "7770000003"); for (int i = 0; i < 16; i++) guardia(caro, LocalDate.parse("2026-12-16").plusDays(i).toString()); propiedad("700001--656", beto); when(destino.falta()).thenReturn(null);
        jefa = usuario("DIRECCION"); leyo(); reset(lat);
    }
    Usuario usuario(String rol) { Usuario u = new Usuario(); u.id = 9L; u.rol = rol; u.nombre = "Persona de prueba"; u.correo = "p@prueba.test"; return u; }
    RequestPostProcessor como(Usuario u) { return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + u.rol)))); }
    Asesor persona(String k, String nombre, String tel) { Asesor a = asesor(nombre, tel); a.externoId = k; guarda("Member", k, "{\"MemberKey\":\"" + k + "\",\"MemberFullName\":\"" + nombre + "\",\"MemberStatus\":\"Active\"}"); return asesores.save(a); }
    void guarda(String tipo, String k, String datos) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos, modificado = excluded.modificado, visto_en = excluded.visto_en", tipo, k, datos, Timestamp.from(reloj.t), Timestamp.from(reloj.t)); }
    void leyo() { jdbc.update("insert into espejo21_estado(tipo, intento_en, bien_en, fallas_seguidas) values ('Lead', ?, ?, 0) on conflict (tipo) do update set bien_en = excluded.bien_en", Timestamp.from(reloj.t), Timestamp.from(reloj.t)); }
    static String j(String s) { return s == null ? "null" : "\"" + s + "\""; }
    int serie = 1000; Map<String, Instant> llego = new HashMap<>(); Map<String, String> tel = new HashMap<>();
    /** La primera vez llega ahora; después solo cambia. */
    void lead(String k, String de, String casa, String medio) { lead(k, de, casa, medio, tel.computeIfAbsent(k, x -> "777111" + ++serie), "Nuevo"); }
    void lead(String k, String de, String casa, String medio, String t, String etapa) { guarda("Lead", k, "{\"LeadKey\":\"" + k + "\",\"FirstName\":\"Cliente\",\"Phones\":[{\"number\":\"" + t + "\"}],\"Stage\":\"" + etapa + "\",\"AssignedMemberKey\":" + j(de) + ",\"InterestListingKey\":" + j(casa) + ",\"ContactMedium\":" + j(medio) + ",\"OriginalEntryTimestamp\":\"" + llego.computeIfAbsent(k, x -> reloj.t) + "\"}"); }
    void cliente(String k, String de, String t) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en, visto_desde) values ('Client', ?, ?::jsonb, '2026-11-01T10:00:00Z', now(), '2026-11-02T00:00:00Z')", k, "{\"ClientKey\":\"" + k + "\",\"PrimaryMemberKey\":" + j(de) + ",\"Phones\":[{\"number\":\"" + t + "\"}],\"OriginalEntryTimestamp\":\"2026-06-01T10:00:00Z\"}"); }
    @AfterEach void apaga() { jdbc.update("update asignacion_control set valor = case clave when 'sombra_desde' then '-' when 'caducidad_minutos' then '120' when 'api_mes' then '100000' when 'modo' then 'DESACTIVADO' when 'autorizacion' then '-' when 'operaciones' then '-' else 'no' end"); jdbc.update("update ajuste set valor = '-' where clave = 'whatsapp_institucional'"); }
    void arranca() { control.cambiar("reparto_nuevo", "si", "prueba", "Dirección"); control.cambiar("sombra", "si", "prueba", "Dirección"); campana.iniciar(reloj.t, "Reparto nativo de prueba", jefa); pasan(1); }
    Map<String, Object> caso(String k) { supervision.revisar(); return jdbc.queryForMap("select *, array_to_string(motivos, ',') son from asignacion where lead_key = ?", k); }
    String cat(String k) { return (String) caso(k).get("categoria"); }
    @SuppressWarnings("unchecked") Map<String, Object> resumen() { pasan(1); return (Map<String, Object>) ((Map<String, Object>) campana.ver().get("informe")).get("resumen"); }
    long n(String k) { return ((Number) resumen().get(k)).longValue(); }
    void dias(int n) { for (int i = 0; i < n * 48; i++) { pasan(30); leyo(); supervision.revisar(); campana.vuelta(); } }

    // ---- En qué queda cada prospecto
    @Test void captadoraClienteYGuardia() {
        arranca(); lead("cap", "m2", "700001", "WhatsApp"); assertThat(cat("cap")).isEqualTo("CAPTADORA");
        cliente("c1", "m1", "7779990001"); lead("suyo", "m1", "700001", "WhatsApp", "7779990001", "Nuevo"); assertThat(caso("suyo")).as("conserva a su asesora aunque la propiedad la captó otra").containsEntry("categoria", "CLIENTE_CONSERVADO").containsEntry("toca_key", "m1");
        cliente("c2", "m1", "7779990002"); lead("suyo2", "m1", null, "WhatsApp", "7779990002", "Nuevo"); assertThat(cat("suyo2")).as("ya era cliente: no hace falta saber qué pidió").isEqualTo("CLIENTE_CONSERVADO");
        lead("g", "m3", null, "WhatsApp"); assertThat(caso("g")).as("quizá pidió una y no se ve").containsEntry("categoria", "PROPIEDAD_NO_IDENTIFICADA").containsEntry("acerto", null).satisfies(m -> assertThat((String) m.get("son")).contains("COINCIDE_CON_LO_QUE_SE_SABE", "PREVENIBLE_MARKETING"));
        assertThat(List.of(n("total"), n("correctas"), n("captadora"), n("conservados"), n("no_determinados"), n("con_propiedad"))).containsExactly(4L, 3L, 1L, 2L, 1L, 2L);
    }
    @Test void incorrectaSoloCuandoSePrueba() {
        arranca(); lead("mal", "m1", "700001", "WhatsApp"); assertThat(caso("mal")).containsEntry("categoria", "INCORRECTA").containsEntry("toca_key", "m2").satisfies(m -> assertThat((String) m.get("son")).contains("AUTOMATIZABLE").doesNotContain("PREVENIBLE"));
        lead("duda", "m1", null, "WhatsApp"); assertThat(cat("duda")).as("no es la guardia de Salvia, pero la de 21Online puede ser otra").isEqualTo("POSIBLE_INCORRECTA"); assertThat(n("incorrectas")).isEqualTo(1);
        lead("mal", "m2", "700001", "WhatsApp"); assertThat(caso("mal")).as("corregirlo no borra cómo llegó").containsEntry("categoria", "INCORRECTA").containsEntry("inicial_key", "m1").containsEntry("estado", "RESPONSABLE_CONFIRMADO").satisfies(m -> assertThat((String) m.get("son")).contains("CAMBIO_DE_RESPONSABLE").doesNotContain("AUTOMATIZABLE")); assertThat(resumen().get("minutos_resolucion")).isNotNull();
    }
    @Test void captadoraInactivaOSinCaptadoraVaALaGuardia() {
        arranca(); jdbc.update("update espejo21 set datos = jsonb_set(datos, '{MemberStatus}', '\"Inactive\"') where llave = 'm2'"); lead("l1", "m3", "700001", "WhatsApp"); assertThat(cat("l1")).isEqualTo("GUARDIA");
        propiedad("700002--656", null); lead("l2", "m3", "700002", "WhatsApp"); assertThat(cat("l2")).isEqualTo("CAPTADORA_NO_IDENTIFICADA"); lead("l3", "m3", "799999", "WhatsApp"); assertThat(cat("l3")).isEqualTo("CAPTADORA_NO_IDENTIFICADA");
    }
    @Test void sinResponsableSeEsperaAntesDeDecirlo() {
        arranca(); lead("l1", null, null, "WhatsApp"); assertThat(caso("l1")).containsEntry("categoria", "PENDIENTE").containsEntry("acerto", null); pasan(130); assertThat(cat("l1")).as("no se ha vuelto a leer 21Online").isEqualTo("SINCRONIZACION"); leyo(); assertThat(caso("l1")).containsEntry("categoria", "SIN_RESPONSABLE").satisfies(m -> assertThat((String) m.get("porque")).contains("chatbot"));
        lead("l1", "m3", null, "WhatsApp"); assertThat(caso("l1")).as("el chatbot la entregó").containsEntry("inicial_key", "m3").containsEntry("categoria", "PROPIEDAD_NO_IDENTIFICADA").satisfies(m -> assertThat((String) m.get("son")).doesNotContain("CAMBIO_DE_RESPONSABLE"));
    }
    @Test void laPropiedadLlegaDespuesYRedesNoLaReconocen() {
        arranca(); lead("l1", "m3", null, "WhatsApp"); caso("l1"); lead("l1", "m3", "700001", "WhatsApp"); assertThat(caso("l1")).containsEntry("categoria", "INCORRECTA").satisfies(m -> assertThat((String) m.get("son")).contains("PROPIEDAD_DESPUES", "PREVENIBLE_MARKETING"));
        for (String red : List.of("Facebook Messenger", "Instagram")) { lead(red, "m3", null, red); assertThat((String) caso(red).get("son")).contains("CANAL_SIN_RECONOCIMIENTO").doesNotContain("PREVENIBLE"); }
    }
    @Test void sinCalendarioNiAsesoraConocidaNoSeAfirmaNada() {
        arranca(); jdbc.update("delete from guardia"); lead("l1", "m3", null, "WhatsApp"); assertThat(cat("l1")).isEqualTo("GUARDIA_NO_VERIFICABLE"); lead("l2", "mX", "700001", "WhatsApp"); assertThat(cat("l2")).isEqualTo("ASESORA_NO_IDENTIFICADA");
    }
    @Test void repetidosCerradosYRelacionVencida() {
        arranca(); lead("l1", "m2", "700001", "WhatsApp", "7779990003", "Nuevo"); lead("l2", "m2", "700001", "Portal X", "7779990003", "Nuevo"); assertThat((String) caso("l2").get("son")).contains("POSIBLE_DUPLICADO"); assertThat(n("total")).as("son dos registros: no se juntan").isEqualTo(2);
        lead("l3", "m2", "700001", "WhatsApp", "7779990004", "Cerrado Perdido"); lead("l4", "m2", "700001", "WhatsApp", "7779990004", "Nuevo"); assertThat((String) caso("l4").get("son")).doesNotContain("POSIBLE_DUPLICADO");
        cliente("viejo", "m1", "7779990005"); jdbc.update("update espejo21 set modificado = '2025-02-01T00:00:00Z', datos = jsonb_set(datos, '{OriginalEntryTimestamp}', '\"2025-01-01T00:00:00Z\"') where llave = 'viejo'"); lead("l5", "m1", "700001", "WhatsApp", "7779990005", "Nuevo"); assertThat(cat("l5")).as("21Online respeta a la anterior; JL Prime ya no: lo decide Dirección").isEqualTo("EXCEPCION_COMERCIAL");
    }

    // ---- La campaña
    @Test void soloEmpiezaSiTodoEstaListoYSoloUna() {
        assertThatThrownBy(() -> campana.iniciar(reloj.t, "x", jefa)).hasMessageContaining("Comparar"); control.cambiar("sombra", "si", "p", "D"); assertThatThrownBy(() -> campana.iniciar(reloj.t, "x", jefa)).hasMessageContaining("reparto nuevo"); control.cambiar("reparto_nuevo", "si", "p", "D"); pasan(60);
        assertThatThrownBy(() -> campana.iniciar(reloj.t, "x", jefa)).hasMessageContaining("lectura reciente"); leyo(); campana.iniciar(reloj.t, "x", jefa); assertThatThrownBy(() -> campana.iniciar(reloj.t, "x", jefa)).hasMessageContaining("en curso"); assertThat(jdbc.queryForObject("select extract(epoch from fin - inicio) / 86400 from supervision_campana", Integer.class)).isEqualTo(14);
    }
    @Test void losCuatroInformesSalenUnaVezYSeQuedan() {
        arranca(); lead("l1", "m2", "700001", "WhatsApp"); dias(1); campana.vuelta(); assertThat(cortes()).containsExactly("H24"); dias(2); assertThat(cortes()).containsExactly("D3", "H24"); dias(4); lead("l2", "m1", "700001", "WhatsApp"); dias(7);
        assertThat(cortes()).containsExactly("D14", "D3", "D7", "H24"); assertThat(jdbc.queryForObject("select estado from supervision_campana", String.class)).isEqualTo("TERMINADA"); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo like 'SUPERVISION_%'", Integer.class)).isEqualTo(4);
        assertThat(((Map<?, ?>) campana.corte("H24").get("resumen")).get("total")).isEqualTo(1); Map<?, ?> fin = campana.corte("D14"); assertThat(((Map<?, ?>) fin.get("resumen")).get("total")).isEqualTo(2); assertThat(((Map<?, ?>) fin.get("recomendacion")).get("opcion")).as("dos prospectos no alcanzan para decidir").isEqualTo("F"); assertThat(fin.toString()).doesNotContain("Ana Uno", "Beto Dos", "Cliente", "7779", "777111");
        pasan(600); lead("tarde", "m2", "700001", "WhatsApp"); dias(1); assertThat(n("total")).as("lo que llega después ya no cuenta").isEqualTo(2);
    }
    List<String> cortes() { return jdbc.queryForList("select corte from supervision_corte order by corte", String.class); }
    @Test void reiniciarNoLaReiniciaYLosRatosSinDatosSeAnotan() {
        arranca(); campana.vuelta(); Object inicio = jdbc.queryForObject("select inicio from supervision_campana", Timestamp.class); pasan(180); leyo(); campana.vuelta(); assertThat(huecos()).as("Salvia estuvo apagada tres horas").containsExactly("Salvia no estaba funcionando"); campana.vuelta(); assertThat(huecos()).hasSize(1); assertThat(jdbc.queryForObject("select inicio from supervision_campana", Timestamp.class)).isEqualTo(inicio);
        for (int i = 0; i < 6; i++) { pasan(10); campana.vuelta(); } assertThat(huecos()).hasSize(2).contains("No se pudo leer 21Online"); leyo(); campana.vuelta(); assertThat(jdbc.queryForObject("select count(*) from supervision_hueco where hasta is null", Integer.class)).isZero(); for (int i = 0; i < 144; i++) { pasan(10); leyo(); campana.vuelta(); } assertThat((Long) ((Map<?, ?>) campana.ver().get("informe")).get("cobertura")).as("faltaron 4 horas de 28").isBetween(84L, 88L);
    }
    @Test void sinProspectosNoInventaPorcentajes() {
        arranca(); assertThat(n("total")).isZero(); assertThat((List<?>) ((Map<?, ?>) campana.ver().get("informe")).get("indicadores")).anySatisfy(x -> assertThat(((Map<?, ?>) x).get("de")).isEqualTo(0L));
    }
    @Test void avisaDelCupoYCambiaDeMes() {
        a("2026-12-31T10:00"); leyo(); arranca(); jdbc.update("insert into c21_consumo values ('2026-12-30', 81000)"); campana.vuelta(); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'API_21_CUPO'", Integer.class)).isEqualTo(1); assertThat(control.leidoEsteMes()).isEqualTo(81000); a("2027-01-02T10:00"); assertThat(control.leidoEsteMes()).isZero();
    }

    // ---- Nada sale de Salvia
    @Test void duranteLaCampanaNoSeEscribeNadaAfuera() throws Exception {
        control.cambiar("fuente_leads", "si", "prueba", "D"); arranca(); assertThat(control.ejecuta()).isFalse(); assertThat(control.activo("fuente_leads")).as("encendida desde antes y aun así no corre").isFalse();
        lead("mal", "m1", "700001", "WhatsApp"); long id = ((Number) caso("mal").get("id")).longValue(); String antes = espejo(); for (int i = 0; i < 5; i++) { supervision.vuelta(); campana.vuelta(); pasan(2); } assertThatThrownBy(() -> ejecutor.ordenar(id, "Dirección"));
        web.perform(post("/api/v1/asignaciones/" + id + "/asignar").with(como(jefa)).with(csrf())).andExpect(status().is4xxClientError());
        for (String q : List.of("REVISADA", "CORRECTA", "INCIDENCIA", "FALTAN_DATOS", "FALSO_POSITIVO", "RESUELTA")) revisa(jefa, id, q, null).andExpect(status().isOk()); web.perform(post("/api/v1/asignaciones/" + id + "/reevaluar").with(como(jefa)).with(csrf())).andExpect(status().isOk());
        verify(destino, atLeast(0)).falta(); verifyNoMoreInteractions(destino); assertThat(mockingDetails(lat).getInvocations()).as("ni una consulta de más a 21Online").allSatisfy(x -> assertThat(x.getMethod().getName()).isEqualTo("configurada"));
        assertThat(espejo()).isEqualTo(antes); assertThat(jdbc.queryForObject("select count(*) from entrada21", Integer.class)).isZero(); assertThat(enviados).isEmpty(); assertThat(jdbc.queryForObject("select count(*) from salida", Integer.class)).isZero();
    }
    String espejo() { return jdbc.queryForObject("select md5(string_agg(llave || datos::text, '' order by tipo, llave)) from espejo21", String.class); }
    List<String> huecos() { return jdbc.queryForList("select motivo from supervision_hueco order by id", String.class); }
    org.springframework.test.web.servlet.ResultActions revisa(Usuario u, long id, String que, String nota) throws Exception { return web.perform(post("/api/v1/asignaciones/" + id + "/revision").with(como(u)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"que\":\"" + que + "\",\"nota\":" + j(nota) + "}")); }

    // ---- Lo que concluye una persona y quién puede verlo
    @Test void laRevisionNoTocaLoQueDijoSalviaYMideCuantoAcierta() throws Exception {
        arranca(); lead("mal", "m1", "700001", "WhatsApp"); long id = ((Number) caso("mal").get("id")).longValue(); revisa(jefa, id, "EXCEPCION", null).andExpect(status().isBadRequest()); revisa(jefa, id, "INCIDENCIA", null).andExpect(status().isOk()); revisa(jefa, id, "FALSO_POSITIVO", "Acuerdo entre las dos").andExpect(status().isOk()); assertThat(cat("mal")).isEqualTo("INCORRECTA"); pasan(1);
        assertThat(campana.ver().get("precision")).isEqualTo(Map.of("revisados", 1L, "confirmadas", 0L, "falsos", 1L, "no_vistas", 0L, "excepciones", 0L)); web.perform(get("/api/v1/asignaciones/" + id).with(como(jefa))).andExpect(status().isOk()).andExpect(jsonPath("$.revisiones.length()").value(2)).andExpect(jsonPath("$.motivos").value(org.hamcrest.Matchers.containsString("AUTOMATIZABLE"))).andExpect(jsonPath("$.lead_key").value("mal"));
    }
    @Test void cadaRolSoloLoSuyo() throws Exception {
        arranca(); for (String rol : List.of("ADMIN", "DIRECCION", "OFICINA")) web.perform(get("/api/v1/asignaciones/supervision").with(como(usuario(rol)))).andExpect(status().isOk()).andExpect(jsonPath("$.ejecucion").value(false));
        for (String rol : List.of("ASESOR", "CONSULTA", "MARKETING")) for (String r : List.of("supervision", "supervision/informes/H24", "1")) web.perform(get("/api/v1/asignaciones/" + r).with(como(usuario(rol)))).andExpect(status().isForbidden()); Usuario demo = usuario("DIRECCION"); demo.prueba = true; web.perform(get("/api/v1/asignaciones/supervision").with(como(demo))).andExpect(status().isForbidden()); web.perform(get("/api/v1/asignaciones/supervision")).andExpect(status().isUnauthorized());
        web.perform(post("/api/v1/asignaciones/supervision/iniciar").with(como(usuario("OFICINA"))).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"configuradaEn\":\"2026-12-16T16:00:00Z\",\"configuracion\":\"x\"}")).andExpect(status().isForbidden());
    }
    @Test void marketingSoloVePropiedadesYSusEnlaces() throws Exception {
        guarda("Office", "o1", "{\"OfficeKey\":\"o1\"}"); guarda("Property", "700001", "{\"ListingKey\":\"700001\",\"StandardStatus\":\"Active\",\"ListOfficeKey\":\"o1\"}"); propiedad("700003--656", ana); guarda("Property", "700003", "{\"ListingKey\":\"700003\",\"StandardStatus\":\"Pending\",\"ListOfficeKey\":\"o1\"}"); jdbc.update("update propiedad set estado = 'ACTIVA'"); Usuario m = usuario("MARKETING"); jdbc.update("insert into propiedad_clave(clave, propiedad_id, de, verificada_en) select 'gi-1889365', id, '21ONLINE', now() from propiedad where clave like '700001%' union all select 'gi-1889366', id, 'ANUNCIO', null from propiedad where clave like '700003%'");
        web.perform(get("/api/v1/propiedades").with(como(m))).andExpect(status().isOk()).andExpect(jsonPath("$[0].clave21").value("700001")).andExpect(jsonPath("$[0].claveGi").value("GI-1889365")).andExpect(jsonPath("$[0].giSinVerificar").doesNotExist()).andExpect(jsonPath("$[1].claveGi").doesNotExist()).andExpect(jsonPath("$[1].giSinVerificar").value("GI-1889366")).andExpect(jsonPath("$[0].captador").value("Beto Dos")).andExpect(jsonPath("$[1].clave21").doesNotExist());
        web.perform(get("/api/v1/propiedades/whatsapp").with(como(m))).andExpect(status().isOk()).andExpect(jsonPath("$.numero").doesNotExist()); for (String malo : List.of("7770000000", "5217770000000", "hola")) web.perform(put("/api/v1/ajustes/whatsapp_institucional").with(como(jefa)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"valor\":\"" + malo + "\"}")).andExpect(status().isBadRequest());
        web.perform(put("/api/v1/ajustes/whatsapp_institucional").with(como(jefa)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"valor\":\"527770000000\"}")).andExpect(status().isOk()); web.perform(get("/api/v1/propiedades/whatsapp").with(como(m))).andExpect(jsonPath("$.numero").value("527770000000"));
        for (String r : List.of("leads", "leads?todos=true", "tablero", "asesores", "citas?desde=2026-12-16&hasta=2026-12-17", "guardias?desde=2026-12-16&hasta=2026-12-17", "ajustes", "usuarios", "propiedades/1/coincidencias", "calidad", "televisiones")) web.perform(get("/api/v1/" + r).with(como(m))).andExpect(status().isForbidden()); web.perform(put("/api/v1/propiedades").with(como(m)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    }
    @Test void comparaAsesorasPropiedadesYGuardias() {
        guarda("Member", "m9", "{\"MemberKey\":\"m9\",\"MemberFullName\":\"Nueva Nueve\",\"MemberStatus\":\"Active\"}"); guarda("Property", "700005", "{\"ListingKey\":\"700005\",\"StandardStatus\":\"Active\"}"); jdbc.update("delete from guardia where fecha > '2026-12-20'");
        assertThat(((List<?>) campana.ver().get("comparacion")).toString()).contains("SIN_FICHA", "Nueva Nueve", "SIN_CAPTADORA", "700005", "DIAS_SIN_GUARDIA", "21/12", "SIN_EQUIPO");
    }

    // ---- El robot, con un 21Online de mentira. Prueba cuándo puede actuar; no prueba que 21Online lo permita ni que funcione allá
    @Autowired Robot robot;
    /** 21Online de mentira: recuerda quién tiene cada prospecto. */
    final Map<String, Long> tiene = Collections.synchronizedMap(new HashMap<>());
    void conecta() {
        doAnswer(i -> tiene.entrySet().stream().map(x -> new Destino21.Expediente(x.getKey(), null, x.getValue(), null, false, List.of())).toList()).when(destino).buscar(any());
        doAnswer(i -> { tiene.put(i.getArgument(0), ((Asesor) i.getArgument(2)).id); return null; }).when(destino).asignar(any(), any(), any());
    }
    void enciende(Robot.Modo m) { conecta(); control.cambiar("reparto_nuevo", "si", "prueba", "D"); if (control.valor("autorizacion").equals("-")) robot.autorizar("Oficio de prueba", jefa); robot.cambiar(m, "prueba", true, jefa); pasan(1); }
    /** Le tocaba a la captadora (m2) y 21Online se lo dio a otra. */
    void mal(String k) { lead(k, "m1", "700001", "WhatsApp"); tiene.put(k, ana.id); leyo(); supervision.revisar(); }
    String estado(String k) { return jdbc.queryForObject("select estado from asignacion where lead_key = ?", String.class, k); }
    void vueltas(int n) { for (int i = 0; i < n; i++) { robot.vuelta(); pasan(3); } }

    @Test void sinAutorizacionOSinConexionNoSeEnciende() {
        assertThatThrownBy(() -> robot.cambiar(Robot.Modo.AUTOMATICO, "x", true, jefa)).hasMessageContaining("Autorización escrita"); robot.autorizar("Oficio de prueba", jefa);
        when(destino.falta()).thenReturn("no hay conexión"); assertThatThrownBy(() -> robot.cambiar(Robot.Modo.APROBACION, "x", true, jefa)).hasMessageContaining("Conexión"); assertThat(control.valor("modo")).isEqualTo("DESACTIVADO"); assertThat(control.ejecuta()).isFalse();
    }
    @Test void durante14DiasHayQueDecirloYQuedaAnotado() {
        arranca(); robot.autorizar("Oficio de prueba", jefa); assertThatThrownBy(() -> robot.cambiar(Robot.Modo.AUTOMATICO, "x", false, jefa)).hasMessageContaining("14 días"); assertThatThrownBy(() -> robot.cambiar(Robot.Modo.DESACTIVADO, "x", false, jefa)).hasMessageContaining("14 días");
        String antes = control.valor("sombra_desde"); mal("a"); pasan(1); robot.cambiar(Robot.Modo.AUTOMATICO, "Lo pidió Dirección", true, jefa); assertThat(control.valor("sombra_desde")).as("no reinicia lo observado").isEqualTo(antes); assertThat(jdbc.queryForObject("select count(*) from supervision_campana where estado = 'ACTIVA'", Integer.class)).isEqualTo(1);
        pasan(1); mal("b"); pasan(1); List<?> xs = (List<?>) robot.ver().get("periodos"); assertThat(xs.stream().limit(2).map(x -> ((Map<?, ?>) x).get("modo") + " " + ((Map<?, ?>) x).get("incorrectas")).toList()).isEqualTo(List.of("AUTOMATICO 1", "SUPERVISION 1"));
    }
    @Test void enAutomaticoCorrigeUnaVezYSeComprueba() {
        enciende(Robot.Modo.AUTOMATICO); mal("a"); vueltas(4); verify(destino, times(1)).asignar(eq("a"), any(), any()); assertThat(estado("a")).isEqualTo("RESPONSABLE_CONFIRMADO"); assertThat(tiene.get("a")).isEqualTo(beto.id);
        assertThat(jdbc.queryForMap("select inicial_key, ordenada_por, acerto from asignacion where lead_key = 'a'")).as("lo original no se pisa").containsEntry("inicial_key", "m1").containsEntry("ordenada_por", "Robot").containsEntry("acerto", false); assertThat(((Map<?, ?>) robot.ver().get("cuentas")).get("por_robot")).isEqualTo(1L);
    }
    @Test void soloTocaLoInequivoco() throws Exception {
        mal("viejo"); pasan(1); enciende(Robot.Modo.AUTOMATICO);      // de antes de encenderlo
        lead("negocia", "m1", "700001", "WhatsApp", "7772220001", "Negociación"); lead("guardia", "m1", null, "WhatsApp"); lead("dos1", "m1", "700001", "WhatsApp", "7772220002", "Nuevo"); lead("dos2", "m1", "700001", "WhatsApp", "7772220002", "Nuevo"); mal("excepcion"); supervision.evaluar("dos1"); revisa(jefa, jdbc.queryForObject("select id from asignacion where lead_key = 'excepcion'", Long.class), "EXCEPCION", "Acuerdo").andExpect(status().isOk());
        vueltas(3); verify(destino, never()).asignar(any(), any(), any());
        mal("claro"); jdbc.update("update espejo21_estado set bien_en = ?", Timestamp.from(reloj.t.minusSeconds(7200))); vueltas(1); verify(destino, never()).asignar(any(), any(), any()); leyo(); vueltas(1); verify(destino, times(1)).asignar(eq("claro"), any(), any());
    }
    @Test void conAprobacionEsperaAUnaPersona() { enciende(Robot.Modo.APROBACION); mal("a"); vueltas(2); verify(destino, never()).asignar(any(), any(), any()); ejecutor.ordenar(jdbc.queryForObject("select id from asignacion where lead_key = 'a'", Long.class), "Dirección"); vueltas(1); assertThat(estado("a")).isEqualTo("RESPONSABLE_CONFIRMADO"); }
    @Test void simularNoCambiaNada() { enciende(Robot.Modo.SIMULACION); mal("a"); vueltas(3); verify(destino, never()).asignar(any(), any(), any()); assertThat(estado("a")).isEqualTo("EJECUCION_NO_DISPONIBLE"); assertThat(jdbc.queryForObject("select count(*) from asignacion_evento where tipo = 'SIMULACION'", Integer.class)).isEqualTo(1); }
    @Test void pausaParoYSesionCerrada() {
        enciende(Robot.Modo.AUTOMATICO); control.cambiar("pausa", "si", "x", "D"); mal("a"); vueltas(1); verify(destino, never()).asignar(any(), any(), any()); control.cambiar("pausa", "no", "x", "D");
        when(destino.falta()).thenReturn("se cerró la sesión"); vueltas(1); verify(destino, never()).asignar(any(), any(), any()); assertThat(alertas.findAll()).anyMatch(x -> x.tipo.equals("ROBOT_DETENIDO") && x.texto.contains("sesión")); when(destino.falta()).thenReturn(null);
        control.cambiar("emergencia", "si", "x", "D"); supervision.vuelta(); control.cambiar("emergencia", "no", "x", "D"); assertThat(control.valor("modo")).as("quitar el paro no lo vuelve a encender").isEqualTo("SUPERVISION"); vueltas(1); verify(destino, never()).asignar(any(), any(), any());
    }
    @Test void siSeApagaAMediasNoSeQuedaAtorado() {
        enciende(Robot.Modo.AUTOMATICO); mal("a"); mal("b"); jdbc.update("update asignacion set estado = 'PENDIENTE_EJECUCION' where lead_key = 'a'"); jdbc.update("update asignacion set estado = 'VERIFICANDO', ejecuciones = 1 where lead_key = 'b'"); robot.cambiar(Robot.Modo.SUPERVISION, "x", true, jefa); vueltas(1);
        assertThat(estado("a")).isEqualTo("EJECUCION_NO_DISPONIBLE"); assertThat(estado("b")).isEqualTo("REQUIERE_REVISION"); verify(destino, never()).asignar(any(), any(), any());
    }
    @Test void aLaTerceraFallaSePausaSolo() { enciende(Robot.Modo.AUTOMATICO); doNothing().when(destino).asignar(any(), any(), any()); for (String k : List.of("a", "b", "c")) mal(k); vueltas(8); verify(destino, times(3)).asignar(any(), any(), any()); assertThat(control.valor("pausa")).isEqualTo("si"); mal("e"); vueltas(2); verify(destino, never()).asignar(eq("e"), any(), any()); }
    @Test void dosCopiasALaVezNoRepiten() { enciende(Robot.Modo.APROBACION); for (int i = 0; i < 5; i++) { mal("l" + i); ejecutor.ordenar(jdbc.queryForObject("select id from asignacion where lead_key = ?", Long.class, "l" + i), "D"); } IntStream.range(0, 4).parallel().forEach(i -> ejecutor.vuelta()); for (int i = 0; i < 5; i++) verify(destino, times(1)).asignar(eq("l" + i), any(), any()); }
    @Test void cadaRolSuParte() throws Exception {
        web.perform(get("/api/v1/asignaciones/robot").with(como(usuario("OFICINA")))).andExpect(status().isOk()).andExpect(jsonPath("$.modo").value("DESACTIVADO")); web.perform(get("/api/v1/asignaciones/robot").with(como(usuario("ASESOR")))).andExpect(status().isForbidden());
        String modo = "{\"modo\":\"SIMULACION\",\"motivo\":\"x\",\"enterado\":false}", parcial = "{\"documento\":\"Correo\",\"automatiza\":true,\"sesion\":true,\"reasigna\":false}"; web.perform(put("/api/v1/asignaciones/robot/modo").with(como(usuario("OFICINA"))).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(modo)).andExpect(status().isForbidden()); web.perform(put("/api/v1/asignaciones/robot/modo").with(como(jefa)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(modo)).andExpect(status().isOk());
        web.perform(put("/api/v1/asignaciones/robot/autorizacion").with(como(jefa)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(parcial)).andExpect(status().isBadRequest()); assertThat(control.valor("autorizacion")).isEqualTo("-"); assertThatThrownBy(() -> control.cambiar("modo", "AUTOMATICO", "x", "D")).as("por la otra puerta tampoco").isInstanceOf(IllegalArgumentException.class);
    }
    @Test void laAlertaDeGuardiasSeQuitaAlCapturarlas() {
        jdbc.update("delete from guardia"); ReflectionTestUtils.invokeMethod(supervision, "calendario"); assertThat(alertas.findAll()).anyMatch(a -> a.tipo.equals("GUARDIAS_INCOMPLETAS") && !a.resuelta);
        Asesor x = asesor("Zoe Prueba", "7770000099"); for (int i = 0; i < 16; i++) guardia(x, reloj.mx().toLocalDate().plusDays(i).toString()); ReflectionTestUtils.invokeMethod(supervision, "calendario"); assertThat(alertas.findAll()).noneMatch(a -> a.tipo.equals("GUARDIAS_INCOMPLETAS") && !a.resuelta);
    }
}
