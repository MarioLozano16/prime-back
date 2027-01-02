package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.bot.Lectura;
import com.jlprime.api.canal.*;
import com.jlprime.api.modelo.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BotTest extends Base {
    @BeforeEach void gente() { guardia(asesor("G1", "7770000001"), "2026-12-16"); }

    static String evento(String id, String de, String texto) {
        return "{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"100\"},\"contacts\":[{\"wa_id\":\"" + de + "\",\"profile\":{\"name\":\"Persona Ficticia\"}}],\"messages\":[{\"id\":\"" + id + "\",\"from\":\"" + de + "\",\"type\":\"text\",\"text\":{\"body\":\"" + texto + "\"}}]}}]}]}";
    }
    void manda(String cuerpo, int esperado) throws Exception {
        web.perform(post("/api/webhooks/whatsapp").content(cuerpo).header("X-Hub-Signature-256", "sha256=" + Webhook.hmac(cuerpo.getBytes(StandardCharsets.UTF_8), "secreto"))).andExpect(status().is(esperado));
    }
    void dice(String id, String texto) throws Exception { manda(evento(id, "5217771110001", texto), 200); recepcion.vuelta(); envia(); pasan(1); }
    String ultimo() { return enviados.stream().filter(s -> s.para.equals("CLIENTE")).reduce((a, b) -> b).orElseThrow().cuerpo; }
    long alCliente() { return enviados.stream().filter(s -> s.para.equals("CLIENTE")).count(); }

    @Test void webhookVerificaTokenYFirma() throws Exception {
        web.perform(get("/api/webhooks/whatsapp?hub.mode=subscribe&hub.verify_token=verifica&hub.challenge=123")).andExpect(status().isOk()).andExpect(content().string("123"));
        web.perform(get("/api/webhooks/whatsapp?hub.mode=subscribe&hub.verify_token=malo&hub.challenge=123")).andExpect(status().isForbidden());
        web.perform(post("/api/webhooks/whatsapp").content(evento("x", "5217771110001", "Hola")).header("X-Hub-Signature-256", "sha256=00")).andExpect(status().isUnauthorized());
        manda(evento("otro", "5217771110001", "Hola").replace("\"100\"", "\"999\""), 200);
        manda("{\"entry\":[{\"changes\":[{\"field\":\"account_update\",\"value\":{}}]}]}", 200);
        assertThat(jdbc.queryForObject("select count(*) from entrada", Long.class)).isZero();
    }
    @Test void conversacionCompletaPideUnDatoALaVezYCalifica() throws Exception {
        dice("m1", "Hola");
        assertThat(ultimo()).contains("Soy Centurionsito", "comprar, rentar, vender").doesNotContain("Aviso de privacidad");
        dice("m2", "Quiero comprar una casa en Burgos"); assertThat(ultimo()).contains("precio").doesNotContain("zona o colonia", "Aviso de privacidad");
        propiedad("P-2001", null);
        dice("m3", "Hasta 3 millones"); assertThat(ultimo()).contains("P-2001", "Sujeto a disponibilidad", "Para cuándo");
        dice("m4", "En 3 meses"); assertThat(ultimo()).contains("contado");
        dice("m5", "Con Infonavit");
        Lead l = leads.findAll().getFirst();
        assertThat(l.etapa).isEqualTo("CALIFICADO"); assertThat(l.zona).isEqualTo("Burgos"); assertThat(l.presupuesto).isEqualByComparingTo("3000000");
        assertThat(mensajes.findByClienteIdOrderByEnAscIdAsc(l.clienteId)).hasSize(10);
        assertThat(leads.count()).isEqualTo(1);
    }
    @Test void mensajeRepetidoPorMetaNoSeContestaDosVeces() throws Exception { dice("m1", "Hola"); dice("m1", "Hola"); assertThat(alCliente()).isEqualTo(1); }
    @Test void bajaYQuejaCallanAlBot() throws Exception {
        dice("m1", "Hola"); dice("m2", "BAJA"); dice("m3", "Hola");
        assertThat(alCliente()).isEqualTo(1);
        manda(evento("q1", "5217771110002", "Tengo una queja"), 200); recepcion.vuelta(); envia();
        assertThat(alCliente()).isEqualTo(1); assertThat(alertas.findAll()).anyMatch(x -> x.tipo.equals("QUEJA") && x.urgente);
    }
    @Test void botApagadoOPausadoNoContestaPeroRegistra() throws Exception {
        jdbc.update("update ajuste set valor='no' where clave='bot_activo'"); dice("m1", "Hola");
        assertThat(alCliente()).isZero(); assertThat(mensajes.count()).isEqualTo(1);
        jdbc.update("update ajuste set valor='si' where clave='bot_activo'"); jdbc.update("update lead set bot_pausado=true"); dice("m2", "Hola");
        assertThat(alCliente()).isZero(); assertThat(mensajes.count()).isEqualTo(2);
    }
    @Test void pideAsesorOVisitaYSeAvisa() throws Exception {
        dice("m1", "Quiero hablar con un asesor"); assertThat(ultimo()).contains("registré su solicitud");
        dice("m2", "Me gustaría visitar la casa"); assertThat(ultimo()).contains("confirma día y hora").doesNotContain("confirmada");
        assertThat(alertas.findAll()).extracting(x -> x.tipo).contains("PIDE_ASESOR", "PIDE_VISITA");
    }
    @Test void botonDelAsesorAceptaPorWhatsapp() throws Exception {
        dice("m1", "Hola"); Long id = leads.findAll().getFirst().id;
        manda(evento("b1", "5217770000001", "x").replace("\"type\":\"text\",\"text\":{\"body\":\"x\"}", "\"type\":\"button\",\"button\":{\"payload\":\"acepto:" + id + "\",\"text\":\"Acepto el lead\"}"), 200); recepcion.vuelta();
        assertThat(leads.findById(id).orElseThrow().reparto).isEqualTo("ACEPTADO"); assertThat(clientes.count()).isEqualTo(1);
    }
    @Test void alAceptarElAsesorRecibeQuienEsQueCasaYQueEscribio() throws Exception {
        String ad = evento("m1", "5217770009999", "Me interesa").replace("\"type\":\"text\"", "\"referral\":{\"source_url\":\"https://fb.me/abc\",\"headline\":\"Casa en Burgos\",\"body\":\"Clave 630595--656 con alberca\"},\"type\":\"text\"");
        propiedad("630595--656", asesores.findAll().getFirst()); manda(ad, 200); recepcion.vuelta(); envia();
        Lead l = leads.findAll().getFirst(); assertThat(l.origen).contains("Casa en Burgos"); assertThat(l.origenUrl).isEqualTo("https://fb.me/abc"); assertThat(l.nivel).isEqualTo("CAPTADOR"); assertThat(l.propiedadId).isNotNull();
        String tel = asesores.findById(l.asesorId).orElseThrow().telefono; enviados.clear();
        manda(evento("b1", "521" + tel, "x").replace("\"type\":\"text\",\"text\":{\"body\":\"x\"}", "\"type\":\"button\",\"button\":{\"payload\":\"acepto:" + l.id + "\",\"text\":\"Acepto el lead\"}"), 200); recepcion.vuelta(); envia();
        assertThat(enviados.stream().filter(x -> x.para.equals("ASESOR")).map(x -> x.cuerpo)).singleElement().asString().contains("630595--656", "https://fb.me/abc", "Me interesa", "/clientes/" + l.id).doesNotContain("7770009999");
    }
    @Test void reconoceEnlacesPortalesYNoTrataAlEquipoComoCliente() throws Exception {
        propiedad("630595--656", null); jdbc.update("update ajuste set valor='7770008888' where clave='telefonos_equipo'");
        manda(evento("e1", "5217770008888", "Hola"), 200); recepcion.vuelta(); assertThat(clientes.count()).isZero();
        jdbc.update("update ajuste set valor='-' where clave='telefonos_equipo'");
        Lead a = llega("7771110001", "Me interesa https://century21jlprime.com/propiedad/630595", null), b = llega("7771110002", "Vi https://www.inmuebles24.com/propiedades/casa-en-burgos-145678901.html", null);
        assertThat(ver(a).propiedadId).isNotNull(); assertThat(ver(b).propiedadId).isNull(); assertThat(ver(b).origen).isEqualTo("Inmuebles24, anuncio 145678901");
        assertThat(llega("7771110003", "Ya no me manden mensajes por favor", null)).satisfies(l -> assertThat(clientes.findById(l.clienteId).orElseThrow().baja).isTrue()); assertThat(clientes.findById(llega("7771110004", "Busco casa de planta baja", null).clienteId).orElseThrow().baja).isFalse();
        for (int i = 0; i < 25; i++) llega("77722200" + (10 + i), "Hola", null); assertThat(alertas.findAll().stream().filter(x -> x.tipo.equals("RAFAGA"))).hasSize(1);
    }
    @Test void acusesActualizanElEstadoSinRetroceder() throws Exception {
        dice("m1", "Hola"); Salida s = salidas.findAll().stream().filter(x -> x.para.equals("CLIENTE")).findFirst().orElseThrow();
        for (String e : List.of("read", "delivered")) manda("{\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"100\"},\"statuses\":[{\"id\":\"" + s.waId + "\",\"status\":\"" + e + "\"}]}}]}]}", 200);
        recepcion.vuelta(); assertThat(salidas.findById(s.id).orElseThrow().estado).isEqualTo("LEIDA");
    }
    @Test void falloDudosoNoSeRepiteYElLimiteSiSeReintenta() throws Exception {
        org.mockito.Mockito.doThrow(new RuntimeException("corte")).when(wa).enviar(org.mockito.ArgumentMatchers.any());
        manda(evento("m1", "5217771110001", "Hola"), 200); recepcion.vuelta(); envia(); pasan(5); envia();
        assertThat(salidas.findAll()).allMatch(s -> s.estado.equals("FALLIDA") && s.intentos == 1);
        assertThat(alertas.findAll()).anyMatch(x -> x.tipo.equals("ENVIO_FALLIDO"));
    }
    @Test void pasadas24HorasNoSaleTextoLibre() throws Exception {
        dice("m1", "Hola"); jdbc.update("update salida set estado='PENDIENTE', vence_en=null where para='CLIENTE'"); enviados.clear(); pasan(1500); envia();
        assertThat(alCliente()).isZero(); assertThat(salidas.findAll()).anyMatch(s -> s.estado.equals("CANCELADA") && s.error.contains("24 horas"));
    }
    @Test void marcaLeidoSoloSiElBotAtiende() throws Exception {
        dice("v1", "Hola"); org.mockito.Mockito.verify(wa, org.mockito.Mockito.timeout(2000)).leido(org.mockito.ArgumentMatchers.eq("v1"), org.mockito.ArgumentMatchers.anyBoolean());
        jdbc.update("update ajuste set valor='no' where clave='bot_activo'"); dice("v2", "¿Hola?"); org.mockito.Mockito.verify(wa, org.mockito.Mockito.after(200).never()).leido(org.mockito.ArgumentMatchers.eq("v2"), org.mockito.ArgumentMatchers.anyBoolean());
    }
    @Test void citaSoloSeConfirmaConLosTres() throws Exception {
        dice("m1", "Hola"); Lead l = leads.findAll().getFirst(); Instant t = java.time.LocalDateTime.parse("2026-12-17T12:00").atZone(com.jlprime.api.reparto.Horario.ZONA).toInstant();
        Cita c = citas.proponer(l.id, t, "Oficina"); envia(); assertThat(enviados.getLast().tipo).isEqualTo("BOTONES");
        citas.cambiar(c.id, "cliente", "x"); citas.cambiar(c.id, "asesor", "x"); assertThat(citasRepo.findById(c.id).orElseThrow().estado).isEqualTo("PROPUESTA");
        citas.cambiar(c.id, "acceso", "x"); assertThat(citasRepo.findById(c.id).orElseThrow().estado).isEqualTo("CONFIRMADA");
        Assertions.assertThrows(IllegalArgumentException.class, () -> citas.proponer(l.id, t.plusSeconds(1800), "Oficina"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> citas.reporte(c.id, "Fue", "x"));
        a("2026-12-17T13:00"); citas.reporte(c.id, "Le gustó", "x"); assertThat(ver(l).etapa).isEqualTo("VISITA");
        a("2026-12-17T14:44"); citas.vuelta(); assertThat(citasRepo.findById(c.id).orElseThrow().seguimiento).isFalse();
        a("2026-12-17T14:45"); citas.vuelta(); assertThat(citasRepo.findById(c.id).orElseThrow().seguimiento).isTrue();
    }
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
        "Quiero vender mi casa|VENDEDOR||", "Busco casa en renta en Jiutepec de 15 mil|ARRENDATARIO|Jiutepec|15000", "Me interesa comprar en Cuernavaca, $2,500,000|COMPRADOR|Cuernavaca|2500000",
        "Quiero dar en renta mi departamento|ARRENDADOR||", "mi cel es 7771234567|||", "tengo 2.5 mdp||| 2500000", "somos 4 personas|||", "casa en Lomas de Cortés, Cuernavaca||Lomas de Cortés|"})
    void leeSinAdivinar(String t, String tipo, String zona, java.math.BigDecimal n) {
        Lectura r = Lectura.de(t); assertThat(r.tipo()).isEqualTo(tipo); assertThat(r.zona()).isEqualTo(zona);
        if (n == null) assertThat(r.presupuesto()).isNull(); else assertThat(r.presupuesto()).isEqualByComparingTo(n);
    }
    @Test void reconoceClavesYEnlaces() {
        assertThat(Lectura.de("Info de la propiedad 650123").clave()).isEqualTo("650123");
        assertThat(Lectura.de("https://century21mexico.com/propiedad/650123_casa-en-venta").clave()).isEqualTo("650123");
        assertThat(Lectura.de("https://ejemplo.com/propiedad/650123").clave()).isNull();
    }
    @Test void siLaLlaveDeMetaVenceNadaSePierdeYSaleSoloAlPonerLaNueva() throws Exception {
        org.mockito.Mockito.doThrow(new Whatsapp.Error("Meta respondió 401 (código 190)", true, false, true)).when(wa).enviar(org.mockito.ArgumentMatchers.any());
        dice("m1", "Hola"); corre(45);
        assertThat(clientes.count()).isEqualTo(1); assertThat(salidas.findAll()).isNotEmpty().allMatch(s -> s.estado.equals("PENDIENTE")); assertThat(faltas.count()).isZero();
        assertThat(alertas.findAll()).filteredOn(x -> x.tipo.equals("WHATSAPP_SIN_LLAVE")).singleElement().matches(x -> x.urgente && !x.resuelta);
        org.mockito.Mockito.doAnswer(i -> { enviados.add(i.getArgument(0)); return "wamid." + java.util.UUID.randomUUID(); }).when(wa).enviar(org.mockito.ArgumentMatchers.any());
        pasan(3); envia();
        assertThat(alCliente()).isEqualTo(1); assertThat(enviados).anyMatch(s -> s.para.equals("ASESOR") && s.uso.equals("AVISO")); assertThat(alertas.findAll()).filteredOn(x -> x.tipo.equals("WHATSAPP_SIN_LLAVE")).allMatch(x -> x.resuelta);
    }
    @Test void siPasanMasDeVeintitresHorasSinLlaveYaNoSeMandaTarde() throws Exception {
        org.mockito.Mockito.doThrow(new Whatsapp.Error("Meta respondió 401 (código 190)", true, false, true)).when(wa).enviar(org.mockito.ArgumentMatchers.any());
        dice("m1", "Hola"); pasan(24 * 60); envia(); assertThat(salidas.findAll()).filteredOn(s -> s.para.equals("CLIENTE")).allMatch(s -> s.estado.equals("CANCELADA"));
    }
    @Test void laVigilanciaExternaSabeSiHayMensajesAtorados() throws Exception {
        web.perform(get("/actuator/health/operacion")).andExpect(status().isOk()).andExpect(jsonPath("$.components").doesNotExist());
        manda(evento("m1", "5217771110001", "Hola"), 200); pasan(6); web.perform(get("/actuator/health/operacion")).andExpect(status().isServiceUnavailable());
        recepcion.vuelta(); web.perform(get("/actuator/health/operacion")).andExpect(status().isOk());
    }
    private void toca(String clave, String tel, String boton) throws Exception { manda(evento(clave, "521" + tel, "x").replace("\"type\":\"text\",\"text\":{\"body\":\"x\"}", "\"type\":\"button\",\"button\":{\"payload\":\"" + boton + "\",\"text\":\"x\"}"), 200); recepcion.vuelta(); envia(); }
    private void escribe(String clave, String tel, String texto, String cita) throws Exception { String e = evento(clave, "521" + tel, texto); manda(cita == null ? e : e.replace("\"type\":\"text\"", "\"context\":{\"id\":\"" + cita + "\"},\"type\":\"text\""), 200); recepcion.vuelta(); envia(); }
    private List<String> para(String quien) { return enviados.stream().filter(x -> x.para.equals(quien)).map(x -> x.cuerpo).toList(); }
    @Test void elAsesorAtiendeDesdeSuWhatsappYCuentaComoAtencion() throws Exception {
        dice("m1", "Hola, busco casa"); envia(); Lead l = leads.findAll().getFirst(); String tel = asesores.findById(l.asesorId).orElseThrow().telefono; enviados.clear();
        escribe("a0", tel, "Gracias por comunicarte, en breve te atiendo", null); assertThat(enviados).isEmpty();                                    // sin aceptar no se entrega nada
        toca("b1", tel, "acepto:" + l.id); enviados.clear();
        escribe("a1", tel, "ok gracias", null); assertThat(para("CLIENTE")).isEmpty(); assertThat(ver(l).reparto).isEqualTo("ACEPTADO"); enviados.clear();
        escribe("a2", tel, "Buenas tardes, ¿qué zona le gusta?", null);
        assertThat(para("CLIENTE")).singleElement().asString().contains("¿qué zona le gusta?", asesores.findById(l.asesorId).orElseThrow().nombre); assertThat(ver(l).reparto).isEqualTo("ATENDIDO"); assertThat(faltas.count()).isZero(); assertThat(clientes.count()).isEqualTo(1);
        enviados.clear(); dice("m2", "Me gusta Burgos"); envia(); assertThat(para("CLIENTE")).isEmpty(); assertThat(para("ASESOR")).singleElement().asString().contains("Me gusta Burgos", "se lo entrego").doesNotContain("7770009999");
        jdbc.update("update asesor set entrante_en = null"); enviados.clear(); dice("m3", "¿Sigue ahí?"); envia(); assertThat(enviados.stream().filter(x -> x.para.equals("ASESOR"))).singleElement().satisfies(x -> assertThat(x.tipo).isEqualTo("PLANTILLA"));
    }
    private void responde(String clave, String tel, String boton, String cita) throws Exception { manda(evento(clave, "521" + tel, "x").replace("\"type\":\"text\",\"text\":{\"body\":\"x\"}", "\"context\":{\"id\":\"" + cita + "\"},\"type\":\"button\",\"button\":{\"payload\":\"" + boton + "\",\"text\":\"x\"}"), 200); recepcion.vuelta(); envia(); }
    private String ultimo(Lead l, Long asesor) { return salidas.findAll().stream().filter(x -> x.para.equals("ASESOR") && l.id.equals(x.leadId) && asesor.equals(x.asesorId) && x.waId != null).reduce((x, y) -> y).orElseThrow().waId; }
    @Test void todoPasaPorElDispositivoDeGuardiaYNuncaPorElPersonal() throws Exception {
        String g = "7770005555"; jdbc.update("update ajuste set valor=? where clave='guardia_telefono'", g);
        dice("m1", "Hola, busco casa"); envia(); Lead l = leads.findAll().getFirst(); Asesor uno = asesores.findById(l.asesorId).orElseThrow();
        assertThat(enviados.stream().filter(x -> x.para.equals("ASESOR"))).singleElement().satisfies(x -> { assertThat(x.telefono).isEqualTo(g); assertThat(x.extra.get("parametros").toString()).contains("(para " + uno.nombre + ")"); });
        String aviso = ultimo(l, uno.id); enviados.clear();
        toca("p1", uno.telefono, "acepto:" + l.id); assertThat(ver(l).reparto).isEqualTo("AVISADO");                           // desde el personal no cuenta
        escribe("g0", g, "Buenas tardes", null); assertThat(para("CLIENTE")).isEmpty(); assertThat(para("ASESOR")).singleElement().asString().contains("no sé para qué cliente"); enviados.clear();
        responde("g1", g, "acepto:" + l.id, aviso); assertThat(ver(l).reparto).isEqualTo("ACEPTADO"); assertThat(para("ASESOR")).singleElement().asString().startsWith("*Para " + uno.nombre + "*");
        escribe("g2", g, "Buenas tardes, ¿qué zona le gusta?", ultimo(l, uno.id)); assertThat(para("CLIENTE")).singleElement().asString().contains(uno.nombre, "¿qué zona le gusta?"); assertThat(ver(l).reparto).isEqualTo("ATENDIDO");
        assertThat(enviados).filteredOn(x -> x.para.equals("ASESOR")).allMatch(x -> x.telefono.equals(g)); assertThat(clientes.count()).isEqualTo(1);
    }
    @Test void elBotonViejoDeOtroAsesorNoAceptaPorElNuevo() throws Exception {
        String g = "7770005555"; jdbc.update("update ajuste set valor=? where clave='guardia_telefono'", g); asesor("Otro Más", "7770000077");
        dice("m1", "Hola"); envia(); Lead l = leads.findAll().getFirst(); Long primero = l.asesorId; String viejo = ultimo(l, primero); corre(12);
        assertThat(ver(l).asesorId).isNotEqualTo(primero); enviados.clear(); responde("g1", g, "acepto:" + l.id, viejo); assertThat(ver(l).reparto).isEqualTo("AVISADO"); assertThat(para("ASESOR").getFirst()).contains("ya no está contigo");
    }
    @Test void sinTelefonoDeGuardiaNoSeUsaElPersonalYDireccionSeEntera() throws Exception {
        jdbc.update("update ajuste set valor='-' where clave='guardia_telefono'"); dice("m1", "Hola"); envia();
        assertThat(para("ASESOR")).isEmpty(); assertThat(faltas.count()).isZero(); assertThat(alertas.findAll()).anyMatch(x -> x.tipo.equals("SIN_TELEFONO_DE_GUARDIA") && x.urgente);
    }
    @Test void conVariosClientesNoAdivinaAQuienVa() throws Exception {
        dice("m1", "Hola"); envia(); Lead l = leads.findAll().getFirst(); Asesor a = asesores.findById(l.asesorId).orElseThrow(); toca("b1", a.telefono, "acepto:" + l.id);
        Lead otro = llega("7771110077", "Busco terreno", null); jdbc.update("update lead set asesor_id = ?, reparto = 'ACEPTADO', reloj_en = ?, aceptado_en = ? where id = ?", a.id, java.sql.Timestamp.from(reloj.t), java.sql.Timestamp.from(reloj.t), otro.id); envia(); enviados.clear();
        escribe("a1", a.telefono, "¿Cuándo lo visitamos?", null); assertThat(para("CLIENTE")).isEmpty(); assertThat(para("ASESOR")).singleElement().asString().contains("varios clientes");
        String wa = salidas.findAll().stream().filter(x -> x.para.equals("ASESOR") && l.id.equals(x.leadId) && x.waId != null).findFirst().orElseThrow().waId; enviados.clear();
        escribe("a2", a.telefono, "¿Cuándo lo visitamos?", wa); assertThat(enviados.stream().filter(x -> x.para.equals("CLIENTE"))).singleElement().satisfies(x -> assertThat(x.leadId).isEqualTo(l.id));
        jdbc.update("update cliente set ultimo_entrante_en = ? where id = ?", java.sql.Timestamp.from(reloj.t.minusSeconds(90000)), l.clienteId); enviados.clear(); escribe("a3", a.telefono, "¿Sigue interesado?", wa); assertThat(para("CLIENTE")).isEmpty(); assertThat(para("ASESOR").getFirst()).contains("24 horas");
    }
    @Test void laBajaSeEntiendeConCortesiaYNoSeConfundeConOtraBusqueda() {
        for (String x : List.of("BAJA", "BAJA por favor", "¡BAJA!", "Buenas tardes, no me escriban, gracias", "🎤 Baja", "ya no me manden mensajes", "no me manden más", "Ya no me envíen nada, por favor", "quiero darme de baja", "Ya no quiero que me escriban", "No me vuelvan a escribir", "No me escriba más", "Deje de escribirme", "Ya no me interesa, no me escriban", "Quítenme de su lista", "No quiero más mensajes", "Por favor ya no me mande mensajes")) assertThat(Lectura.de(x).baja()).as(x).isTrue();
        for (String x : List.of("ya no me manden casas en Jiutepec, mejor Cuernavaca", "¿el precio baja?", "busco en planta baja", "no me manden más de tres opciones", "no quiero que me contacten por teléfono, mejor por aquí", "no me escribas por aquí, márcame", "Hola", "")) assertThat(Lectura.de(x).baja()).as(x).isFalse();
    }
    @Test void elSeguimientoCuentaDesdeQueTerminaLaVisitaYAlDuenoNoSeLeEscribe() throws Exception {
        dice("m1", "Hola"); Lead l = leads.findAll().getFirst(); Cita c = citas.proponer(l.id, java.time.LocalDateTime.parse("2026-12-17T16:15").atZone(com.jlprime.api.reparto.Horario.ZONA).toInstant(), "Oficina");
        for (String q : List.of("cliente", "asesor", "acceso")) citas.cambiar(c.id, q, "x"); a("2026-12-17T17:01"); citas.reporte(c.id, "Le gustó", "x"); a("2026-12-17T18:59"); citas.vuelta(); assertThat(citasRepo.findById(c.id).orElseThrow().seguimiento).isFalse();
        jdbc.update("update lead set tipo = 'VENDEDOR'"); a("2026-12-17T19:00"); citas.vuelta(); assertThat(citasRepo.findById(c.id).orElseThrow().seguimiento).isFalse(); jdbc.update("update lead set tipo = 'COMPRADOR'"); citas.vuelta(); assertThat(citasRepo.findById(c.id).orElseThrow().seguimiento).isTrue();
    }
}
