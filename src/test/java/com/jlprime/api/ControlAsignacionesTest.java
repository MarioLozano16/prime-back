package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.asignacion.Decisor.Lazo;
import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Destino21;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.*;

/** Supervisión de 21Online con personas ficticias. El ejecutor de aquí es simulado: el de verdad no existe. */
@TestPropertySource(properties = {"jlprime.asignacion.ejecucion=true", "jlprime.asignacion.zernio-secreto=secreto-de-prueba"})
class ControlAsignacionesTest extends Base {
    @Autowired Supervision supervision; @Autowired Relaciones relaciones; @Autowired Control control; @Autowired Ejecutor ejecutor; @Autowired Aplicador21 aplicador; @MockitoBean Destino21 destino; @MockitoSpyBean Espejo21 espejo; @Autowired com.jlprime.api.reparto.Datos d; Asesor ana, beto, caro;
    static final String T = "7771110001";
    @BeforeEach void arma() {
        jdbc.execute("truncate espejo21, espejo21_cambio, asignacion, zernio_evento, anuncio, entrada21, asignacion_cambio, c21_consumo, asesor_reparto restart identity cascade"); jdbc.update("update asignacion_control set valor = case clave when 'sombra_desde' then '-' when 'caducidad_minutos' then '120' when 'api_mes' then '100000' when 'modo' then 'DESACTIVADO' when 'autorizacion' then '-' when 'operaciones' then '-' else 'no' end");
        ana = persona("m1", "Ana Uno", "7770000001"); beto = persona("m2", "Beto Dos", "7770000002"); caro = persona("m3", "Caro Tres", "7770000003"); guardia(caro, "2026-12-16"); Propiedad p = propiedad("700001--656", beto); assertThat(p.id).isNotNull(); when(destino.falta()).thenReturn(null);
    }
    Asesor persona(String k, String nombre, String tel) { Asesor a = asesor(nombre, tel); a.externoId = k; a.estado = "APAGADO"; a.recibe = false; guarda("Member", k, "{\"MemberKey\":\"" + k + "\",\"MemberFullName\":\"" + nombre + "\",\"MemberStatus\":\"Active\"}", "2026-01-01T00:00:00Z"); return asesores.save(a); }
    void guarda(String tipo, String k, String datos, String modificado) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?::timestamptz, ?) on conflict (tipo, llave) do update set datos = excluded.datos, modificado = excluded.modificado, visto_en = excluded.visto_en", tipo, k, datos, modificado, java.sql.Timestamp.from(reloj.t)); }
    static String j(String s) { return s == null ? "null" : "\"" + s + "\""; }
    void lead(String k, String de, String tel, String casa, String entro, String mod, String etapa, String medio) { guarda("Lead", k, "{\"LeadKey\":\"" + k + "\",\"FirstName\":\"Cliente\",\"Phones\":[{\"number\":\"+521" + tel + "\"}],\"Stage\":\"" + etapa + "\",\"AssignedMemberKey\":" + j(de) + ",\"InterestListingKey\":" + j(casa) + ",\"ContactMedium\":\"" + medio + "\",\"OriginalEntryTimestamp\":\"" + entro + "\"}", mod); }
    void lead(String k, String de, String casa) { lead(k, de, T, casa, "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", "Portal X"); }
    void cliente(String k, String de, String entro, String mod) { guarda("Client", k, "{\"ClientKey\":\"" + k + "\",\"PrimaryMemberKey\":" + j(de) + ",\"Phones\":[{\"number\":\"" + T + "\"}],\"OriginalEntryTimestamp\":\"" + entro + "\"}", mod); }
    Map<String, Object> caso(String k) { return jdbc.queryForMap("select * from asignacion where lead_key = ?", k); }
    Map<String, Object> evalua(String k) { supervision.evaluar(k); return caso(k); }
    void prende() { control.cambiar("sombra", "si", "prueba", "Dirección"); }
    Relaciones.Previa antes(String propio) { return relaciones.antes("52" + T, Instant.parse("2026-12-16T16:00:00Z"), propio, 365); }
    void dijo(String clave, String dudas) { jdbc.update("insert into zernio_evento(id, tipo, conversacion, telefono, clave, origen, dudas, dicho_en, recibido_en) values ('e" + UUID.randomUUID() + "', 'message.received', 'c', ?, ?, 'MENSAJE', ?, '2026-12-16T16:00:00Z', now())", T, clave, dudas); }

    // ---- Quién lo atendía antes
    @Test void elPropioProspectoYElClienteQueNacioConElNoPruebanNada() { lead("l1", "m1", null); cliente("c1", "m1", "2026-12-16T15:59:50Z", "2026-12-16T16:00:05Z"); assertThat(antes("l1").lazo()).isEqualTo(Lazo.NINGUNO); assertThat(antes("l1").conoce()).isTrue(); }
    @Test void unClienteDeAntesSiPrueba() { cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); lead("l1", "m3", null); assertThat(antes("l1")).satisfies(r -> { assertThat(r.lazo()).isEqualTo(Lazo.VIGENTE); assertThat(r.miembro()).isEqualTo("m1"); }); }
    @Test void siElClienteCambioDespuesDeLlegarNoSePuedeSaber() { cliente("c1", "m3", "2026-06-01T10:00:00Z", "2026-12-16T16:00:05Z"); jdbc.update("update espejo21 set visto_desde = '2026-12-16T17:00:00Z' where tipo = 'Client'"); lead("l1", "m3", null); assertThat(antes("l1").lazo()).isEqualTo(Lazo.INSUFICIENTE); }
    @Test void siSalviaYaLoConociaRecuerdaAQuienTenia() {
        cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); jdbc.update("update espejo21 set visto_desde = '2026-11-02T00:00:00Z' where tipo = 'Client'"); lead("l1", "m3", null); cliente("c1", "m3", "2026-06-01T10:00:00Z", "2026-12-16T16:00:05Z");
        assertThat(antes("l1")).satisfies(r -> { assertThat(r.lazo()).isEqualTo(Lazo.VIGENTE); assertThat(r.miembro()).isEqualTo("m1"); });
    }
    @Test void masDeDoceMesesVenceYUnProspectoCerradoNoCuenta() { cliente("c1", "m1", "2025-01-01T10:00:00Z", "2025-02-01T10:00:00Z"); assertThat(antes(null).lazo()).isEqualTo(Lazo.VENCIDO); jdbc.update("delete from espejo21 where tipo = 'Client'"); lead("l0", "m1", T, null, "2026-11-01T10:00:00Z", "2026-11-02T10:00:00Z", "Cerrado Perdido", "WhatsApp"); assertThat(antes(null).lazo()).isEqualTo(Lazo.NINGUNO); }
    @Test void elProspectoAbiertoMasRecienteGanaYSeDiceQuienMas() { lead("l0", "m1", T, null, "2026-10-01T10:00:00Z", "2026-10-02T10:00:00Z", "Contactado", "WhatsApp"); lead("l2", "m2", T, null, "2026-11-01T10:00:00Z", "2026-11-02T10:00:00Z", "Contactado", "WhatsApp"); assertThat(antes("l1")).satisfies(r -> { assertThat(r.miembro()).isEqualTo("m2"); assertThat(r.otros()).containsExactly("m1"); }); }
    @Test void unTelefonoEnDosClientesDeAsesoresDistintosSeRevisa() { cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-07-01T10:00:00Z"); cliente("c2", "m2", "2026-06-01T10:00:00Z", "2026-07-01T10:00:00Z"); assertThat(antes(null).lazo()).isEqualTo(Lazo.INSUFICIENTE); }
    @Test void elMotorNoTomaComoSuyoAlQueSeLoAcabaDeDar21Online() {
        for (Asesor a : List.of(ana, beto, caro)) { a.estado = "ACTIVO"; a.recibe = true; asesores.save(a); } lead("l1", "m1", null); jdbc.update("insert into cartera values (?, ?, now())", T, ana.id); assertThat(de(llega(T, "Hola", null))).as("le toca a la guardia").isEqualTo("Caro Tres");
    }

    @Test void onceDoceYTreceMesesYElAjusteMandaTambienAqui() {
        Instant llego = Instant.parse("2026-12-16T16:00:00Z"); int doce = d.diasDeCartera(llego); assertThat(doce).as("lo mismo de siempre").isEqualTo(365);
        for (var x : Map.of("2026-01-16T16:00:00Z", Lazo.VIGENTE, "2025-12-16T16:00:00Z", Lazo.VIGENTE, "2025-12-16T15:59:59Z", Lazo.VENCIDO, "2025-11-16T16:00:00Z", Lazo.VENCIDO).entrySet()) { cliente("c1", "m1", "2024-01-01T10:00:00Z", x.getKey()); assertThat(relaciones.antes(T, llego, null, doce).lazo()).as(x.getKey()).isEqualTo(x.getValue()); }
        cliente("c1", "m1", "2024-01-01T10:00:00Z", "2025-11-16T16:00:00Z"); dijo(null, null); lead("l1", "m3", null); assertThat(evalua("l1")).containsEntry("toca_key", "m3"); jdbc.update("update ajuste set valor = '14' where clave = 'cartera_meses'"); assertThat(evalua("l1")).containsEntry("toca_key", "m1").containsEntry("regla", "SU_ASESOR");
    }
    @Test void unProspectoAbiertoDeAntesProtegePorSuUltimoMovimiento() { lead("l0", "m1", T, null, "2024-01-01T10:00:00Z", "2026-11-01T10:00:00Z", "Contactado", "WhatsApp"); assertThat(antes("l1")).satisfies(r -> { assertThat(r.lazo()).isEqualTo(Lazo.VIGENTE); assertThat(r.miembro()).isEqualTo("m1"); }); }
    @Test void loFusionadoNoCuentaYSinFechaNoSeAdivina() {
        cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-07-01T10:00:00Z"); cliente("c2", "m2", "2026-06-01T10:00:00Z", "2026-07-01T10:00:00Z"); jdbc.update("update espejo21 set retirado_en = now() where llave = 'c2'"); assertThat(antes(null)).satisfies(r -> { assertThat(r.lazo()).isEqualTo(Lazo.VIGENTE); assertThat(r.miembro()).isEqualTo("m1"); });
        jdbc.update("update espejo21 set datos = datos - 'OriginalEntryTimestamp' where llave = 'c1'"); assertThat(antes(null).lazo()).isEqualTo(Lazo.INSUFICIENTE);
    }
    @Test void siQuienLoAtendiaSeFueDeLaOficinaDecideUnaPersona() {
        cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); jdbc.update("update espejo21 set datos = jsonb_set(datos, '{MemberStatus}', '\"Inactive\"') where llave = 'm1'"); lead("l1", "m3", null); dijo(null, null); assertThat(evalua("l1")).containsEntry("regla", "SU_ASESOR_NO_RECIBE").containsEntry("estado", "REQUIERE_REVISION");
    }

    // ---- Propiedad de interés
    @Test void si21OnlineCambiaLaPropiedadAquiTambienPeroNoPisaLaDelCliente() {
        doReturn(true).when(espejo).listo(any()); Propiedad otra = propiedad("700002--656", ana); guarda("Property", "700001", "{\"ListingKey\":\"700001\"}", "2026-01-01T00:00:00Z"); lead("l1", "m1", "700001"); aplicador.aplicar(espejo); Lead l = leads.findAll().getFirst(); Long primera = l.propiedadId; assertThat(primera).isNotNull();
        lead("l1", "m1", "700002"); aplicador.aplicar(espejo); assertThat(ver(l).propiedadId).isEqualTo(otra.id); Lead x = ver(l); x.propiedadId = primera; leads.save(x); propiedad("700003--656", beto); lead("l1", "m1", "700003"); aplicador.aplicar(espejo); assertThat(ver(l).propiedadId).as("lo que dijo el cliente se queda").isEqualTo(primera);
    }

    // ---- Comparación
    @Test void nadaCorreSiNadieLoEnciende() { lead("l1", "m2", "700001"); supervision.vuelta(); assertThat(jdbc.queryForObject("select count(*) from asignacion", Integer.class)).isZero(); verify(espejo, never()).prospectos(); }
    @Test void alEncenderSoloMiraLoQueLlegaDespues() { lead("l0", "m2", "700001"); pasan(60); prende(); lead("l1", "m2", T, "700001", reloj.t.plusSeconds(5).toString(), reloj.t.toString(), "Nuevo", "Portal X"); lead("l2", "m2", "7771110009", "700001", reloj.t.plusSeconds(5).toString(), reloj.t.toString(), "Nuevo", "Manual"); assertThat(supervision.revisar()).isEqualTo(1); assertThat(supervision.revisar()).as("sin cambios no repite").isZero(); }
    @Test void diceSiAcertoYNuncaDuplica() { lead("l1", "m2", "700001"); evalua("l1"); assertThat(evalua("l1")).containsEntry("estado", "ASIGNACION_CORRECTA").containsEntry("acerto", true).containsEntry("regla", "CAPTADOR"); assertThat(jdbc.queryForObject("select count(*) from asignacion", Integer.class)).isEqualTo(1); assertThat(jdbc.queryForObject("select count(*) from asignacion_evento where tipo = 'DECISION'", Integer.class)).isEqualTo(1); }
    @Test void siLeTocabaAlCaptadorLoDiceYRecuerdaElErrorAunqueSeCorrija() {
        lead("l1", "m3", "700001"); assertThat(evalua("l1")).containsEntry("estado", "EJECUCION_NO_DISPONIBLE").containsEntry("acerto", false).containsEntry("toca_key", "m2"); lead("l1", "m2", "700001");
        assertThat(evalua("l1")).containsEntry("estado", "RESPONSABLE_CONFIRMADO").containsEntry("acerto", false).containsEntry("inicial_key", "m3").containsEntry("actual_key", "m2"); assertThat(evalua("l1")).containsEntry("estado", "RESPONSABLE_CONFIRMADO");
    }
    @Test void siAlguienLoPasaAOtraPersonaSeRespeta() { lead("l1", "m3", "700001"); evalua("l1"); lead("l1", "m1", "700001"); assertThat(evalua("l1")).containsEntry("estado", "CAMBIO_RESPONSABLE_DETECTADO").hasEntrySatisfying("detalle", x -> assertThat(x).asString().contains("No se sabe si fue una persona")); assertThat(evalua("l1")).containsEntry("estado", "CAMBIO_RESPONSABLE_DETECTADO"); }
    @Test void sinVerElMensajeNoAcusaANadie() { lead("l1", "m1", null); assertThat(evalua("l1")).containsEntry("estado", "INFORMACION_INSUFICIENTE").containsEntry("acerto", null).containsEntry("toca_key", "m3"); }
    @Test void conElAvisoDeZernioYaSeSabe() { lead("l1", "m3", null); evalua("l1"); dijo("700001", null); assertThat(evalua("l1")).containsEntry("toca_key", "m2").containsEntry("acerto", false).containsEntry("estado", "EJECUCION_NO_DISPONIBLE"); }
    @Test void siEscribioSinPedirPropiedadLaGuardiaEsCorrecta() { lead("l1", "m3", null); dijo(null, null); assertThat(evalua("l1")).containsEntry("estado", "ASIGNACION_CORRECTA").containsEntry("acerto", true); }
    @Test void siElAvisoLlegaDespuesSeVuelveADecidir() {
        prende(); jdbc.update("update asignacion_control set valor = '2026-12-16T15:00:00Z' where clave = 'sombra_desde'"); lead("l1", "m3", null); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("estado", "INFORMACION_INSUFICIENTE"); dijo(null, "No traía texto"); assertThat(supervision.revisar()).as("no aporta nada").isZero();
        dijo(null, null); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("estado", "ASIGNACION_CORRECTA"); dijo("700001", null); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m2"); assertThat(supervision.revisar()).isZero();
    }
    @Test void loQueSeBorraOSeFusionaSaleDePendientesYPuedeVolver() {
        prende(); jdbc.update("update asignacion_control set valor = '2026-12-16T15:00:00Z' where clave = 'sombra_desde'"); lead("l1", "m3", "700001"); supervision.revisar(); assertThat(caso("l1")).containsEntry("estado", "EJECUCION_NO_DISPONIBLE");
        jdbc.update("update espejo21 set retirado_en = now() where llave = 'l1'"); supervision.revisar(); assertThat(caso("l1")).containsEntry("estado", "CANCELADO"); jdbc.update("update espejo21 set retirado_en = null where llave = 'l1'"); supervision.revisar(); assertThat(caso("l1")).containsEntry("estado", "EJECUCION_NO_DISPONIBLE");
    }
    @Test void variasRevisionesALaVezDejanUnSoloCaso() throws Exception { lead("l1", "m3", "700001"); try (var x = java.util.concurrent.Executors.newFixedThreadPool(4)) { for (var f : x.invokeAll(Collections.nCopies(8, () -> { supervision.evaluar("l1"); return null; }))) f.get(); } assertThat(jdbc.queryForObject("select count(*) from asignacion", Integer.class)).isEqualTo(1); assertThat(jdbc.queryForObject("select count(*) from asignacion_evento where tipo = 'DETECTADO'", Integer.class)).isEqualTo(1); }
    @Test void sinTelefonoNoSeAfirmaNada() { lead("l1", "m3", null, "700001", "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", "Portal X"); assertThat(evalua("l1")).containsEntry("estado", "INFORMACION_INSUFICIENTE").containsEntry("acerto", null); }
    @Test void elAvisoPuedeLlegarAntesQueElProspecto() { dijo("700001", null); lead("l1", "m3", null); assertThat(evalua("l1")).containsEntry("toca_key", "m2").containsEntry("acerto", false); }
    @Test void antesDeAbrirFestivoYDomingo() {
        guardia(ana, "2026-12-20"); guardia(caro, "2026-12-26"); dijo(null, null); lead("l1", "m3", T, null, "2026-12-16T13:00:00Z", "2026-12-16T13:00:00Z", "Nuevo", "WhatsApp"); lead("l2", "m3", "7771110002", null, "2026-12-25T18:00:00Z", "2026-12-25T18:00:00Z", "Nuevo", "WhatsApp"); lead("l3", "m1", "7771110003", null, "2026-12-20T17:00:00Z", "2026-12-20T17:00:00Z", "Nuevo", "WhatsApp");
        assertThat(evalua("l1")).as("a las 7:00 cuenta la guardia de ese día").containsEntry("toca_key", "m3"); assertThat(evalua("l2")).as("el 25 no se reparte: cuenta la del 26").containsEntry("toca_key", "m3"); assertThat(evalua("l3")).containsEntry("toca_key", "m1");
    }
    @Test void siElClienteYElRegistroDicenPropiedadesDistintasSeRevisa() { propiedad("700002--656", ana); lead("l1", "m2", "700001"); dijo("700002", null); assertThat(evalua("l1")).containsEntry("regla", "PROPIEDAD_AMBIGUA").containsEntry("acerto", null); supervision.corregir((Long) caso("l1").get("id"), "700002", "Lo dijo por teléfono", "Oficina"); assertThat(caso("l1")).containsEntry("toca_key", "m1"); }
    @Test void ausenteODadoDeBajaNoSeProponeYLaCuentaApagadaEnSalviaNoImporta() {
        lead("l1", "m3", "700001"); jdbc.update("insert into asesor_reparto values (?, null, '2026-12-15', '2026-12-17', 'Vacaciones', 'Oficina', now())", beto.id); assertThat(evalua("l1")).containsEntry("toca_key", "m3").containsEntry("acerto", true); jdbc.update("delete from asesor_reparto"); assertThat(evalua("l1")).containsEntry("toca_key", "m2");
        jdbc.update("update espejo21 set datos = jsonb_set(datos, '{MemberStatus}', '\"Inactive\"') where llave = 'm2'"); assertThat(evalua("l1")).containsEntry("toca_key", "m3");
    }
    @Test void sinGuardiasCapturadasEseDiaNoInventa() { jdbc.update("delete from guardia"); lead("l1", "m1", null); dijo(null, null); assertThat(evalua("l1")).containsEntry("regla", "SIN_CALENDARIO").containsEntry("acerto", null); assertThat(supervision.sinGuardia()).isNotEmpty(); }
    @Test void deNocheMiraLaGuardiaDelDiaSiguiente() { guardia(ana, "2026-12-17"); lead("l1", "m1", T, null, "2026-12-17T03:00:00Z", "2026-12-17T03:00:00Z", "Nuevo", "WhatsApp"); jdbc.update("insert into zernio_evento(id, tipo, conversacion, telefono, clave, origen, dudas, dicho_en, recibido_en) values ('n', 'message.received', 'c', ?, null, null, null, '2026-12-17T03:00:00Z', now())", T); assertThat(evalua("l1")).containsEntry("toca_key", "m1"); }

    // ---- Por qué llegó así
    /** Otro prospecto: nada de lo anterior cuenta. */
    void otro() { jdbc.update("delete from espejo21 where tipo = 'Lead'"); jdbc.execute("truncate asignacion, espejo21_cambio cascade"); }
    void llego(String medio, String de, String casa) { lead("l1", de, T, casa, "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", medio); evalua("l1"); }
    void explica(String clase, String propiedad, String porque) { assertThat(caso("l1")).containsEntry("clase", clase).containsEntry("propiedad_estado", propiedad).hasEntrySatisfying("porque", x -> assertThat(x).asString().contains(porque)); }
    @Test void distingueLasAsignacionesCorrectas() {
        llego("Portal X", "m2", "700001"); explica("CORRECTA_CAPTADOR", "VINCULADA_21", "Captó"); otro(); dijo(null, null); llego("WhatsApp", "m3", null); explica("CORRECTA_GUARDIA", "SIN_PROPIEDAD", "guardia");
    }
    @Test void aQuienYaTeniaAsesoraSeLoDanBienSiLlegoConElla() { cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); dijo(null, null); llego("WhatsApp", "m1", null); explica("CORRECTA_CLIENTE", "SIN_PROPIEDAD", "Ya es su cliente"); }
    @Test void seguirSuConfiguracionNoEsErrorDe21Online() {
        llego("WhatsApp", "m3", "700001"); assertThat(caso("l1")).containsEntry("acerto", false); explica("DIFERENCIA_POLITICA", "VINCULADA_21", "Contacto"); llego("Portal X", "m3", "700001"); explica("POR_ACLARAR", "VINCULADA_21", "¿Por qué se asignó así?");
        jdbc.update("insert into asesor_reparto values (?, null, '2026-12-15', '2026-12-17', 'Vacaciones', 'Oficina', now())", beto.id); otro(); llego("Portal X", "m2", "700001"); explica("DIFERENCIA_POLITICA", "VINCULADA_21", "Ausente en esa fecha");
    }
    @Test void loQueSoloSabeSalviaSeDiceYLigarlaDespuesNoCambiaElMotivo() { dijo("700001", null); llego("WhatsApp", "m3", null); explica("DIFERENCIA_POLITICA", "SOLO_SALVIA", "no tenía la propiedad ligada"); llego("WhatsApp", "m3", "700001"); explica("DIFERENCIA_POLITICA", "VINCULADA_21", "no tenía la propiedad ligada"); }
    @Test void elMotivoDependeDeComoEstaba21OnlineEseDia() {
        cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); llego("WhatsApp", "m3", null); dijo(null, null); evalua("l1"); explica("DIFERENCIA_POLITICA", "SIN_PROPIEDAD", "sin ver si ya tenía asesora");
        control.cambiar("reparto_nuevo", "si", "Se cambió en 21Online", "Dirección"); assertThat(control.repartoNuevo(reloj.t)).isTrue(); assertThat(control.repartoNuevo(reloj.t.minusSeconds(60))).as("antes del cambio seguía igual").isFalse(); evalua("l1"); explica("POR_ACLARAR", "SIN_PROPIEDAD", "su asesora");
    }
    @Test void sinAsesoraTambienSeRevisa() { llego("Portal X", null, "700001"); assertThat(caso("l1")).as("recién llegado: se espera").containsEntry("estado", "INFORMACION_INSUFICIENTE").containsEntry("acerto", null).containsEntry("toca_key", "m2"); pasan(130); assertThat(evalua("l1")).as("no tener asesora no es haberse equivocado de asesora").containsEntry("estado", "EJECUCION_NO_DISPONIBLE").containsEntry("acerto", null); explica("INTERVENCION", "VINCULADA_21", "no tiene asesora"); }
    @Test void loQueNoSeSabeNoSeClasificaComoDiferencia() { llego("WhatsApp", "m1", null); explica("SIN_INFORMACION", "SIN_PROPIEDAD", "No se ve"); }
    @Test void unAnuncioSeLigaUnaVezYSeVuelveADecidir() throws Exception {
        prende(); jdbc.update("update asignacion_control set valor = '2026-12-16T15:00:00Z' where clave = 'sombra_desde'"); lead("l1", "m3", T, null, "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", "WhatsApp");
        zernio("a", mensaje("Info", ",\"metadata\":{\"referral\":{\"headline\":\"Casa bonita\",\"source_id\":\"120001\"}}"), "secreto-de-prueba", reloj.t); supervision.revisar(); explica("SIN_INFORMACION", "SIN_PROPIEDAD", "No se ve");
        web.perform(get("/api/v1/asignaciones/anuncios").with(como("OFICINA", false))).andExpect(jsonPath("$[0].id").value("120001")).andExpect(jsonPath("$[0].nombre").value("Casa bonita")).andExpect(jsonPath("$[0].propiedad").isEmpty());
        for (String[] x : new String[][]{{"999", "700001"}, {"120001", "no-existe"}}) web.perform(put("/api/v1/asignaciones/anuncios/" + x[0]).with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"clave\":\"" + x[1] + "\"}")).andExpect(status().is4xxClientError());
        web.perform(put("/api/v1/asignaciones/anuncios/120001").with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"clave\":\"700001--656\"}")).andExpect(status().isOk()); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m2"); explica("DIFERENCIA_POLITICA", "SOLO_SALVIA", "solo Salvia"); assertThat(supervision.revisar()).isZero();
    }
    @Test void unAnuncioDeVariasNoAtribuyeYElProductoSi() throws Exception {
        zernio("a", mensaje("Info", ",\"metadata\":{\"ad\":{\"platformPostId\":\"88\",\"campaignName\":\"Campaña QA\"},\"referral\":{\"headline\":\"Casas\"}}"), "secreto-de-prueba", reloj.t);
        web.perform(put("/api/v1/asignaciones/anuncios/88").with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"clave\":\"\"}")).andExpect(status().isOk());
        web.perform(get("/api/v1/asignaciones/anuncios").with(como("OFICINA", false))).andExpect(jsonPath("$[0].campana").value("Campaña QA")).andExpect(jsonPath("$[0].revisado").value(true)).andExpect(jsonPath("$[0].propiedad").isEmpty()); llego("WhatsApp", "m3", null); explica("SIN_INFORMACION", "SIN_PROPIEDAD", "No se ve");
        zernio("b", mensaje("Info", ",\"metadata\":{\"referredProduct\":{\"product_retailer_id\":\"700001\"}}"), "secreto-de-prueba", reloj.t); assertThat(evalua("l1")).containsEntry("toca_key", "m2").containsEntry("propiedad_de", "La tocó en el catálogo de WhatsApp");
        zernio("c", mensaje("Info", ",\"metadata\":{\"referredProduct\":{\"product_retailer_id\":\"taza-9\"}}"), "secreto-de-prueba", reloj.t); assertThat(jdbc.queryForObject("select dudas from zernio_evento where id = 'c'", String.class)).contains("no está en el inventario");
    }
    void anuncio(String id, String cuerpo, int espera) throws Exception { web.perform(put("/api/v1/asignaciones/anuncios/" + id).with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cuerpo)).andExpect(status().is(espera)); }
    @Test void unAnuncioDeVariasQuedaAmbiguoYLasFechasCuentan() throws Exception {
        propiedad("700002--656", ana); zernio("a", mensaje("Info", ",\"metadata\":{\"referral\":{\"source_id\":\"77\",\"source_url\":\"https://fb.me/abc\"}}"), "secreto-de-prueba", reloj.t); llego("WhatsApp", "m3", null); explica("SIN_INFORMACION", "SIN_PROPIEDAD", "No se ve");
        anuncio("77", "{\"claves\":[\"700001\",\"700002\"]}", 200); assertThat(evalua("l1")).containsEntry("regla", "PROPIEDAD_AMBIGUA").containsEntry("propiedad_id", null).containsEntry("toca_key", null); assertThat(caso("l1").get("detalle").toString() + caso("l1").get("decision")).contains("700001, 700002");
        web.perform(get("/api/v1/asignaciones/anuncios").with(como("OFICINA", false))).andExpect(jsonPath("$[0].varias").value("700001--656,700002--656")).andExpect(jsonPath("$[0].propiedad").isEmpty()).andExpect(jsonPath("$[0].plataforma").value("Facebook")).andExpect(jsonPath("$[0].retiradas").isEmpty()).andExpect(jsonPath("$[0].sin_uso").value(false));
        anuncio("77", "{\"claves\":[\"700001\"],\"desde\":\"2026-12-01\",\"hasta\":\"2026-12-15\"}", 200); assertThat(evalua("l1")).as("escribió cuando ya no valía").containsEntry("propiedad_id", null); assertThat(jdbc.queryForObject("select count(*) from anuncio_propiedad", Integer.class)).isZero();
        anuncio("77", "{\"claves\":[\"700001\"],\"plataforma\":\"Instagram\",\"desde\":\"2026-12-16\",\"hasta\":\"2026-12-16\"}", 200); assertThat(evalua("l1")).as("los dos días cuentan").containsEntry("toca_key", "m2"); anuncio("77", "{\"clave\":\"\",\"desde\":\"2026-12-16\",\"hasta\":\"2026-12-01\"}", 400); anuncio("77", "{}", 400);
        web.perform(get("/api/v1/asignaciones/anuncios/demanda").with(como("OFICINA", false))).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].clave").value("700001--656")).andExpect(jsonPath("$[0].personas").value(1)).andExpect(jsonPath("$[0].por_anuncio").value(1)).andExpect(jsonPath("$[0].anuncios").value(1)).andExpect(jsonPath("$[0].prospectos").value(0));
        jdbc.update("update propiedad set estado = 'CERRADA' where clave = '700001--656'"); pasan(60 * 24 * 70); web.perform(get("/api/v1/asignaciones/anuncios").with(como("OFICINA", false))).andExpect(jsonPath("$[0].retiradas").value("700001--656")).andExpect(jsonPath("$[0].sin_uso").value(true)).andExpect(jsonPath("$[0].vencido").value(true)).andExpect(jsonPath("$[0].plataforma").value("Instagram"));
    }
    @Test void delAnuncioCuentaPrimeroElIdentificadorDeZernio() throws Exception { zernio("a", mensaje("Info", ",\"metadata\":{\"ad\":{\"adId\":\"120002\",\"name\":\"Anuncio QA\"},\"referral\":{\"source_id\":\"9\"}}"), "secreto-de-prueba", reloj.t); assertThat(jdbc.queryForMap("select anuncio, anuncio_nombre from zernio_evento")).containsEntry("anuncio", "120002").containsEntry("anuncio_nombre", "Anuncio QA"); }

    // ---- Interruptores
    @Test void laEmergenciaGanaYTodoQuedaAnotado() { prende(); control.cambiar("emergencia", "si", "algo raro", "Dirección"); assertThat(control.activo("sombra")).isFalse(); assertThat(ejecutor.falta()).contains("emergencia"); assertThat(jdbc.queryForList("select quien from asignacion_cambio where motivo = 'algo raro'")).hasSize(1); assertThatThrownBy(() -> control.cambiar("sombra", "quizá", "x", "x")).isInstanceOf(IllegalArgumentException.class); }
    @Test void elCarrilRapidoSeDetieneAlOchentaPorCiento() { control.cambiar("prioritario", "si", "x", "D"); control.cambiar("api_mes", "10", "x", "D"); jdbc.update("insert into c21_consumo values ('2026-12-03', 8)"); supervision.vuelta(); verify(espejo, never()).prospectos(); jdbc.update("update c21_consumo set lecturas = 7"); doNothing().when(espejo).prospectos(); supervision.vuelta(); verify(espejo).prospectos(); }

    // ---- Ejecutor simulado
    void corrige(String modo) { jdbc.update("update asignacion_control set valor = ? where clave = 'modo'", modo); }
    long porAsignar() { corrige("APROBACION"); lead("l1", "m3", "700001"); return (Long) evalua("l1").get("id"); }
    Destino21.Expediente exp(Asesor a, boolean atiende) { return new Destino21.Expediente("l1", T, a.id, a.nombre, atiende, List.of()); }
    @Test void ordenaUnaVezYSoloDaPorHechoLoQue21OnlineConfirma() { long id = porAsignar(); when(destino.buscar(any())).thenReturn(List.of(exp(caro, false)), List.of(exp(beto, false))); ejecutor.ordenar(id, "D"); ejecutor.vuelta(); assertThat(caso("l1")).containsEntry("estado", "RESPONSABLE_CONFIRMADO"); verify(destino, times(1)).asignar(eq("l1"), any(), esBeto()); assertThatThrownBy(() -> ejecutor.ordenar(id, "D")).hasMessageContaining("ya no está pendiente"); }
    Asesor esBeto() { return argThat(a -> a != null && a.id.equals(beto.id)); }
    @Test void siNoSeSabeQuePasoCompruebaPeroNoRepite() { long id = porAsignar(); when(destino.buscar(any())).thenReturn(List.of(exp(caro, false))); doThrow(new Destino21.Error("se cortó", true)).when(destino).asignar(any(), any(), any()); ejecutor.ordenar(id, "D"); for (int i = 0; i < 12; i++) { ejecutor.vuelta(); pasan(3); } verify(destino, times(1)).asignar(any(), any(), any()); assertThat(caso("l1")).containsEntry("estado", "ERROR_DEFINITIVO"); }
    @Test void siUnaPersonaSeAdelantoNoLaPisa() { long id = porAsignar(); when(destino.buscar(any())).thenReturn(List.of(exp(ana, false))); ejecutor.ordenar(id, "D"); ejecutor.vuelta(); verify(destino, never()).asignar(any(), any(), any()); assertThat(caso("l1")).containsEntry("estado", "CAMBIO_RESPONSABLE_DETECTADO"); }
    @Test void siYaLoAtiendenOPasoMuchoTiempoNoSeToca() { long id = porAsignar(); when(destino.buscar(any())).thenReturn(List.of(exp(caro, true))); ejecutor.ordenar(id, "D"); ejecutor.vuelta(); assertThat(caso("l1")).as("ya lo atienden: eso sí lo prueba").containsEntry("estado", "CAMBIO_MANUAL_CONFIRMADO"); jdbc.update("update asignacion set estado = 'EJECUCION_NO_DISPONIBLE', apartado_hasta = null"); ejecutor.ordenar(id, "D"); pasan(121); ejecutor.vuelta(); assertThat(caso("l1")).containsEntry("estado", "CANCELADO"); verify(destino, never()).asignar(any(), any(), any()); }
    @Test void unaCaidaAMediasSeVerificaNoSeRepite() { long id = porAsignar(); ejecutor.ordenar(id, "D"); jdbc.update("update asignacion set estado = 'ASIGNANDO', ejecuciones = 1, apartado_hasta = ?", java.sql.Timestamp.from(reloj.t.minusSeconds(1))); when(destino.buscar(any())).thenReturn(List.of(exp(beto, false))); ejecutor.vuelta(); assertThat(caso("l1")).containsEntry("estado", "RESPONSABLE_CONFIRMADO"); verify(destino, never()).asignar(any(), any(), any()); }
    @Test void apagadaOSinConexionNoOrdena() { lead("l1", "m3", "700001"); long id = (Long) evalua("l1").get("id"); assertThatThrownBy(() -> ejecutor.ordenar(id, "D")).hasMessageContaining("apagada"); corrige("APROBACION"); when(destino.falta()).thenReturn("no hay conexión"); assertThatThrownBy(() -> ejecutor.ordenar(id, "D")).hasMessage("no hay conexión"); assertThat(caso("l1")).containsEntry("estado", "EJECUCION_NO_DISPONIBLE"); }

    // ---- Zernio
    int zernio(String id, String cuerpo, String secreto, Instant hora) throws Exception { Mac h = Mac.getInstance("HmacSHA256"); h.init(new SecretKeySpec(secreto.getBytes(), "HmacSHA256")); String t = String.valueOf(hora.getEpochSecond()), f = Base64.getEncoder().encodeToString(h.doFinal((id + "." + t + "." + cuerpo).getBytes())); return web.perform(post("/api/v1/webhooks/zernio-prospectos").contentType(MediaType.APPLICATION_JSON).content(cuerpo).header("webhook-id", id).header("webhook-timestamp", t).header("webhook-signature", "v1," + f)).andReturn().getResponse().getStatus(); }
    static String mensaje(String texto, String extra) { return "{\"type\":\"message.received\",\"data\":{\"object\":{\"message\":" + j(texto) + ",\"createdAt\":\"2026-12-16T16:00:00Z\"},\"sender\":{\"phoneNumber\":\"+521" + T + "\"},\"conversation\":{\"id\":\"c1\"}" + extra + "}}"; }
    @Test void guardaLaClaveUnaVezYNuncaElMensaje() throws Exception {
        String m = mensaje("Hola, soy Persona Ficticia, me interesa la propiedad 700001", ""); assertThat(zernio("a", m, "secreto-de-prueba", reloj.t)).isEqualTo(204); assertThat(zernio("a", m, "secreto-de-prueba", reloj.t)).isEqualTo(204);
        assertThat(jdbc.queryForList("select * from zernio_evento")).singleElement().satisfies(x -> { assertThat(x).containsEntry("clave", "700001").containsEntry("telefono", T).containsEntry("dudas", null); assertThat(x.toString()).doesNotContain("Ficticia"); });
    }
    @Test void rechazaFirmaFalsaOVieja() throws Exception { String m = mensaje("Hola", ""); assertThat(zernio("a", m, "otro", reloj.t)).isEqualTo(401); assertThat(zernio("a", m, "secreto-de-prueba", reloj.t.minusSeconds(400))).isEqualTo(401); assertThat(jdbc.queryForObject("select count(*) from zernio_evento", Integer.class)).isZero(); }
    @Test void unAnuncioSinPropiedadQuedaEnDudaYUnaPalabraNoEsClave() throws Exception { zernio("a", mensaje("Quiero información de esta propiedad bonita", ",\"metadata\":{\"referral\":{\"headline\":\"Casas en venta\"}}"), "secreto-de-prueba", reloj.t); zernio("b", mensaje("Info", ",\"metadata\":{\"referral\":{\"headline\":\"Casa en Burgos clave 700001\"}}"), "secreto-de-prueba", reloj.t); assertThat(jdbc.queryForMap("select clave, dudas from zernio_evento where id = 'a'")).containsEntry("clave", null).hasEntrySatisfying("dudas", x -> assertThat(x).asString().contains("anuncio")); assertThat(jdbc.queryForMap("select clave, origen from zernio_evento where id = 'b'")).containsEntry("clave", "700001").containsEntry("origen", "ANUNCIO"); }

    @Test void elMismoAvisoALaVezQuedaUnaSolaVez() throws Exception {
        String m = mensaje("Me interesa la propiedad 700001", ""); try (var x = java.util.concurrent.Executors.newFixedThreadPool(6)) { for (var f : x.invokeAll(Collections.nCopies(12, () -> zernio("a", m, "secreto-de-prueba", reloj.t)))) assertThat(f.get()).isEqualTo(204); } assertThat(jdbc.queryForObject("select count(*) from zernio_evento", Integer.class)).isEqualTo(1);
    }
    @Test void losAvisosEnDesordenDanLoMismo() throws Exception {
        zernio("b", mensaje("Me interesa la propiedad 700001", "").replace("16:00:00Z", "16:00:30Z"), "secreto-de-prueba", reloj.t.plusSeconds(60)); zernio("a", mensaje("Hola", ""), "secreto-de-prueba", reloj.t.plusSeconds(90)); llego("WhatsApp", "m3", null); assertThat(evalua("l1")).containsEntry("toca_key", "m2").containsEntry("certeza", "ALTA");
    }
    @Test void loQueDescribioSeSugiereYDecideUnaPersona() throws Exception {
        lead("l1", "m3", T, null, "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", "WhatsApp"); evalua("l1"); zernio("a", mensaje("Hola", ""), "secreto-de-prueba", reloj.t); zernio("b", mensaje("Me interesa la casa de Burgos de 3 millones", ""), "secreto-de-prueba", reloj.t);
        assertThat(evalua("l1")).containsEntry("estado", "INFORMACION_INSUFICIENTE").containsEntry("acerto", null).containsEntry("propiedad_id", null); assertThat((String) caso("l1").get("detalle")).contains("podría ser la 700001"); assertThat(jdbc.queryForList("select * from zernio_evento").toString()).doesNotContain("millones");
        supervision.corregir((Long) caso("l1").get("id"), "700001", "Lo confirmó por teléfono", "Gerencia"); assertThat(caso("l1")).containsEntry("toca_key", "m2").containsEntry("acerto", false);
    }
    @Test void siPideVariasLeTocaALaGuardia() throws Exception {
        propiedad("700002--656", beto); zernio("a", mensaje("Info de la propiedad 700001", ""), "secreto-de-prueba", reloj.t); llego("WhatsApp", "m2", null); assertThat(evalua("l1")).containsEntry("toca_key", "m2");
        zernio("b", mensaje("y de la propiedad 700002", ""), "secreto-de-prueba", reloj.t.plusSeconds(60)); assertThat(evalua("l1")).as("la conversación no se ve: no se afirma").containsEntry("toca_key", "m3").containsEntry("estado", "INFORMACION_INSUFICIENTE").containsEntry("propiedad_id", null);
        jdbc.update("truncate zernio_evento"); zernio("c", mensaje("Info de la propiedad 700001 y de la propiedad 700002", ""), "secreto-de-prueba", reloj.t); assertThat(evalua("l1")).containsEntry("toca_key", "m3").containsEntry("regla", "GUARDIA").containsEntry("acerto", false); assertThat((String) caso("l1").get("decision").toString()).contains("700001, 700002", "VARIAS_PROPIEDADES");
    }
    @Test void elAnuncioTraeSuSugerencia() throws Exception { zernio("a", mensaje("Info", ",\"metadata\":{\"referral\":{\"headline\":\"Casa en Burgos $3,000,000\",\"source_id\":\"120009\"}}"), "secreto-de-prueba", reloj.t); web.perform(get("/api/v1/asignaciones/anuncios").with(como("OFICINA", false))).andExpect(jsonPath("$[0].parece").value("700001--656")).andExpect(jsonPath("$[0].propiedad").isEmpty()); }

    /** Solo el mensaje que entra dice qué quiere el cliente; los demás avisos se reciben sin guardar nada. */
    @Test void losDemasAvisosDeZernioNoCambianNada() throws Exception {
        int n = 0; for (String tipo : List.of("conversation.started", "referral.received", "message.sent", "message.delivered", "message.read", "algo.nuevo")) assertThat(zernio("x" + n++, mensaje("propiedad 700001", "").replace("message.received", tipo), "secreto-de-prueba", reloj.t)).isEqualTo(204);
        assertThat(zernio("sale", mensaje("propiedad 700001", "").replace("\"createdAt\"", "\"direction\":\"outgoing\",\"createdAt\""), "secreto-de-prueba", reloj.t)).isEqualTo(204); for (String roto : List.of("{", "[]", "{\"type\":\"message.received\"}")) assertThat(zernio("r" + n++, roto, "secreto-de-prueba", reloj.t)).isIn(204, 400);
        assertThat(jdbc.queryForObject("select count(*) from zernio_evento where clave is not null or telefono is not null", Integer.class)).isZero();
    }

    // ---- Panel
    @Test void elCasoDiceConQueSeComparo() throws Exception {
        cliente("c1", "m1", "2026-06-01T10:00:00Z", "2026-11-01T10:00:00Z"); lead("l1", "m3", "700001"); long id = (Long) evalua("l1").get("id");
        web.perform(get("/api/v1/asignaciones/" + id).with(como("OFICINA", false))).andExpect(status().isOk()).andExpect(jsonPath("$.propiedad_21").value("700001")).andExpect(jsonPath("$.anterior").value("Ana Uno")).andExpect(jsonPath("$.guardia_dia").value("2026-12-16")).andExpect(jsonPath("$.guardia[0]").isNotEmpty());
    }
    org.springframework.test.web.servlet.request.RequestPostProcessor como(String rol, boolean prueba) { Usuario u = new Usuario(); u.nombre = "Persona de prueba"; u.rol = rol; u.prueba = prueba; return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)))); }
    @Test void elPanelRespetaLosRoles() throws Exception {
        lead("l1", "m3", "700001"); long id = (Long) evalua("l1").get("id"); web.perform(get("/api/v1/asignaciones").with(como("OFICINA", false))).andExpect(status().isOk()).andExpect(jsonPath("$.resumen.equivocadas").value(1)).andExpect(jsonPath("$.casos[0].toca").value("Beto Dos")).andExpect(jsonPath("$.casos[0].telefono").value("0001")); web.perform(get("/api/v1/asignaciones/" + id).with(como("DIRECCION", false))).andExpect(status().isOk()).andExpect(jsonPath("$.decision.pasos").isNotEmpty());
        for (String r : List.of("", "/equipo", "/historico", "/anuncios", "/anuncios/demanda", "/entradas")) { web.perform(get("/api/v1/asignaciones" + r).with(como("ASESOR", false))).andExpect(status().isForbidden()); web.perform(get("/api/v1/asignaciones" + r).with(como("DIRECCION", true))).andExpect(status().isForbidden()); web.perform(get("/api/v1/asignaciones" + r).with(como("DIRECCION", false))).andExpect(status().isOk()); }
        web.perform(get("/api/v1/asignaciones/control").with(como("OFICINA", false))).andExpect(status().isForbidden()); web.perform(put("/api/v1/asignaciones/control/sombra").with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"valor\":\"si\",\"motivo\":\"x\"}")).andExpect(status().isForbidden()); web.perform(put("/api/v1/asignaciones/equipo/" + beto.id).with(como("OFICINA", false)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"participa\":true}")).andExpect(status().isOk());
    }

    // ---- Lo que se sabía ese día
    void compara() { prende(); jdbc.update("update asignacion_control set valor = '2026-12-01T00:00:00Z' where clave = 'sombra_desde'"); }
    void otro(String k, String de, String tel, String entro) { lead(k, de, tel, "700001", entro, entro, "Nuevo", "Portal X"); evalua(k); }
    @Test void elTopeCuentaLoQueRecibioYNoLoQueSoloSeRecomendo() {
        jdbc.update("update ajuste set valor = '2' where clave = 'captador_tope_dia'");
        try {
            for (int i = 1; i <= 3; i++) otro("r" + i, "m3", "777222000" + i, "2026-12-16T15:0" + i + ":00Z"); assertThat(caso("r3")).as("dos recomendaciones que nadie siguió no gastan su tope").containsEntry("toca_key", "m2");
            otro("s1", "m2", "7772220011", "2026-12-16T15:11:00Z"); otro("s2", "m2", "7772220012", "2026-12-16T15:12:00Z"); assertThat(caso("s2")).as("no se cuenta a sí mismo").containsEntry("toca_key", "m2"); assertThat(evalua("s2")).containsEntry("toca_key", "m2").containsEntry("acerto", true);
            otro("s3", "m3", "7772220013", "2026-12-16T15:13:00Z"); assertThat(caso("s3")).as("ya recibió dos").containsEntry("toca_key", "m3"); assertThat(evalua("s1")).as("lo de después no cambia lo de antes").containsEntry("toca_key", "m2");
            jdbc.update("update asignacion set estado = 'CANCELADO' where lead_key = 's1'"); assertThat(evalua("s3")).as("una cancelada libera su lugar").containsEntry("toca_key", "m2");
        } finally { jdbc.update("update ajuste set valor = '10' where clave = 'captador_tope_dia'"); }
    }
    @Autowired Recibidos recibidos;
    /** WhatsApp de la oficina, reparto propio de Salvia y lo que 21Online entregó por otros canales: un solo tope y cada persona una vez. */
    @Test void elTopeEsUnoParaTodosLosCanalesYCadaPersonaCuentaUnaVez() {
        beto.estado = "ACTIVO"; beto.recibe = true; beto = asesores.save(beto); caro.estado = "ACTIVO"; caro.recibe = true; asesores.save(caro); Instant dia = Instant.parse("2026-12-16T06:00:00Z");
        otro("p1", "m2", "7772220001", "2026-12-16T15:01:00Z"); otro("p2", "m2", "7772220001", "2026-12-16T15:02:00Z"); assertThat(recibidos.de(beto, true, dia, reloj.t, List.of())).as("la misma persona por dos prospectos").isEqualTo(1);
        long id = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, estado, desde, creado_en) values ('w1', '5217772220002', 'ENTREGADO', now(), now()) returning id", Long.class);
        jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, no_antes, creado_en, cambiado_en) values (?, 0, ?, 'Beto', ?, '', now(), now(), now())", id, beto.id, Recibidos.CAPTO); assertThat(recibidos.de(beto, true, dia, reloj.t, List.of())).as("una propuesta no gasta").isEqualTo(1);
        jdbc.update("update piloto_canalizacion set turno_en = ?", java.sql.Timestamp.from(reloj.t)); assertThat(recibidos.de(beto, true, dia, reloj.t, List.of())).isEqualTo(2); otro("p3", "m2", "7772220002", "2026-12-16T15:03:00Z"); assertThat(recibidos.de(beto, true, dia, reloj.t, List.of())).as("WhatsApp y 21Online dicen lo mismo de él").isEqualTo(2);
        jdbc.update("update ajuste set valor = '2' where clave = 'captador_tope_dia'"); try { Lead l = llega("7772220009", "Info de la propiedad 700001", null); assertThat(de(l)).as("el reparto propio respeta lo que ya recibió por otros canales").isEqualTo("Caro Tres"); } finally { jdbc.update("update ajuste set valor = '10' where clave = 'captador_tope_dia'"); jdbc.execute("truncate piloto_caso cascade"); }
    }
    /** Lo de antes del corte se queda como estaba: ni se vuelve a decidir con reglas nuevas ni se puede mandar cambiar. */
    @Test void loAnteriorAlCorteNoSeVuelveADecidirNiSeCambia() throws Exception {
        compara(); propiedad("700002--656", beto); zernio("a", mensaje("Info de la propiedad 700001 y de la propiedad 700002", ""), "secreto-de-prueba", reloj.t); lead("l1", "m2", null); lead("l2", "m3", "7772220002", "700001", "2026-12-16T16:00:00Z", "2026-12-16T16:00:00Z", "Nuevo", "Portal X"); supervision.revisar(); assertThat(caso("l2")).containsEntry("estado", "EJECUCION_NO_DISPONIBLE"); String antes = jdbc.queryForList("select * from asignacion order by id").toString();
        Object era = org.springframework.test.util.ReflectionTestUtils.getField(d, "corte"); org.springframework.test.util.ReflectionTestUtils.setField(d, "corte", Instant.parse("2026-12-16T18:00:00Z"));
        try {
            jdbc.update("update ajuste set valor = '11' where clave = 'captador_tope_dia'"); jdbc.update("update propiedad set captador_id = ?", ana.id); assertThat(supervision.revisar()).isZero(); assertThat(jdbc.queryForList("select * from asignacion order by id").toString()).isEqualTo(antes);
            jdbc.update("update asignacion_control set valor = 'AUTOMATICO' where clave = 'modo'"); assertThat(operaciones.relevar("l2", "m3", "m2", "x", null)).isFalse(); assertThatThrownBy(() -> operaciones.pedir(Operaciones.Tipo.ETAPA, "l2", Map.of("de", "Nuevo", "a", "Contactado"), "Dirección")).hasMessageContaining("antes de las reglas nuevas"); assertThat(jdbc.queryForObject("select count(*) from robot_operacion where objeto = 'l2'", Integer.class)).isZero();
        } finally { org.springframework.test.util.ReflectionTestUtils.setField(d, "corte", era); jdbc.update("update ajuste set valor = '10' where clave = 'captador_tope_dia'"); }
    }
    @Autowired Operaciones operaciones;
    @Test void poderRecibirloNoEsLoMismoQueQueLeTocara() {
        guardia(ana, "2026-12-16"); dijo(null, null); lead("l0", "m1", "7772220001", null, "2026-12-16T15:30:00Z", "2026-12-16T15:30:00Z", "Nuevo", "WhatsApp"); evalua("l0"); lead("l1", "m1", null);
        assertThat(evalua("l1")).as("Ana estaba de guardia, pero ya llevaba uno").containsEntry("acerto", true).containsEntry("justo", false).containsEntry("toca_key", "m3").containsEntry("estado", "ASIGNACION_CORRECTA");
        lead("l1", "m3", null); jdbc.execute("truncate asignacion, espejo21_cambio cascade"); evalua("l0"); assertThat(evalua("l1")).containsEntry("acerto", true).containsEntry("justo", true);
    }
    @Test void siCambiaLaGuardiaSoloSeRevisaEseDiaYQuedaLaDecisionOriginal() {
        guardia(ana, "2026-12-15"); jdbc.update("insert into zernio_evento(id, tipo, conversacion, telefono, dicho_en, recibido_en) values ('q', 'message.received', 'c', '7772220009', '2026-12-15T16:00:00Z', now())"); dijo(null, null); compara();
        lead("l1", "m3", null); lead("l9", "m1", "7772220009", null, "2026-12-15T16:00:00Z", "2026-12-15T16:00:00Z", "Nuevo", "WhatsApp"); assertThat(supervision.revisar()).isEqualTo(2); assertThat(supervision.revisar()).isZero(); assertThat(caso("l1")).containsEntry("acerto", true); Object original = caso("l1").get("decision_original");
        jdbc.update("delete from guardia where fecha = '2026-12-16'"); guardia(beto, "2026-12-16"); assertThat(supervision.revisar()).as("solo el de ese día").isEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m2").containsEntry("acerto", false).containsEntry("acerto_original", true).containsEntry("decision_original", original); assertThat(supervision.revisar()).isZero();
    }
    @Test void lasAusenciasLaCaptadoraYLasReglasTambienCuentan() {
        compara(); lead("l1", "m3", "700001"); supervision.revisar(); assertThat(caso("l1")).containsEntry("toca_key", "m2"); jdbc.update("insert into asesor_reparto values (?, null, '2026-12-20', '2026-12-22', 'Viaje', 'Oficina', now())", beto.id); assertThat(supervision.revisar()).as("una ausencia de otros días apenas se mira y no cambia nada").isLessThanOrEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m2"); assertThat(supervision.revisar()).isZero();
        jdbc.update("update asesor_reparto set ausente_desde = '2026-12-16'"); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m3"); jdbc.update("delete from asesor_reparto"); supervision.revisar(); jdbc.update("update propiedad set captador_id = ?", ana.id); assertThat(supervision.revisar()).isEqualTo(1); assertThat(caso("l1")).containsEntry("toca_key", "m1");
        jdbc.update("update ajuste set valor = '11' where clave = 'captador_tope_dia'"); try { assertThat(supervision.revisar()).isEqualTo(1); } finally { jdbc.update("update ajuste set valor = '10' where clave = 'captador_tope_dia'"); }
    }
    @Test void loQueCambioUnaPersonaNoSeVuelveADecidir() { compara(); lead("l1", "m3", "700001"); supervision.revisar(); lead("l1", "m1", "700001"); supervision.revisar(); assertThat(caso("l1")).containsEntry("estado", "CAMBIO_RESPONSABLE_DETECTADO"); jdbc.update("delete from guardia"); assertThat(supervision.revisar()).isZero(); assertThat(caso("l1")).containsEntry("estado", "CAMBIO_RESPONSABLE_DETECTADO"); }
    @Test void cuentaComoEstabaEseDiaYDiceSiNoHayHistorial() {
        jdbc.update("update espejo21 set datos = datos || '{\"MemberStatus\":\"Inactive\",\"DeactivationTimestamp\":\"2026-12-17T00:00:00Z\"}' where llave = 'm2'"); a("2026-12-18T10:00"); lead("l1", "m2", "700001"); assertThat(evalua("l1")).as("cuando llegó, Beto seguía").containsEntry("acerto", true).containsEntry("estado", "ASIGNACION_CORRECTA").hasEntrySatisfying("decision", x -> assertThat(x).asString().contains("ya no lo está"));
        jdbc.execute("truncate asignacion cascade"); lead("l1", "m3", "700001"); assertThat(evalua("l1")).as("no se manda con alguien que ya se fue").containsEntry("toca_key", "m2").containsEntry("estado", "REQUIERE_REVISION");
        jdbc.update("update espejo21 set datos = datos || '{\"DeactivationTimestamp\":\"2026-12-10T00:00:00Z\"}' where llave = 'm2'"); assertThat(evalua("l1")).as("ya se había ido").containsEntry("toca_key", "m3").hasEntrySatisfying("decision", x -> assertThat(x).asString().contains("no hay historial de ese día"));
    }
    @Test void elResumenSeparaCadaCuenta() throws Exception {
        lead("l1", "m3", "700001"); evalua("l1"); lead("l1", "m2", "700001"); evalua("l1"); otro("l2", "m3", "7772220002", "2026-12-16T15:00:00Z"); lead("l2", "m1", "7772220002", "700001", "2026-12-16T15:00:00Z", "2026-12-16T15:00:00Z", "Nuevo", "Portal X"); evalua("l2"); otro("l3", "m2", "7772220003", "2026-12-16T15:20:00Z");
        web.perform(get("/api/v1/asignaciones").with(como("OFICINA", false))).andExpect(jsonPath("$.resumen.total").value(3)).andExpect(jsonPath("$.resumen.recomendadas").value(3)).andExpect(jsonPath("$.resumen.confirmadas").value(2)).andExpect(jsonPath("$.resumen.corregidas").value(1)).andExpect(jsonPath("$.resumen.cambiadas").value(1)).andExpect(jsonPath("$.resumen.canceladas").value(0));
    }
    @Test void siPidenLaDelAnuncioY21OnlineLigaLaMismaNoHayDuda() {
        jdbc.update("insert into propiedad_clave(clave, propiedad_id, de) values ('gi-1889365', ?, 'ANUNCIO')", propiedades.porClave("700001").orElseThrow().id); lead("l1", "m2", "700001"); dijo("GI-1889365", null);
        assertThat(evalua("l1").get("regla")).isNotEqualTo("PROPIEDAD_AMBIGUA"); assertThat(caso("l1")).containsEntry("propiedad_id", propiedades.porClave("700001").orElseThrow().id);
    }
    /** Una GI solo sirve cuando 21Online la ligó sola: ni el nombre del anuncio ni una liga puesta después la prueban. */
    @Autowired com.jlprime.api.asignacion.Identificador cual;
    @Test void soloVerificaLaGiQueVeintiunoOnlineLigoSola() {
        propiedad("700002--656", ana); long a = propiedades.porClave("700001").orElseThrow().id, b = propiedades.porClave("700002").orElseThrow().id; jdbc.update("insert into propiedad_clave(clave, propiedad_id, de) values ('gi-1889365', ?, 'ANUNCIO')", b); cual.verifica(); assertThat(gi()).as("el anuncio no prueba nada").isEqualTo(b + " false");
        long caso = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, desde, creado_en) values ('gi', ?, now(), now()) returning id", Long.class, "+521" + T); jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, 'x1', 'CLIENTE', 'Informes de la casa (GI-1889365), por favor', '2026-12-16T16:00:05Z')", caso);
        lead("l1", "m2", ""); cual.verifica(); assertThat(gi()).isEqualTo(b + " false"); lead("l1", "m2", "700001"); cual.verifica(); assertThat(gi()).as("la ligaron después").isEqualTo(b + " false");
        jdbc.execute("truncate espejo21_cambio"); cual.verifica(); assertThat(gi()).as("corrige al anuncio").isEqualTo(a + " true"); lead("l2", "m2", "700002"); cual.verifica(); assertThat(gi()).as("ligó dos distintas").isEqualTo(a + " false");
    }
    @Test void laClaveLeidaEnLaFichaQuedaVerificadaYNoSeLeQuitaAOtra() {
        propiedad("700002--656", ana); Propiedad a = propiedades.porClave("700001").orElseThrow(), b = propiedades.porClave("700002").orElseThrow(); cual.leida("GI-1889365", a, "Dirección"); cual.leida("GI-1889365", a, "Dirección"); assertThat(gi()).isEqualTo(a.id + " true");
        cual.confirma("GI-1889365 anuncio", b.id, "Otra persona"); assertThat(gi()).as("lo verificado no lo cambia un anuncio").isEqualTo(a.id + " true"); assertThatThrownBy(() -> cual.leida("GI-1889365", b, "Dirección")).hasMessageContaining("otra propiedad");
        jdbc.update("insert into asignacion(lead_key, estado, entro_en, detectado_en, huella) values ('viejo', 'INFORMACION_INSUFICIENTE', ?, now(), 'h'), ('nuevo', 'INFORMACION_INSUFICIENTE', ?, now(), 'h')", java.sql.Timestamp.from(d.corte().minusSeconds(1)), java.sql.Timestamp.from(d.corte()));
        cual.leida("GI-1889366", b, "Dirección"); assertThat(jdbc.queryForList("select lead_key from asignacion where huella = 'h'", String.class)).as("lo anterior al corte no se vuelve a decidir").containsExactly("viejo");
    }
    private String gi() { return jdbc.queryForObject("select propiedad_id || ' ' || (verificada_en is not null) from propiedad_clave where clave = 'gi-1889365'", String.class); }
}
