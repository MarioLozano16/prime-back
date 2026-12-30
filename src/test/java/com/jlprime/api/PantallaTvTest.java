package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.asignacion.Control;
import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.tv.Pantalla;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** La televisión de la oficina. Todo ficticio; hoy es miércoles 16 de diciembre de 2026, 10:00. */
class PantallaTvTest extends Base {
    @Autowired Pantalla tv; @Autowired Control control; @MockitoSpyBean Espejo21 espejo;
    RequestPostProcessor como(String rol, boolean prueba) { Usuario u = new Usuario(); u.nombre = "Persona"; u.rol = rol; u.prueba = prueba; return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)))); }
    void guarda(String tipo, String k, String datos) { Timestamp ya = Timestamp.from(reloj.ahora()); jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos, modificado = excluded.modificado, visto_en = excluded.visto_en, retirado_en = null", tipo, k, datos.replace('\'', '"'), ya, ya); }
    void lead(String k, String nombre, String etapa, String quien, String casa, Instant entro) { guarda("Lead", k, "{'FirstName':'" + nombre + "','LastName':'Mendoza Ruiz','Phones':[{'number':'7771110001'}],'Emails':[{'correo':'x@prueba.test'}],'AssignedMemberKey':" + c(quien) + ",'InterestListingKey':" + c(casa) + ",'ContactMedium':'WhatsApp','Stage':" + c(etapa) + ",'OriginalEntryTimestamp':'" + entro + "'}"); }
    void casa(String k, String oficina, String publicada) { guarda("Property", k, "{'PropertySubType':'Condominium','OperationType':'ForSale','SubdivisionName':'Las Palmas','City':'Cuernavaca','ListPrice':4350000,'ListOfficeKey':'" + oficina + "','ListAgentKey':'m1','ListAgentFullName':'Ana Uno Dos','OnMarketDate':" + c(publicada) + "}"); }
    static String c(String x) { return x == null ? "null" : "'" + x + "'"; }
    /** Termina una lectura de prospectos. */
    void leida() { reloj.t = reloj.t.plusMillis(1); Timestamp ya = Timestamp.from(reloj.ahora()); jdbc.update("insert into espejo21_estado(tipo, intento_en, bien_en) values ('Lead', ?, ?) on conflict (tipo) do update set intento_en = excluded.intento_en, bien_en = excluded.bien_en, falla = null, fallas_seguidas = 0", ya, ya); }
    Pantalla.Vista ve() { return tv.ver(""); }
    List<String> avisos() { return ve().avisos().stream().map(Pantalla.Aviso::id).toList(); }
    Instant hace(int min) { return reloj.ahora().minusSeconds(min * 60L); }

    @BeforeEach void arma() {
        doNothing().when(espejo).prospectos(); jdbc.update("update asignacion_control set valor = '100000' where clave = 'api_mes'");
        guarda("Office", "o1", "{'OfficeName':'Prueba'}"); guarda("Member", "m1", "{'MemberFullName':'Ana Uno Dos'}"); casa("700001", "o1", "2026-05-01T10:00:00+00:00"); leida(); ve(); pasan(120);
    }

    @Test void soloEntraLaOficinaYNuncaLaDemostracion() throws Exception {
        for (String rol : List.of("ADMIN", "DIRECCION", "OFICINA")) { web.perform(get("/api/v1/tv").with(como(rol, false))).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")); web.perform(get("/api/v1/tv").with(como(rol, true))).andExpect(status().isForbidden()); }
        for (String rol : List.of("ASESOR", "CONSULTA")) web.perform(get("/api/v1/tv").with(como(rol, false))).andExpect(status().isForbidden());
        web.perform(get("/api/v1/tv")).andExpect(status().isUnauthorized());
    }
    @Test void sinProspectosDiceCerosYCadaEtapaTieneSuLugar() {
        leida(); var d = ve().datos(); assertThat(d.conteos()).hasSize(9).allSatisfy((k, v) -> assertThat(v).isZero()); assertThat(d.prospectos().keySet()).containsExactly("nuevo", "contactado", "calificado", "visita", "propuesta", "negociacion");
        String[] etapas = {"Nuevo", "CONTACTADO", " Calificado ", "visita", "Propuesta", "Negociación", "Negociacion", "Cerrado Ganado", "Cerrado Perdido", "Otro", "Etapa inventada", "", null}; for (int i = 0; i < etapas.length; i++) lead("l" + i, "Laura", etapas[i], "m1", null, hace(300 + i));
        lead("ret", "Laura", "Nuevo", "m1", null, hace(300)); jdbc.update("update espejo21 set retirado_en = now() where llave = 'ret'"); leida(); d = ve().datos();
        assertThat(d.conteos()).containsEntry("nuevo", 1L).containsEntry("contactado", 1L).containsEntry("calificado", 1L).containsEntry("negociacion", 2L).containsEntry("cerrado_ganado", 1L).containsEntry("cerrado_perdido", 1L).as("lo desconocido o vacío no es Nuevo").containsEntry("otro", 4L);
        assertThat(d.conteos().values().stream().mapToLong(x -> x).sum()).isEqualTo(13);
    }
    @Test void elContadorNoDependeDeLasTarjetasYVaPrimeroLoUltimo() {
        for (int i = 0; i < 150; i++) lead("l" + i, "Laura", "Contactado", "m1", null, hace(200 + i)); lead("viejo", "Laura", "Nuevo", "m1", null, hace(90000)); leida(); var d = ve().datos();
        assertThat(d.conteos().get("contactado")).isEqualTo(150); assertThat(d.prospectos().get("contactado")).hasSize(20); assertThat(d.prospectos().get("contactado").getFirst().id()).isEqualTo("l0");
        pasan(1); lead("viejo", "Laura", "Contactado", "m1", null, hace(90000)); leida(); d = ve().datos(); assertThat(d.prospectos().get("nuevo")).isEmpty(); assertThat(d.prospectos().get("contactado").getFirst().id()).as("el que se acaba de mover queda a la vista").isEqualTo("viejo"); assertThat(d.conteos().get("contactado")).isEqualTo(151);
    }
    @Test void nadaPrivadoSaleDelServidor() throws Exception {
        lead("l1", "Laura", "Nuevo", "m1", "700001", hace(1)); lead("l2", "777 123 45 67", "Nuevo", null, null, hace(1)); lead("l3", "yo@correo.test", "Nuevo", "nadie", "999", hace(1)); leida();
        String t = web.perform(get("/api/v1/tv").with(como("OFICINA", false))).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(t).contains("Laura M.", "Ana Uno", "Las Palmas", "Compra").doesNotContain("Mendoza", "777", "@", "4350000", "monto", "Phones", "secret");
        var x = ve().datos().prospectos().get("nuevo"); var por = new HashMap<String, Pantalla.Prospecto>(); x.forEach(p -> por.put(p.id(), p));
        assertThat(por.get("l1").asesor()).isEqualTo("Ana Uno"); assertThat(por.get("l2").nombre()).isNull(); assertThat(por.get("l2").asesor()).isNull(); assertThat(por.get("l3").asesor()).as("tiene a alguien, pero no se sabe quién").isEqualTo("Por confirmar"); assertThat(por.get("l3").zona()).isNull();
    }
    @Test void unProspectoNuevoSeAvisaUnaVezYUnoViejoNunca() {
        lead("viejo", "Pedro", "Nuevo", "m1", null, hace(5000)); lead("nuevo", "Laura", "Nuevo", null, "700001", hace(1)); leida(); assertThat(avisos()).containsExactly("Lnuevo");
        pasan(1); lead("nuevo", "Laura", "Contactado", "m1", "700001", hace(2)); leida(); assertThat(avisos()).as("mismo identificador: la pantalla no lo repite").containsExactly("Lnuevo"); assertThat(ve().avisos().getFirst().prospecto().asesor()).isEqualTo("Ana Uno");
        pasan(11); assertThat(avisos()).as("quien regresa tarde no oye lo que ya pasó").isEmpty(); leida(); assertThat(avisos()).isEmpty();
        for (int i = 0; i < 9; i++) lead("n" + i, "Laura", "Nuevo", null, null, hace(1)); leida(); assertThat(avisos()).as("sin avalancha").hasSize(5);
    }
    @Test void unCierreSeAnunciaLaPrimeraVez() {
        lead("a", "Laura", "Negociación", "m1", "700001", hace(9000)); lead("b", "Pedro", "Cerrado Ganado", "m1", null, hace(9000)); leida(); assertThat(avisos()).isEmpty();
        pasan(20); lead("a", "Laura", "Cerrado Ganado", "m1", "700001", hace(9020)); leida(); var v = ve(); assertThat(v.avisos()).hasSize(1); assertThat(v.avisos().getFirst()).satisfies(x -> { assertThat(x.id()).isEqualTo("Ca"); assertThat(x.cierre().titulo()).isEqualTo("Casa en condominio Las Palmas"); assertThat(x.cierre().asesor()).isEqualTo("Ana Uno"); });
        assertThat(v.datos().cierres().recientes()).extracting(Pantalla.Resultado::titulo).containsExactly("Casa en condominio Las Palmas", "Pedro M."); assertThat(v.datos().conteos().get("cerrado_ganado")).isEqualTo(2);
        pasan(20); lead("a", "Laura", "Negociación", "m1", "700001", hace(9040)); pasan(1); lead("a", "Laura", "Cerrado Ganado", "m1", "700001", hace(9041)); leida(); assertThat(avisos()).as("quitarlo y ponerlo no es otro cierre").isEmpty();
    }
    @Test void captacionEsLaDelMesDeEstaOficina() {
        casa("c1", "o1", "2026-12-03T10:00:00+00:00"); casa("c2", "o1", "2026-11-30T20:00:00+00:00"); casa("c3", "otra", "2026-12-03T10:00:00+00:00"); casa("c4", "o1", null); casa("c5", "o1", "2026-12-01T03:00:00+00:00"); casa("c6", "o1", "no es fecha"); jdbc.update("update espejo21 set retirado_en = now() where llave = 'c6'"); leida();
        var x = ve().datos().captaciones(); assertThat(x.total()).as("c1 por su fecha y c4 porque apareció hoy; c5 en Cuernavaca todavía era noviembre").isEqualTo(2); assertThat(x.recientes()).hasSize(2).allMatch(r -> r.asesor().equals("Ana Uno"));
        jdbc.update("update espejo21 set datos = jsonb_set(datos, '{ListPrice}', '1'), modificado = now() where llave in ('c2','700001')"); pasan(1); leida(); assertThat(ve().datos().captaciones().total()).as("cambiar el precio no es captar").isEqualTo(2);
    }
    @Test void siNoCambiaNoSeMandaOtraVezYSiFallaConservaLoUltimo() {
        lead("l1", "Laura", "Nuevo", "m1", null, hace(300)); leida(); var v = ve(); assertThat(v.enVivo()).isTrue(); pasan(1); leida(); var w = tv.ver(v.version()); assertThat(w.version()).isEqualTo(v.version()); assertThat(w.datos()).isNull();
        jdbc.update("update espejo21_estado set falla = '21Online respondió 500', fallas_seguidas = 1"); w = ve(); assertThat(w.enVivo()).isFalse(); assertThat(w.datos().conteos().get("nuevo")).as("una falla no borra nada").isEqualTo(1);
        leida(); assertThat(ve().enVivo()).isTrue(); pasan(5); assertThat(ve().enVivo()).as("sin lecturas recientes no es en vivo").isFalse();
    }
    @Test void veinteTelevisionesHacenUnaSolaLectura() throws Exception {
        pasan(5); tv.vuelta(); verify(espejo, never()).prospectos();        // nadie mira: no gasta
        leida(); pasan(1); try (var hilos = Executors.newFixedThreadPool(4)) { for (var f : hilos.invokeAll(Collections.nCopies(20, (Callable<Pantalla.Vista>) this::ve))) f.get(); for (var f : hilos.invokeAll(Collections.nCopies(20, (Callable<Object>) () -> { tv.vuelta(); return null; }))) f.get(); }
        verify(espejo, times(1)).prospectos(); pasan(1); tv.vuelta(); verify(espejo, times(2)).prospectos();
        jdbc.update("update espejo21_estado set fallas_seguidas = 4"); pasan(1); ve(); tv.vuelta(); verify(espejo, times(2)).prospectos();        // si 21Online falla, insiste menos
        pasan(11); ve(); tv.vuelta(); verify(espejo, times(3)).prospectos(); pasan(3); tv.vuelta(); verify(espejo, times(3)).prospectos();       // se apagó la televisión
    }
    @Test void elRitmoCuidaElCupo() {
        jdbc.update("insert into c21_consumo values ('2026-12-10', 69000)"); leida(); ve(); pasan(2); tv.vuelta(); verify(espejo, never()).prospectos();        // ya no sobra: espera los 15 minutos de siempre
        jdbc.update("delete from c21_consumo"); tv.vuelta(); verify(espejo).prospectos();
        a("2026-12-16T23:00"); leida(); ve(); pasan(2); ve(); tv.vuelta(); verify(espejo).prospectos(); pasan(1); ve(); tv.vuelta(); verify(espejo, times(2)).prospectos();       // de noche, cada 3 minutos
    }
}
