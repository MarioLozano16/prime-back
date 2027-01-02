package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.asistente.*;
import com.jlprime.api.bot.OpenAi;
import com.jlprime.api.canal.*;
import com.jlprime.api.modelo.*;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.*;

/** El asistente interno de punta a punta, con envíos e IA simulados. El número del equipo es el 900; el de clientes, el 100. */
@TestPropertySource(properties = {"jlprime.asistente.enabled=true", "jlprime.asistente.envia=true", "jlprime.asistente.pruebas=false", "jlprime.asistente.phone-id=900", "jlprime.asistente.token=falso"})
@SuppressWarnings("unchecked") class AsistenteInternoTest extends Base {
    @Autowired Cola cola; @Autowired ObjectMapper json; @Autowired Repos.Usuarios usuarios; @Autowired Conocimiento conocimiento; @MockitoSpyBean Linea linea;
    record Dicho(String a, String texto) { } final List<Dicho> dichos = Collections.synchronizedList(new ArrayList<>()); final Deque<Supplier<Object>> guion = new ArrayDeque<>(); final List<String> vistos = new ArrayList<>(), ofrecidas = new ArrayList<>(); Usuario admin; int n;
    static final String ANA = "7771110001", OTRO = "7779990009";

    @BeforeEach void preparar() {
        jdbc.execute("truncate asistente_acceso, asistente_entrada, asistente_mensaje, asistente_memoria, asistente_envio, asistente_documento, propiedad_historia, espejo21 restart identity cascade"); dichos.clear(); guion.clear(); vistos.clear(); ofrecidas.clear();
        config("estado", "ACTIVO"); config("envios", "si"); config("presupuesto_dia_usd", "0.50"); config("audios", "no"); config("memoria", "si"); config("herramientas_apagadas", ""); config("limite_dia", "500"); jdbc.update("update ajuste set valor='2' where clave='ia_tope_dia_usd'");
        admin = new Usuario(); admin.correo = "admin@ejemplo.invalid"; admin.nombre = "Admin"; admin.rol = "ADMIN"; admin.clave = "x"; admin = usuarios.save(admin);
        doAnswer(i -> { dichos.add(new Dicho(i.getArgument(0), i.getArgument(1))); return "wamid.i" + dichos.size(); }).when(linea).enviar(any(), any()); doNothing().when(linea).leido(any()); doReturn(true).when(ia).listo();
        doAnswer(i -> { vistos.add(i.getArgument(1) + json.writeValueAsString(i.getArgument(2))); ofrecidas.add(json.writeValueAsString(i.getArgument(3))); assertThat((String) i.getArgument(6)).isEqualTo("interno");
            Object o = guion.isEmpty() ? texto("Claro, con gusto.") : guion.poll().get(); if (o instanceof RuntimeException e) throw e; jdbc.update("insert into consumo(uso, modelo, costo_usd, en) values ('interno', 'qa', 0.001, ?)", java.sql.Timestamp.from(reloj.t)); return new OpenAi.Respuesta(json.valueToTree(o), true, 1000, 100, new BigDecimal("0.001")); }).when(ia).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
    }
    void config(String k, String v) { jdbc.update("update asistente_config set valor = ? where clave = ?", v, k); }
    static Object texto(String t) { return List.of(Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", t)))); }
    Object usa(String h, Map<String, Object> a) { return List.of(Map.of("type", "function_call", "call_id", "c1", "name", h, "arguments", json.writeValueAsString(a))); }
    void ia(Object... xs) { for (Object x : xs) guion.add(() -> x); }
    Long acceso(String tel, String rol, Object... campos) {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("nombre", "Persona " + tel.substring(7), "telefono", tel, "rol", rol, "estado", "ACTIVO", "prueba", false)); for (int i = 0; i < campos.length; i += 2) m.put((String) campos[i], campos[i + 1]);
        return accesos.guardar(null, json.convertValue(m, Acceso.class), admin);
    }
    @Autowired Accesos accesos;
    void manda(String cuerpo) throws Exception { byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8); web.perform(post("/api/v1/webhooks/whatsapp").contentType(MediaType.APPLICATION_JSON).content(b).header("X-Hub-Signature-256", "sha256=" + Webhook.hmac(b, "secreto"))).andExpect(status().isOk()); }
    String evento(String numero, String de, Map<String, Object> m) { Map<String, Object> x = new LinkedHashMap<>(m); x.put("from", "521" + de); x.putIfAbsent("id", "wamid.e" + ++n); return json.writeValueAsString(Map.of("object", "whatsapp_business_account", "entry", List.of(Map.of("changes", List.of(Map.of("field", "messages", "value", Map.of("metadata", Map.of("phone_number_id", numero), "messages", List.of(x)))))))); }
    void escribe(String de, String t) throws Exception { manda(evento("900", de, Map.of("type", "text", "text", Map.of("body", t)))); cola.vuelta(); }
    String ultimo() { return dichos.getLast().texto(); }
    long cuenta(String tabla) { return jdbc.queryForObject("select count(*) from " + tabla, Long.class); }
    String motivo() { return jdbc.queryForObject("select motivo from asistente_entrada order by id desc limit 1", String.class); }
    Propiedad casa(String clave, Asesor cap) { Propiedad p = propiedad(clave, cap); p.fichaUrl = "https://sitio.invalid/" + clave; p.descripcion = "Casa con alberca y jardín."; p.recamaras = 3; return propiedades.save(p); }

    // ---- Las preguntas de Dirección
    @Test void lasPreguntasDeDireccionSeContestanSinIaYElAsesorNoLasVe() throws Exception {
        jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Lead', 'l1', jsonb_build_object('FirstName', 'Persona', 'LastName', 'Sola', 'Stage', 'Nuevo', 'OriginalEntryTimestamp', ?::text), ?)", reloj.t.minusSeconds(7200).toString(), java.sql.Timestamp.from(reloj.t)); acceso(ANA, "DIRECCION");
        for (String[] x : new String[][]{{"¿Qué necesita mi atención hoy?", "Persona Sola"}, {"¿Qué clientes podrían perderse?", "Persona Sola"}, {"¿Qué prospectos siguen sin asesor?", "Persona Sola"}, {"¿Qué problemas hay con las guardias?", "Sin guardia el"}, {"¿Qué clientes necesitan una respuesta urgente?", "Persona Sola"}, {"¿Cómo está funcionando la oficina hoy?", "Oficina, hoy"}}) { int antes = dichos.size(); escribe(ANA, x[0]); assertThat(dichos.stream().skip(antes).map(Dicho::texto).reduce("", String::concat)).as(x[0]).contains(x[1]); }
        verify(ia, never()).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
        acceso("7771110002", "ASESOR"); int antes = dichos.size(); for (String q : List.of("¿Qué necesita mi atención hoy?", "¿Qué clientes podrían perderse?", "¿Qué problemas hay con las guardias?")) escribe("7771110002", q); assertThat(dichos.stream().skip(antes)).noneMatch(d -> d.texto().contains("Persona Sola") || d.texto().contains("Sin guardia"));
    }

    // ---- Aislamiento del flujo de clientes
    @Test void unMensajeInternoNoCreaClienteNiProspectoNiEntraALaBandeja() throws Exception {
        Asesor g = asesor("G1", "7770000001"); guardia(g, "2026-12-16"); casa("631049", g); acceso(ANA, "ASESOR"); escribe(ANA, "Hola, quiero comprar una casa en Burgos de hasta 4 millones"); escribe(OTRO, "Quiero comprar una casa, me urge"); recepcion.vuelta(); motor.vuelta(); envia();
        for (String t : List.of("entrada", "cliente", "lead", "lead_evento", "mensaje", "salida", "turno", "alerta", "falta", "cita")) assertThat(cuenta(t)).as(t).isZero(); assertThat(enviados).isEmpty(); assertThat(asesores.findById(g.id).orElseThrow().ultimoEn).isNull();
        verify(wa, never()).enviar(any()); assertThat(dichos).hasSize(1).first().extracting(Dicho::a).isEqualTo("+527771110001");
    }
    @Test void unMensajeAlNumeroDeClientesSigueSuCaminoAunqueSeaDeUnAutorizado() throws Exception {
        guardia(asesor("G1", "7770000001"), "2026-12-16"); acceso(ANA, "ADMINISTRADOR"); manda(evento("100", ANA, Map.of("type", "text", "text", Map.of("body", "Busco casa en Burgos")))); cola.vuelta();
        assertThat(cuenta("asistente_entrada")).isZero(); assertThat(cuenta("asistente_mensaje")).isZero(); assertThat(cuenta("entrada")).isEqualTo(1); recepcion.vuelta(); assertThat(cuenta("lead")).isEqualTo(1); assertThat(dichos).isEmpty();
    }
    @Test void otroNumeroNoSeProcesaYSinFirmaNoEntra() throws Exception {
        manda(evento("777", ANA, Map.of("type", "text", "text", Map.of("body", "x")))); assertThat(cuenta("entrada")).isZero(); assertThat(cuenta("asistente_entrada")).isZero();
        web.perform(post("/api/v1/webhooks/whatsapp").contentType(MediaType.APPLICATION_JSON).content(evento("900", ANA, Map.of("type", "text"))).header("X-Hub-Signature-256", "sha256=00")).andExpect(status().isUnauthorized()); assertThat(cuenta("asistente_entrada")).isZero();
    }
    // ---- Quién puede
    @Test void desconocidoNiRespuestaNiTextoGuardado() throws Exception { escribe(OTRO, "dame la 631049 secreto"); assertThat(dichos).isEmpty(); assertThat(motivo()).isEqualTo("DESCONOCIDO"); assertThat(jdbc.queryForObject("select cuerpo::text from asistente_entrada", String.class)).isEqualTo("{}"); acceso(ANA, "ASESOR"); escribe("8881110001", "hola"); assertThat(dichos).as("terminar igual no basta").isEmpty(); }
    @Test void suspendidoVencidoYFueraDeHorarioRecibenUnSoloAviso() throws Exception {
        Long id = acceso(ANA, "ASESOR"); accesos.estado(id, "SUSPENDIDO", admin); escribe(ANA, "hola"); escribe(ANA, "hola?"); assertThat(dichos).singleElement().extracting(Dicho::texto).asString().contains("no está vigente"); accesos.estado(id, "REVOCADO", admin); escribe(ANA, "hola"); assertThat(dichos).hasSize(1);
        acceso("7771110002", "ASESOR", "vence", "2026-12-15"); escribe("7771110002", "hola"); assertThat(motivo()).isEqualTo("VENCIDO"); acceso("7771110003", "ASESOR", "desdeHora", "12:00", "hastaHora", "18:00"); escribe("7771110003", "hola"); assertThat(motivo()).isEqualTo("FUERA_DE_HORARIO"); assertThat(ultimo()).contains("horario");
        acceso("7771110004", "ASESOR", "dias", List.of(6, 7)); escribe("7771110004", "hola"); assertThat(motivo()).isEqualTo("FUERA_DE_HORARIO"); acceso("7771110005", "ASESOR", "estado", "PENDIENTE"); escribe("7771110005", "hola"); assertThat(motivo()).isEqualTo("PENDIENTE"); verify(ia, never()).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
    }
    @Test void laCuentaApagadaEnSalviaTampocoEntraPorWhatsapp() throws Exception { acceso(ANA, "ASESOR", "usuarioId", otra().id); escribe(ANA, "hola"); assertThat(dichos).hasSize(1); jdbc.update("update usuario set activo = false where correo = 'otra@ejemplo.invalid'"); escribe(ANA, "hola"); assertThat(motivo()).isEqualTo("SUSPENDIDO"); }
    @Test void limiteDePersonaYDuplicados() throws Exception {
        acceso(ANA, "ASESOR", "limiteDia", 2); String uno = evento("900", ANA, Map.of("id", "wamid.igual", "type", "text", "text", Map.of("body", "hola"))); manda(uno); manda(uno); cola.vuelta(); manda(uno); cola.vuelta(); assertThat(dichos).hasSize(1);
        escribe(ANA, "ayuda"); escribe(ANA, "ayuda"); assertThat(ultimo()).contains("límite de mensajes de hoy"); escribe(ANA, "ayuda"); assertThat(dichos).hasSize(3);
    }
    @Test void enPruebasSoloContestaALosDePruebaYEnPausaANadie() throws Exception { config("estado", "PRUEBAS"); acceso(ANA, "ASESOR"); acceso("7771110002", "ASESOR", "prueba", true); escribe(ANA, "hola"); assertThat(motivo()).isEqualTo("MODO_PRUEBAS"); escribe("7771110002", "hola"); assertThat(dichos).hasSize(1); config("estado", "PAUSA"); escribe("7771110002", "hola"); config("estado", "APAGADO"); escribe("7771110002", "hola"); assertThat(dichos).hasSize(1); config("estado", "MANTENIMIENTO"); escribe("7771110002", "hola"); assertThat(ultimo()).contains("mantenimiento"); }
    // ---- Respuestas
    @Test void enlaceSinGastarIa() throws Exception { casa("631049--656", null); acceso(ANA, "ASESOR"); escribe(ANA, "Dame el enlace de la 631049"); assertThat(ultimo()).contains("https://sitio.invalid/631049--656"); escribe(ANA, "enlace de la 631040"); assertThat(ultimo()).contains("No encontré ninguna propiedad con la clave 631040"); verify(ia, never()).responder(any(), any(), any(), any(), anyBoolean(), any(), any()); assertThat(cuenta("consumo")).isZero(); }
    @Test void laIaSoloRecibeLasHerramientasYDatosPermitidos() throws Exception {
        Asesor cap = asesor("Captadora Secreta", "7770000001"); casa("631049", cap); acceso(ANA, "CAPACITACION"); ia(usa("obtener_propiedad", Map.of("clave", "631049", "solo_mostrar", false)), texto("Es una casa en Burgos, Temixco.")); escribe(ANA, "explícame qué tiene de especial la casa que vimos ayer");
        assertThat(ofrecidas.getFirst()).contains("buscar_propiedades").doesNotContain("consultar_captador", "consultar_mis_prospectos", "consultar_estadisticas"); assertThat(String.join("", vistos)).doesNotContain("Captadora Secreta", "3,000,000", "7770000001"); assertThat(ultimo()).isEqualTo("Es una casa en Burgos, Temixco.");
        ia(usa("consultar_captador", Map.of("clave", "631049", "solo_mostrar", false)), texto("Eso no lo tienes permitido.")); escribe(ANA, "explícame quién trajo esa casa"); assertThat(vistos.getLast()).contains("function_call_output").doesNotContain("Captadora"); assertThat(ultimo()).doesNotContain("Captadora");
    }
    @Test void niADireccionSeLeOfrecenRetiradasYLosEnlacesSonDeFichasReales() throws Exception {
        casa("631101", null); Propiedad r = casa("631102", null); r.estado = "PENDIENTE"; propiedades.save(r); casa("631103", null); acceso(ANA, "DIRECCION"); doReturn(false).when(ia).listo(); Set<String> fichas = Set.of("https://sitio.invalid/631101", "https://sitio.invalid/631103");
        for (String t : List.of("casas en venta en Burgos", "parecidas a la 631101", "casa en Burgos con jardín")) { escribe(ANA, t); assertThat(ultimo()).as(t).contains("631103").doesNotContain("631102"); var m = java.util.regex.Pattern.compile("https?://\\S+").matcher(ultimo()); while (m.find()) assertThat(fichas).contains(m.group()); }
    }
    @Test void solo_mostrarContestaConUnaSolaLlamada() throws Exception { casa("631049", null); acceso(ANA, "ASESOR"); Map<String, Object> f = new HashMap<>(Map.of("operacion", "VENTA", "zona", "Burgos", "precio_maximo", 4000000, "caracteristicas", List.of("alberca"), "solo_mostrar", true)); ia(usa("buscar_propiedades", f)); escribe(ANA, "traigo un cliente que anda viendo algo por burgos con alberca, trae como 4 melones"); assertThat(vistos).hasSize(1); assertThat(ultimo()).contains("631049", "$3,000,000"); escribe(ANA, "la primera"); assertThat(ultimo()).contains("Clave 631049"); assertThat(vistos).hasSize(1); }
    @Test void loInventadoSeCorrigeYSiInsisteSoloVanLosDatos() throws Exception { casa("631049", null); acceso(ANA, "ASESOR"); ia(usa("obtener_propiedad", Map.of("clave", "631049", "solo_mostrar", false)), texto("Cuesta $2,500,000 y su enlace es https://inventado.invalid/1"), texto("Cuesta $2,400,000")); escribe(ANA, "explícame si le conviene a una familia esa casa"); assertThat(ultimo()).contains("$3,000,000").doesNotContain("2,500,000", "2,400,000", "inventado"); }
    @Test void siLaIaFallaONoHayPresupuestoSiguenLasBusquedas() throws Exception {
        casa("631049", null); acceso(ANA, "ASESOR"); guion.add(() -> new OpenAi.Error("OpenAI respondió 500", true)); escribe(ANA, "ando buscando casa en venta en Burgos de hasta 4 millones"); assertThat(ultimo()).contains("631049"); assertThat(jdbc.queryForObject("select via from asistente_mensaje order by id desc limit 1", String.class)).isEqualTo("RESPALDO");
        config("presupuesto_dia_usd", "0"); clearInvocations(ia); escribe(ANA, "¿qué es un fideicomiso?"); assertThat(ultimo()).contains("presupuesto de IA"); verify(ia, never()).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
    }
    @Test void cadaPersonaTieneSuMemoria() throws Exception {
        casa("631049", null); casa("631050", null); acceso(ANA, "ASESOR"); acceso("7771110002", "ASESOR"); escribe(ANA, "631049"); escribe("7771110002", "631050"); escribe(ANA, "dame el enlace"); assertThat(ultimo()).contains("631049"); escribe("7771110002", "dame el enlace"); assertThat(ultimo()).contains("631050");
        escribe(ANA, "reiniciar"); escribe(ANA, "y las fotos de esa?"); assertThat(ultimo()).doesNotContain("631049"); escribe("7771110002", "631050"); reloj.t = reloj.t.plusSeconds(13 * 3600); escribe("7771110002", "dame el enlace"); assertThat(ultimo()).as("caducó").doesNotContain("631050");
    }
    @Test void cambiarPermisosBorraElContextoYFrenaLoQueIbaASalir() throws Exception {
        Asesor cap = asesor("Captadora Uno", "7770000001"); casa("631049", cap); Long id = acceso(ANA, "ASESOR"); jdbc.update("update asistente_acceso set permisos = '{\"asesores.captadores\": true}' where id = ?", id); escribe(ANA, "quién captó la 631049"); assertThat(ultimo()).contains("Captadora Uno"); jdbc.update("update asistente_acceso set permisos = '{\"asesores.captadores\": false}' where id = ?", id); ia(texto("Eso ya no lo tienes permitido.")); escribe(ANA, "explícame lo anterior"); assertThat(vistos.getLast()).doesNotContain("Captadora Uno");
        int van = dichos.size(); guion.add(() -> { accesos.estado(id, "SUSPENDIDO", admin); return texto("Respuesta que ya no debe salir"); }); escribe(ANA, "explícame otra cosa"); assertThat(dichos).hasSize(van); assertThat(jdbc.queryForObject("select estado from asistente_envio order by id desc limit 1", String.class)).isEqualTo("CANCELADO");
    }
    @Test void conEnviosApagadosSeRetieneYNoSaleDespues() throws Exception { config("envios", "no"); acceso(ANA, "ASESOR"); escribe(ANA, "hola"); assertThat(dichos).isEmpty(); assertThat(jdbc.queryForObject("select estado from asistente_envio", String.class)).isEqualTo("RETENIDO"); config("envios", "si"); cola.vuelta(); assertThat(dichos).isEmpty(); }
    @Test void errorDeWhatsappReintentaSoloSiNoSalio() throws Exception {
        acceso(ANA, "ASESOR"); doThrow(new Whatsapp.Error("Meta respondió 429", true, true, false)).doAnswer(i -> { dichos.add(new Dicho(i.getArgument(0), i.getArgument(1))); return "wamid.ok"; }).when(linea).enviar(any(), any()); escribe(ANA, "hola"); assertThat(dichos).isEmpty(); pasan(2); cola.vuelta(); assertThat(dichos).hasSize(1);
        doThrow(new Whatsapp.Error("Sin respuesta de Meta", false, false, false)).when(linea).enviar(any(), any()); escribe(ANA, "hola"); pasan(5); cola.vuelta(); assertThat(jdbc.queryForObject("select estado from asistente_envio order by id desc limit 1", String.class)).isEqualTo("FALLIDO"); verify(linea, times(3)).enviar(any(), any());
    }
    @Test void entregadoYLeidoNoTocanLasSalidasDeClientes() throws Exception { acceso(ANA, "ASESOR"); escribe(ANA, "hola"); manda("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"900\"},\"statuses\":[{\"id\":\"wamid.i1\",\"status\":\"read\"}]}}]}]}"); assertThat(jdbc.queryForObject("select estado from asistente_envio", String.class)).isEqualTo("LEIDO"); assertThat(cuenta("entrada")).isZero(); }
    @Test void enElNumeroCompartidoQuienTieneAccesoNuncaQuedaComoProspecto() throws Exception {
        guardia(asesor("G1", "7770000001"), "2026-12-16"); acceso(ANA, "DIRECCION"); jdbc.update("update asistente_acceso set estado = 'SUSPENDIDO'"); doReturn(true).when(linea).compartido();
        manda(evento("100", ANA, Map.of("type", "text", "text", Map.of("body", "¿Qué necesita mi atención hoy?")))); cola.vuelta(); recepcion.vuelta(); assertThat(cuenta("lead")).isZero(); assertThat(cuenta("cliente")).isZero();
    }
    @Test void notaDeVozSoloSiEstaEncendida() throws Exception { acceso(ANA, "ASESOR"); casa("631049", null); var audio = Map.<String, Object>of("type", "audio", "audio", Map.of("id", "55")); manda(evento("900", ANA, audio)); cola.vuelta(); assertThat(ultimo()).contains("Escríbemelo"); config("audios", "si"); doReturn(new byte[1000]).when(linea).audio("55"); doReturn("Dame el enlace de la 631049").when(ia).transcribir(any(), eq("interno")); manda(evento("900", ANA, audio)); cola.vuelta(); assertThat(ultimo()).contains("https://sitio.invalid/631049"); }
    @Test void clientesSoloLosSuyos() throws Exception {
        Asesor a = asesor("Asesora Uno", "7770000001"), b = asesor("Asesor Dos", "7770000002"); for (var x : List.of(a, b)) { Cliente c = new Cliente(); c.nombre = "Cliente de " + x.nombre; c.telefono = "777222000" + x.id; c = clientes.save(c); Lead l = new Lead(); l.clienteId = c.id; l.asesorId = x.id; l.canal = "WHATSAPP"; l.llegoEn = l.etapaEn = reloj.t; l.externoId = "L" + x.id; leads.save(l); x.externoId = "m" + x.id; asesores.save(x); espejo("Member", x.externoId, Map.of("MemberFullName", x.nombre)); espejo("Lead", l.externoId, Map.of("FirstName", c.nombre, "AssignedMemberKey", x.externoId, "Stage", "Nuevo", "OriginalEntryTimestamp", reloj.t.toString())); }
        acceso(ANA, "ASESOR", "asesorId", a.id); escribe(ANA, "mis prospectos"); assertThat(ultimo()).contains("Cliente de Asesora Uno").doesNotContain("Asesor Dos", "7772220"); acceso("7771110002", "DIRECCION"); escribe("7771110002", "cuántos prospectos llegaron hoy"); assertThat(ultimo()).contains("Prospectos nuevos: 2"); escribe(ANA, "cuántos prospectos llegaron hoy"); assertThat(ultimo()).contains("No tienes permiso");
    }
    @Test void losCambiosDePrecioYLasRetiradasSalenDeLaBitacora() throws Exception { Propiedad p = casa("631049", null); p.precio = new BigDecimal(2800000); propiedades.saveAndFlush(p); acceso(ANA, "DIRECCION"); jdbc.update("update propiedad_historia set en = ?", java.sql.Timestamp.from(reloj.t)); escribe(ANA, "cambios de precio"); assertThat(ultimo()).contains("$3,000,000 → *$2,800,000*"); p.estado = "CERRADA"; propiedades.saveAndFlush(p); jdbc.update("update propiedad_historia set en = ?", java.sql.Timestamp.from(reloj.t)); escribe(ANA, "propiedades nuevas"); assertThat(ultimo()).contains("631049: vendida o rentada"); }
    @Test void lasGuardiasVaciasNoSonCero() throws Exception { acceso(ANA, "GERENCIA"); escribe(ANA, "quién está de guardia"); assertThat(ultimo()).contains("No hay guardias registradas", "confírmalo en 21Online"); guardia(asesor("G1", "7770000001"), "2026-12-16"); escribe(ANA, "quién está de guardia"); assertThat(ultimo()).contains("G1"); }
    // ---- Lo suyo, lo de la oficina y las solicitudes
    Usuario otra() { Usuario u = new Usuario(); u.correo = "otra@ejemplo.invalid"; u.nombre = "Otra"; u.rol = "OFICINA"; u.clave = "x"; return usuarios.save(u); }
    void espejo(String tipo, String llave, Map<String, Object> datos) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?)", tipo, llave, json.writeValueAsString(datos), java.sql.Timestamp.from(reloj.t), java.sql.Timestamp.from(reloj.t)); }
    @Test void sinLecturaOSinLigaNuncaContestaCeroNiLoDeTodos() throws Exception {
        Asesor a = asesor("Asesora Uno", "7770000001"); acceso(ANA, "ASESOR", "asesorId", a.id); for (String t : List.of("mis prospectos", "cuántos prospectos tengo", "a quién no le he contestado")) { escribe(ANA, t); assertThat(ultimo()).as(t).contains("Todavía no se leen"); }
        espejo("Lead", "L1", Map.of("FirstName", "Cliente Ajeno", "AssignedMemberKey", "m9", "Stage", "Nuevo", "OriginalEntryTimestamp", reloj.t.toString())); for (String t : List.of("mis prospectos", "cuántos prospectos tengo", "a quién no le he contestado")) { escribe(ANA, t); assertThat(ultimo()).as(t).contains("no está ligado a 21Online").doesNotContain("Ajeno"); }
        a.externoId = "m1"; asesores.save(a); espejo("Lead", "L2", Map.of("FirstName", "Cliente Mio", "AssignedMemberKey", "m1", "Stage", "Contactado", "OriginalEntryTimestamp", reloj.t.minusSeconds(9 * 86_400).toString(), "ModificationTimestamp", reloj.t.minusSeconds(8 * 86_400).toString())); escribe(ANA, "mis prospectos"); assertThat(ultimo()).contains("Cliente Mio").doesNotContain("Ajeno");
        escribe(ANA, "a quién no le he contestado"); assertThat(ultimo()).contains("Cliente Mio", "8 días sin cambios", "no prueba una falta").doesNotContain("Ajeno", "Por persona"); verify(ia, never()).responder(any(), any(), any(), any(), anyBoolean(), any(), any());
    }
    @Test void direccionConsultaLaOficinaYUnaAsesoraNo() throws Exception {
        espejo("Member", "m1", Map.of("MemberFullName", "Asesora Uno", "MemberStatus", "Active")); espejo("Lead", "L1", Map.of("FirstName", "Cliente Uno", "AssignedMemberKey", "m1", "Stage", "Nuevo", "ContactMedium", "WhatsApp", "OriginalEntryTimestamp", reloj.t.minusSeconds(60).toString())); acceso(ANA, "DIRECCION"); acceso("7771110002", "ASESOR");
        for (var x : Map.of("qué requiere mi atención hoy", "Al 16 de diciembre", "resumen de hoy", "Prospectos: *1*", "estado de salvia", "Gasto de IA", "quién no ha contestado", "Sin respuesta visible").entrySet()) { escribe(ANA, x.getKey()); assertThat(ultimo()).as(x.getKey()).contains(x.getValue()); escribe("7771110002", x.getKey()); assertThat(ultimo()).as(x.getKey()).contains("No tienes permiso"); }
        espejo("Lead", "L7", Map.of("FirstName", "Cliente Suelto", "Stage", "Nuevo", "OriginalEntryTimestamp", reloj.t.toString())); escribe(ANA, "¿Qué clientes están sin asesor?"); assertThat(ultimo()).contains("sin asesor*: 1", "Cliente Suelto").doesNotContain("Cliente Uno"); escribe("7771110002", "¿Qué clientes están sin asesor?"); assertThat(ultimo()).contains("No tienes permiso");
        for (var h : List.of(usa("consultar_pendientes", Map.of("de", "GENERAL", "solo_mostrar", true)), usa("consultar_asignaciones", new HashMap<>(Map.of("dias", 7, "solo_mostrar", true))), usa("consultar_calidad", Map.of("sobre", "PROPIEDADES", "solo_mostrar", true)), usa("consultar_coincidencias", Map.of("de", "TODOS", "solo_mostrar", true)))) { ia(h); escribe(ANA, "explícame ese reporte"); assertThat(jdbc.queryForObject("select trazas->0->>'ok' from asistente_mensaje order by id desc limit 1", String.class)).as(ultimo()).isEqualTo("true"); }
    }
    @Test void unaSolicitudSeAnotaPeroNoCambiaNada() throws Exception {
        Asesor g = asesor("G1", "7770000001"); guardia(g, "2026-12-16"); Long id = acceso(ANA, "ASESOR", "asesorId", g.id); acceso("7771110002", "ASESOR"); escribe(ANA, "Necesito salir a comer"); assertThat(ultimo()).contains("n.º 1", "pendiente", "todavía no está autorizada"); escribe(ANA, "necesito salir a comer"); escribe(ANA, "Necesito salir a comer"); assertThat(cuenta("asistente_solicitud")).as("repetirla no la duplica").isEqualTo(2);
        for (String t : List.of("lead", "alerta", "robot_operacion", "salida", "asesor_reparto")) assertThat(cuenta(t)).as(t).isZero(); assertThat(cuenta("guardia")).isEqualTo(1); escribe("7771110002", "cancela la solicitud 1"); assertThat(ultimo()).contains("No encontré"); escribe(ANA, "cancela la solicitud 1"); assertThat(ultimo()).contains("Cancelé la n.º 1");
        ia(usa("registrar_solicitud", new HashMap<>(Map.of("tipo", "OPERACION", "detalle", "Reasignar a Cliente Uno")))  , texto("Quedó pendiente de revisión.")); escribe(ANA, "reasigna a Cliente Uno con otra persona por favor"); assertThat(vistos.getLast()).contains("No se hizo ningún cambio en 21Online"); reloj.t = reloj.t.plusSeconds(25 * 3600); cola.recordar(); assertThat(jdbc.queryForObject("select estado from asistente_solicitud where tipo = 'OPERACION'", String.class)).isEqualTo("VENCIDA"); assertThat(cuenta("robot_operacion")).isZero(); assertThat(id).isNotNull();
    }
    @Test void elRecordatorioSaleUnaVezYSoloDentroDeLas24Horas() throws Exception {
        acceso(ANA, "ASESOR"); ia(usa("registrar_solicitud", new HashMap<>(Map.of("tipo", "RECORDATORIO", "detalle", "Llamar al notario", "para_el", "2026-12-17T12:00"))), texto("Listo.")); escribe(ANA, "recuérdame mañana a las 12 llamar al notario"); int van = dichos.size(); cola.recordar(); cola.vuelta(); assertThat(dichos).hasSize(van);
        reloj.t = reloj.t.plusSeconds(27 * 3600); cola.recordar(); cola.vuelta(); assertThat(dichos).as("pasaron 24 horas sin escribir").hasSize(van); escribe(ANA, "hola"); cola.recordar(); cola.recordar(); cola.vuelta(); assertThat(dichos).hasSize(van + 2); assertThat(ultimo()).contains("Llamar al notario"); escribe(ANA, "mis recordatorios"); assertThat(ultimo()).contains("avisada"); jdbc.update("update asistente_envio set estado = 'FALLIDO' where solicitud_id is not null"); escribe(ANA, "mis recordatorios"); assertThat(ultimo()).contains("no enviada");
    }
    @Test void nadieSeDaPermisosASiMismo() {
        Long id = acceso(ANA, "ASESOR", "usuarioId", otra().id); assertThatThrownBy(() -> acceso("7771110002", "DIRECCION", "usuarioId", admin.id)).hasMessageContaining("tu propio acceso"); assertThatThrownBy(() -> acceso("7771110002", "DIRECCION", "correo", "ADMIN@ejemplo.invalid")).hasMessageContaining("tu propio acceso"); assertThatThrownBy(() -> acceso("7771110002", "DIRECCION", "nombre", "Admin")).hasMessageContaining("tu propio acceso");
        assertThatThrownBy(() -> acceso("7771110003", "TEMPORAL")).hasMessageContaining("vencimiento"); String rol = accesos.crear("Becarios", "MARKETING", admin); assertThat(accesos.rol(rol).permisos()).contains("inventario.claves"); String conAdmin = accesos.crear("Casi admin", "ASESOR", admin); jdbc.update("update asistente_rol set permisos = permisos || '[\"admin.accesos\"]' where rol = ?", conAdmin); String era = admin.rol; admin.rol = "DIRECCION"; try { assertThatThrownBy(() -> acceso("7771110004", conAdmin)).hasMessageContaining("Solo un administrador"); } finally { admin.rol = era; } accesos.quitar(conAdmin, admin); accesos.quitar(rol, admin); assertThatThrownBy(() -> accesos.quitar("ASESOR", admin)).isInstanceOf(IllegalArgumentException.class); assertThat(accesos.historial(id)).hasSize(1);
    }
    @Test void porDefectoUnAsesorNoVeLoDeOtros() { assertThat(accesos.rol("ASESOR").permisos()).contains("asesores.guardias_propias", "asesores.captaciones_propias", "inventario.claves").doesNotContain("asesores.directorio", "asesores.captadores", "asesores.guardias", "asesores.telefono", "asesores.disponibilidad", "clientes.oficina", "clientes.citas_equipo", "reportes.oficina"); assertThat(accesos.rol("DIRECCION").permisos()).contains("reportes.direccion", "clientes.oficina", "acciones.solicitudes").noneMatch(p -> p.startsWith("admin.")); }
    // ---- Conocimiento
    @Test void soloContestaDocumentosPublicadosVigentesYPermitidos() {
        var x = new Conocimiento.Documento(null, "Manual de citas", "PROCEDIMIENTO", "# Antes\nPreparar la ficha.\n# Confirmación\nLas citas se confirman un día antes con el cliente.", "documentos.generales", null, null, "Drive", 0); Long id = conocimiento.guardar(null, x, admin); Set<String> ve = Set.of("documentos.generales");
        assertThat(conocimiento.buscar("cómo se confirman las citas", ve, true)).as("borrador").isEmpty(); assertThatThrownBy(() -> conocimiento.estado(id, "PUBLICADO", admin)).hasMessageContaining("aprobarlo"); conocimiento.estado(id, "APROBADO", admin); conocimiento.estado(id, "PUBLICADO", admin);
        assertThat(conocimiento.buscar("cómo se confirman las citas", ve, true)).singleElement().satisfies(p -> { assertThat(p.seccion()).isEqualTo("Confirmación"); assertThat(p.texto()).contains("un día antes"); }); assertThat(conocimiento.buscar("confirmar citas", Set.of("documentos.comerciales"), false)).isEmpty(); assertThat(conocimiento.buscar("vacaciones", ve, false)).isEmpty();
        conocimiento.guardar(id, x, admin); assertThat(conocimiento.buscar("citas", ve, false)).as("al cambiarlo hay que aprobarlo otra vez").isEmpty(); assertThat(conocimiento.versiones(id)).hasSize(2); jdbc.update("update asistente_documento set estado = 'PUBLICADO', hasta = '2026-12-01'"); assertThat(conocimiento.buscar("citas", ve, false)).as("vencido").isEmpty();
    }
    // ---- Panel
    @Autowired org.springframework.security.crypto.password.PasswordEncoder claves;
    Cookie entra(String rol) throws Exception { reloj.t = java.time.Instant.now(); Usuario u = new Usuario(); u.correo = rol.toLowerCase() + "@qa.invalid"; u.nombre = "QA " + rol; u.rol = rol; u.clave = claves.encode("clave-de-prueba-1"); usuarios.save(u); return web.perform(post("/api/v1/auth/entrar").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"correo\":\"" + u.correo + "\",\"clave\":\"clave-de-prueba-1\"}")).andExpect(status().isOk()).andReturn().getResponse().getCookie("jl_sesion"); }
    MockHttpServletRequestBuilder con(MockHttpServletRequestBuilder r, Cookie c, Object cuerpo) { return r.with(csrf()).cookie(c).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(cuerpo)); }
    @Test void elPanelEsDeDireccionYElSimuladorNoEnviaNada() throws Exception {
        Cookie dir = entra("DIRECCION"), asesor = entra("OFICINA"); web.perform(get("/api/v1/asistente").cookie(asesor)).andExpect(status().isForbidden()); for (String r : List.of("", "/config", "/accesos", "/permisos", "/instrucciones", "/herramientas", "/conocimiento", "/conversaciones", "/simulador", "/estadisticas", "/costos", "/auditoria", "/solicitudes", "/simulador/herramientas")) web.perform(get("/api/v1/asistente" + r).cookie(dir)).andExpect(status().isOk());
        web.perform(con(post("/api/v1/asistente/simulador"), dir, Map.of("texto", "dame el enlace de la 900101", "rol", "ASESOR", "reales", false))).andExpect(status().isOk()).andExpect(jsonPath("$.respuesta.texto").value(org.hamcrest.Matchers.containsString("ejemplo.invalid"))).andExpect(jsonPath("$.enviado").value(false)); assertThat(dichos).isEmpty(); assertThat(cuenta("asistente_envio")).isZero(); assertThat(cuenta("asistente_entrada")).isZero();
        web.perform(con(post("/api/v1/asistente/accesos"), dir, Map.of("nombre", "Nueva", "telefono", "7771110009", "rol", "ADMINISTRADOR", "prueba", false))).andExpect(status().isBadRequest()); web.perform(con(post("/api/v1/asistente/accesos"), dir, Map.of("nombre", "Nueva", "telefono", "7771110009", "rol", "ASESOR", "prueba", false))).andExpect(status().isOk());
        web.perform(con(put("/api/v1/asistente/roles/ASESOR"), dir, Map.of("permisos", List.of("inventario.publicadas", "admin.accesos")))).andExpect(status().isBadRequest()); web.perform(con(post("/api/v1/asistente/envios"), dir, Map.of("envia", false))).andExpect(status().isOk()); assertThat(linea.envia()).isFalse(); assertThat(jdbc.queryForObject("select count(*) from auditoria where accion like 'ASISTENTE%'", Integer.class)).isEqualTo(2);
    }
}
