package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.calidad.Calidad;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;

/** Calidad de datos, teléfonos, relaciones de la ficha y repetidos. Todo ficticio; hoy es miércoles 16 de diciembre de 2026, 10:00. */
class CalidadTest extends Base {
    @Autowired Calidad calidad; @Autowired Datos d; @Autowired TransactionTemplate tx; Asesor ana, beto;
    RequestPostProcessor como(String rol, boolean prueba, Long asesor) { Usuario u = new Usuario(); u.nombre = "Persona de prueba"; u.rol = rol; u.prueba = prueba; u.asesorId = asesor; return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)))); }
    RequestPostProcessor como(String rol) { return como(rol, false, null); }
    void guarda(String tipo, String k, String datos) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values (?, ?, ?::jsonb, now(), now()) on conflict (tipo, llave) do update set datos = excluded.datos", tipo, k, datos.replace('\'', '"')); }
    void cliente(String k, String nombre, String tel, String correo, String quien, String todas) { guarda("Client", k, "{'FirstName':'" + nombre + "','Phones':[{'number':'" + tel + "'}],'Emails':[{'correo':'" + correo + "'}],'PrimaryMemberKey':" + (quien == null ? "null" : "'" + quien + "'") + ",'AssignedMemberKeys':[" + todas + "],'OriginalEntryTimestamp':'2026-05-01T10:00:00Z'}"); }
    void lead(String k, String nombre, String tel, String quien, String casa, String medio, String etapa) { guarda("Lead", k, "{'FirstName':'" + nombre + "','Phones':[{'number':'" + tel + "'}],'AssignedMemberKey':'" + quien + "','InterestListingKey':" + (casa == null ? "null" : "'" + casa + "'") + ",'ContactMedium':'" + medio + "','Stage':'" + etapa + "','OriginalEntryTimestamp':'2026-12-01T10:00:00Z'}"); }
    List<String> abiertas(String regla) { return jdbc.queryForList("select registro from calidad_incidencia where regla = ? and estado in ('POR_REVISAR','EN_REVISION') order by registro", String.class, regla); }
    String evidencia(String regla) { return jdbc.queryForObject("select evidencia from calidad_incidencia where regla = ?", String.class, regla); }
    String estado(String regla) { return jdbc.queryForObject("select estado from calidad_incidencia where regla = ?", String.class, regla); }
    void revisa() { calidad.revisar("prueba"); assertThat(jdbc.queryForObject("select sin_revisar from calidad_revision order by id desc limit 1", String.class)).isNull(); }

    @BeforeEach void arma() {
        jdbc.execute("truncate calidad_incidencia, calidad_revision restart identity cascade");
        ana = asesor("Ana Uno", "7770000001"); ana.externoId = "m1"; asesores.save(ana); beto = asesor("Beto Dos", "7770000002"); beto.externoId = "m2"; asesores.save(beto);
        guarda("Member", "m1", "{'MemberFullName':'Ana Uno','MemberStatus':'Active'}"); guarda("Member", "m2", "{'MemberFullName':'Beto Dos','MemberStatus':'Inactive'}");
        for (Asesor a : List.of(ana, beto)) jdbc.update("insert into asesor_reparto(asesor_id, participa, quien, en) values (?, true, 'x', now())", a.id);
        buena("700001--656"); guarda("Property", "700001", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'MXN','Latitude':18.9,'Longitude':-99.2}");
        cliente("c0", "Cliente Sano", "777 111 0001", "sano@prueba.test", "m1", "'m1'"); lead("l0", "Cliente Sano", "7771110001", "m1", "700001", "Portal", "Nuevo");
    }
    Propiedad buena(String clave) { Propiedad p = propiedad(clave, ana); p.descripcion = "Una casa ficticia con todo lo necesario para que nadie pregunte"; p.fichaUrl = "https://sitio.test/" + clave; p.fotoUrl = "https://sitio.test/1.jpg"; p.superficieM2 = new java.math.BigDecimal(clave.hashCode() & 511 | 512); p.recamaras = 3; p.banos = java.math.BigDecimal.TWO; return propiedades.save(p); }

    @Test void conDatosSanosSoloSaleLaPersonaQueYaNoEsta() { revisa(); assertThat(jdbc.queryForList("select regla from calidad_incidencia", String.class)).containsExactly("ASESOR_CONTRADICTORIO"); }
    @Test void propiedades() {
        Propiedad p = buena("700002--656"); p.captadorId = null; p.fotoUrl = null; p.descripcion = "corta"; p.fichaUrl = "http://sitio.test"; p.zona = ""; p.precio = new java.math.BigDecimal(900); p.moneda = "EUR"; p.caracteristicas = "Casa VENDIDA"; p.banos = null; propiedades.save(p);
        Propiedad a = buena("700003--656"), b = buena("700004--656"); b.superficieM2 = a.superficieM2; propiedades.save(b); Propiedad f = buena("700005--656"); f.prueba = true; f.captadorId = null; propiedades.save(f); Propiedad c = buena("700006--656"); c.estado = "CERRADA"; c.captadorId = null; propiedades.save(c);
        guarda("Property", "700009", "{'StandardStatus':'Active','ListPrice':250000,'ListPriceCurrency':'USD'}"); guarda("Property", "700003", "{'StandardStatus':'Active','ListPrice':5000000,'ListPriceCurrency':'USD','Latitude':1,'Longitude':1}"); revisa();
        for (String r : List.of("SIN_CAPTADORA", "PRECIO", "FICHA_CONTRADICTORIA", "SIN_FOTOS", "SIN_DESCRIPCION", "SIN_UBICACION", "SIN_ENLACE", "INCOMPLETA")) assertThat(abiertas("PROPIEDAD_" + r)).as(r).containsExactly("700002--656");
        assertThat(abiertas("PROPIEDAD_MONEDA")).containsExactly("700002--656", "700003--656"); assertThat(abiertas("PROPIEDAD_REPETIDA")).containsExactly("700003--656"); assertThat(evidencia("PROPIEDAD_REPETIDA")).contains("700003, 700004"); assertThat(abiertas("PROPIEDAD_FUERA_DE_SALVIA")).containsExactly("700009"); assertThat(evidencia("PROPIEDAD_FUERA_DE_SALVIA")).contains("$250,000", "USD"); assertThat(abiertas("PROPIEDAD_DATOS_DISTINTOS")).containsExactly("700003--656");
    }
    @Test void clientes() {
        cliente("c1", "José  Pérez", "+52 1 777 111 0002", "a@prueba.test", "m1", "'m1'"); cliente("c2", "jose perez", "(777) 111-0002", "b@prueba.test", "m1", "'m1'");      // teléfono y nombre
        cliente("c3", "Otro Nombre", "7771110002", "c@prueba.test", "m1", "'m1'");                                                                                       // solo teléfono: no es repetido
        cliente("c4", "Jose Perez", "7771110004", "d@prueba.test", "m1", "'m1'");                                                                                        // solo nombre: nada
        cliente("c5", "Corto", "12345", "sin-arroba-valida@", null, ""); cliente("c6", "Dos Manos", "7771110006", "e@prueba.test", "m1", "'m1','m2'"); cliente("c7", "Cruzado", "7771110007", "f@prueba.test", "m1", "'m9'"); cliente("c8", "Huérfano", "7771110008", "g@prueba.test", "m2", "'m2'"); revisa();
        assertThat(abiertas("CLIENTE_REPETIDO")).containsExactly("c1"); assertThat(evidencia("CLIENTE_REPETIDO")).isEqualTo("Mismo nombre y teléfono que el cliente c2"); assertThat(abiertas("CLIENTE_TELEFONO_COMPARTIDO")).containsExactly("c1"); assertThat(evidencia("CLIENTE_TELEFONO_COMPARTIDO")).contains("0002", "3 clientes").doesNotContain("7771110002");
        assertThat(abiertas("CLIENTE_CONTACTO_INVALIDO")).containsExactly("c5"); assertThat(evidencia("CLIENTE_CONTACTO_INVALIDO")).contains("5 dígitos", "correo"); assertThat(abiertas("CLIENTE_SIN_ASESORA")).containsExactly("c5"); assertThat(abiertas("CLIENTE_VARIAS_ASESORAS")).containsExactly("c6"); assertThat(abiertas("CLIENTE_RELACION_CONTRADICTORIA")).containsExactly("c7", "c8");
    }
    @Test void prospectos() {
        Propiedad c = buena("700006--656"); c.estado = "CERRADA"; propiedades.save(c); lead("l1", "", "", "", null, "", "Nuevo"); lead("l2", "Uno Dos", "7771110012", "m1", "700006", "Portal", "Contactado"); lead("l3", "Tres Cuatro", "7771110013", "m2", "999999", "Portal", "Nuevo");
        lead("l4", "Uno Dos", "7771110012", "m1", "700006", "Portal", "Nuevo"); lead("l5", "Uno Dos", "7771110012", "m1", "700001", "Portal", "Nuevo"); lead("l6", "", "", "", "999999", "", "Cerrado Perdido"); Lead s = llega("7771110020", "Hola", null); revisa();
        assertThat(abiertas("PROSPECTO_SIN_ASESORA")).contains("l1").doesNotContain("l6"); assertThat(abiertas("PROSPECTO_SIN_MEDIO")).containsExactly("l1"); assertThat(abiertas("PROSPECTO_INCOMPLETO")).containsExactly("l1"); assertThat(evidencia("PROSPECTO_INCOMPLETO")).isEqualTo("Sin teléfono ni correo válidos. Sin nombre");
        assertThat(abiertas("PROSPECTO_PROPIEDAD_RETIRADA")).containsExactly("l2", "l4"); assertThat(abiertas("PROSPECTO_PROPIEDAD_DESCONOCIDA")).containsExactly("l3"); assertThat(abiertas("PROSPECTO_REPETIDO")).as("otra propiedad es otra oportunidad").containsExactly("l2");
        assertThat(abiertas("ASESOR_BAJA_CON_PROSPECTOS")).containsExactly("m2"); assertThat(evidencia("ASESOR_BAJA_CON_PROSPECTOS")).endsWith(": 1"); assertThat(ver(s).id).isNotNull();
    }
    @Test void equipo() {
        Asesor x = asesor("Sin Liga", "7770000003"); x.estado = "PAUSA"; x.pausadoEl = LocalDate.parse("2026-12-14"); asesores.save(x); jdbc.update("update asesor_reparto set participa = null, ausente_desde = '2026-12-10' where asesor_id = ?", ana.id); guardia(ana, "2026-12-18"); revisa();
        assertThat(abiertas("ASESOR_SIN_IDENTIFICADOR")).containsExactly("A" + x.id); assertThat(abiertas("ASESOR_SIN_PARTICIPACION")).containsExactly("A" + ana.id); assertThat(abiertas("ASESOR_CONTRADICTORIO")).containsExactly("A" + beto.id); assertThat(abiertas("ASESOR_AUSENCIA")).containsExactlyInAnyOrder("A" + x.id, "A" + ana.id);
    }
    @Test void seCierraSolaYLoQueNoEsProblemaNoVuelveSinEvidenciaNueva() throws Exception {
        Propiedad p = buena("700002--656"); p.descripcion = ""; propiedades.save(p); revisa(); long id = jdbc.queryForObject("select id from calidad_incidencia where regla = 'PROPIEDAD_SIN_DESCRIPCION'", Long.class);
        web.perform(put("/api/v1/calidad/" + id).with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"NO_ES_PROBLEMA\"}")).andExpect(status().isBadRequest());
        web.perform(put("/api/v1/calidad/" + id).with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"NO_ES_PROBLEMA\",\"nota\":\"Así la pidió el dueño\"}")).andExpect(status().isOk());
        revisa(); assertThat(estado("PROPIEDAD_SIN_DESCRIPCION")).isEqualTo("NO_ES_PROBLEMA"); p.descripcion = "muy corta"; propiedades.save(p); revisa(); assertThat(estado("PROPIEDAD_SIN_DESCRIPCION")).as("cambió la evidencia").isEqualTo("POR_REVISAR");
        p.descripcion = "Ahora sí tiene una descripción suficiente para el cliente"; propiedades.save(p); revisa(); assertThat(estado("PROPIEDAD_SIN_DESCRIPCION")).isEqualTo("RESUELTA"); assertThat(jdbc.queryForObject("select resuelta_en from calidad_incidencia where id = ?", java.sql.Timestamp.class, id)).isNotNull();
        web.perform(get("/api/v1/calidad/" + id + "/historia").with(como("DIRECCION"))).andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$[0].nota").value("Así la pidió el dueño")).andExpect(jsonPath("$[2].quien").value("Salvia"));
        p.descripcion = ""; propiedades.save(p); revisa(); assertThat(estado("PROPIEDAD_SIN_DESCRIPCION")).as("volvió").isEqualTo("POR_REVISAR"); assertThat(propiedades.findById(p.id).orElseThrow().descripcion).as("nunca corrige").isEmpty();
    }
    @Test void sinLeer21OnlineNoCierraEnFalsoYLoRetiradoPierdeElNombre() {
        cliente("c1", "Sin Nadie", "7771110031", "a@prueba.test", null, ""); cliente("c2", "Tampoco Nadie", "7771110032", "b@prueba.test", null, ""); revisa(); assertThat(abiertas("CLIENTE_SIN_ASESORA")).hasSize(2);
        jdbc.update("update espejo21 set retirado_en = now(), datos = '{}' where llave = 'c1'"); revisa(); assertThat(abiertas("CLIENTE_SIN_ASESORA")).containsExactly("c2"); assertThat(jdbc.queryForObject("select titulo from calidad_incidencia where registro = 'c1'", String.class)).doesNotContain("Nadie");
        jdbc.update("delete from espejo21 where tipo = 'Client'"); calidad.revisar("prueba"); assertThat(abiertas("CLIENTE_SIN_ASESORA")).containsExactly("c2"); assertThat(jdbc.queryForObject("select sin_revisar from calidad_revision order by id desc limit 1", String.class)).contains("Cliente sin responsable");
    }
    @Test void laListaFiltraPaginaYSoloLaVeQuienDebe() throws Exception {
        for (int i = 0; i < 60; i++) cliente("x" + i, "Cliente Número" + i, "77722200" + (10 + i), "x" + i + "@prueba.test", null, ""); web.perform(get("/api/v1/calidad/resumen").with(como("DIRECCION"))).andExpect(jsonPath("$.revision").isEmpty());
        web.perform(post("/api/v1/calidad/revisar").with(como("OFICINA")).with(csrf())).andExpect(status().isOk()).andExpect(jsonPath("$.alta").value(60)).andExpect(jsonPath("$.media").value(1)).andExpect(jsonPath("$.revision.quien").value("Persona de prueba"));
        web.perform(get("/api/v1/calidad?prioridad=ALTA&categoria=CLIENTE&pagina=1").with(como("ADMIN"))).andExpect(jsonPath("$.total").value(60)).andExpect(jsonPath("$.filas.length()").value(10)).andExpect(jsonPath("$.filas[0].que").value("Cliente sin responsable")).andExpect(jsonPath("$.filas[0].accion").isNotEmpty()).andExpect(jsonPath("$.reglas[0].total").value(60));
        for (String r : List.of("", "/resumen", "/1/historia")) { for (String rol : List.of("ASESOR", "CONSULTA")) web.perform(get("/api/v1/calidad" + r).with(como(rol))).andExpect(status().isForbidden()); web.perform(get("/api/v1/calidad" + r).with(como("DIRECCION", true, null))).andExpect(status().isForbidden()); }
    }
    @Test void conElVolumenRealTardaPoco() {
        jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) select 'Lead', 'v' || i, jsonb_build_object('FirstName', 'Nombre' || i, 'LastName', 'Apellido', 'Phones', jsonb_build_array(jsonb_build_object('number', (7772000000 + i % 1800)::text)), 'AssignedMemberKey', 'm1', 'Stage', 'Nuevo', 'OriginalEntryTimestamp', '2026-12-01T10:00:00Z', 'relleno', repeat('x', 1500)), now(), now() from generate_series(1, 2000) i");
        jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) select 'Client', 'w' || i, jsonb_build_object('FirstName', 'Nombre' || i % 1400, 'LastName', 'Apellido', 'Phones', jsonb_build_array(jsonb_build_object('number', (7772000000 + i % 1400)::text)), 'PrimaryMemberKey', 'm1', 'relleno', repeat('x', 1500)), now(), now() from generate_series(1, 1500) i");
        long t = System.nanoTime(); revisa(); long ms = (System.nanoTime() - t) / 1_000_000; System.out.println("CALIDAD_MS=" + ms); assertThat(ms).isLessThan(20_000); assertThat(abiertas("CLIENTE_REPETIDO")).hasSize(100);
    }

    // ---- Teléfonos
    @Test void elMismoTelefonoEscritoDeCualquierFormaEsUno() {
        for (String s : List.of("7771234567", "+527771234567", "+5217771234567", "777 123 4567", "777-123-4567", "(777) 123-4567", "+52 (1) 777-123 4567", "52 01 777 123 4567", "044 777 123 4567", "045 777 123 4567", "01 777 123 4567", "0052 777 123 4567")) assertThat(Coordinador.telefono(s)).as(s).isEqualTo("7771234567");
        assertThat(Coordinador.telefono("+1 305 555 0100")).isEqualTo("13055550100"); for (String s : List.of("123456789", "17841400000000001", "")) assertThat(Coordinador.telefono(s)).as(s).isNull();
    }
    @Test void unIdentificadorDeRedSocialNoEsTelefono() {
        for (String[] x : new String[][]{{"17847771234567890", "{}"}, {"+52 1 777 123 4567", "{7771234567}"}, {"52 01 777 123 4567", "{7771234567}"}, {"7771234567", "{7771234567}"}, {"12345", "{}"}}) assertThat(jdbc.queryForObject("select telefonos21(jsonb_build_object('Phones', jsonb_build_array(jsonb_build_object('number', ?::text))))::text", String.class, x[0])).as(x[0]).isEqualTo(x[1]);
    }

    // ---- Ficha
    @Test void laFichaSeparaQuienEsQuienYElAsesorSoloVeLoSuyo() throws Exception {
        Lead l = llega("7771110001", "Me interesa", "700001"); l = ver(l); l.externoId = "l0"; l.asesorId = ana.id; leads.save(l); cliente("c0", "Cliente Sano", "7771110001", "s@prueba.test", "m2", "'m2'"); lead("l7", "Cliente Sano", "7771110001", "m2", "888888", "WhatsApp", "Nuevo"); lead("l8", "Cliente Sano", "7771110001", "m1", "777777", "Portal", "Cerrado Perdido"); String r = "/api/v1/leads/" + l.id + "/relaciones";
        web.perform(get(r).with(como("OFICINA"))).andExpect(jsonPath("$.asesora_prospecto").value("Ana Uno")).andExpect(jsonPath("$.asesoras_cliente[0]").value("Beto Dos")).andExpect(jsonPath("$.captadora").value("Ana Uno")).andExpect(jsonPath("$.contesto").isEmpty()).andExpect(jsonPath("$.medio").value("Portal")).andExpect(jsonPath("$.otras.length()").value(2));
        web.perform(get(r).with(como("ASESOR", false, ana.id))).andExpect(jsonPath("$.otras.length()").value(1)).andExpect(jsonPath("$.otras[0].propiedad").value("777777")); web.perform(get(r).with(como("ASESOR", false, beto.id))).andExpect(status().isForbidden()); web.perform(get(r).with(como("DIRECCION", true, null))).andExpect(status().isForbidden());
    }
    @Test void elAsesorNoLeeLoQueElClienteHabloConOtraPersona() throws Exception {
        Lead l = ver(llega("7771110040", "Esto fue con Beto", null)); l.asesorId = beto.id; l.etapa = "PERDIDO"; leads.save(l); pasan(60 * 24 * 40); Lead n = ver(llega("7771110040", "Esto es con Ana", null)); assertThat(n.id).isNotEqualTo(l.id); n.asesorId = ana.id; leads.save(n);
        String suyo = web.perform(get("/api/v1/leads/" + n.id).with(como("ASESOR", false, ana.id))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), todo = web.perform(get("/api/v1/leads/" + n.id).with(como("OFICINA"))).andReturn().getResponse().getContentAsString();
        assertThat(suyo).contains("Esto es con Ana").doesNotContain("Esto fue con Beto"); assertThat(todo).contains("Esto es con Ana", "Esto fue con Beto");
    }

    // ---- Repetidos
    void aLaVez(Runnable r) throws Exception { try (var p = Executors.newFixedThreadPool(4)) { var listos = new CyclicBarrier(4); var fs = new ArrayList<Future<?>>(); for (int i = 0; i < 4; i++) fs.add(p.submit(() -> { listos.await(); r.run(); return null; })); for (var f : fs) f.get(30, TimeUnit.SECONDS); } }
    @Test void unaSolaAlertaAunqueLleguenALaVez() throws Exception {
        Lead l = ver(llega("7771110050", "Hola", null)); aLaVez(() -> tx.executeWithoutResult(t -> { d.alerta(l, "PRUEBA_A", "x", false); d.alertaDelDia("PRUEBA_B", "x"); })); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'PRUEBA_A'", Integer.class)).isEqualTo(1); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'PRUEBA_B'", Integer.class)).isEqualTo(1);
        jdbc.update("update alerta set resuelta = true where tipo like 'PRUEBA%'"); d.alerta(l, "PRUEBA_A", "otra vez", false); d.alertaDelDia("PRUEBA_B", "hoy no"); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo like 'PRUEBA%'", Integer.class)).isEqualTo(3); jdbc.update("update alerta set resuelta = false where tipo = 'PRUEBA_B'"); pasan(60 * 24); d.alertaDelDia("PRUEBA_B", "mañana sí"); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'PRUEBA_B'", Integer.class)).isEqualTo(2); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'PRUEBA_B' and not resuelta", Integer.class)).as("la de hoy reemplaza a la de ayer").isEqualTo(1);
        d.aviso("PRUEBA_C", "x"); d.aviso("PRUEBA_C", "x"); assertThat(jdbc.queryForObject("select count(*) from alerta where tipo = 'PRUEBA_C'", Integer.class)).isEqualTo(2);
    }
    @Test void laNotaRepetidaPorDobleClicSeGuardaUnaVez() throws Exception {
        Lead l = llega("7771110060", "Hola", null); String nota = "{\"texto\":\"Pidió ver planos\"}"; aLaVez(() -> { try { web.perform(post("/api/v1/leads/" + l.id + "/notas").with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(nota)).andExpect(status().isOk()); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(jdbc.queryForObject("select count(*) from lead_evento where tipo = 'NOTA'", Integer.class)).isEqualTo(1); pasan(5); web.perform(post("/api/v1/leads/" + l.id + "/notas").with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(nota)).andExpect(status().isOk()); assertThat(jdbc.queryForObject("select count(*) from lead_evento where tipo = 'NOTA'", Integer.class)).isEqualTo(2);
    }
    @Test void dosRevisionesALaVezNoRepitenNada() throws Exception { cliente("c1", "Sin Nadie", "7771110031", "a@prueba.test", null, ""); aLaVez(() -> { try { calidad.revisar("x"); } catch (IllegalStateException e) { /* ya hay una */ } }); assertThat(jdbc.queryForObject("select count(*) from calidad_incidencia where regla = 'CLIENTE_SIN_ASESORA'", Integer.class)).isEqualTo(1); }

    // ---- De dónde viene cada caso
    String causa(String regla, String registro) { return jdbc.queryForObject("select causa from calidad_incidencia where regla = ? and registro = ?", String.class, regla, registro); }
    @Test void cadaCasoDiceSuOrigenYLosValidosSeVenComoValidos() {
        guarda("Member", "m3", "{'MemberFullName':'Caro Tres','MemberStatus':'Active'}");
        cliente("c1", "Con Baja", "7771110011", "a@b.test", "m1", "'m1','m2'"); cliente("c2", "Con Dos", "7771110012", "b@b.test", "m1", "'m1','m3'"); cliente("c3", "Dos Lo Atienden", "7771110013", "c@b.test", "m1", "'m1','m3'"); lead("l3", "Uno", "7771110013", "m1", null, "Portal", "Nuevo"); lead("l4", "Otro", "7771110013", "m3", "700001", "Portal", "Nuevo"); cliente("c4", "De Baja", "7771110014", "d@b.test", "m2", "'m2','m1'"); cliente("c5", "Red Social", "123456789012345678", "e@b.test", "m1", "'m1'");
        lead("l5", "Por Messenger", "", "m1", null, "Messenger", "Nuevo"); lead("l6", "Sin Dato", "", "m1", null, "Portal", "Nuevo"); lead("l7", "Clave Rara", "7771110017", "m1", "699999", "Portal", "Nuevo"); revisa();
        assertThat(causa("CLIENTE_VARIAS_ASESORAS", "c1")).isEqualTo("COMPARTIDO_CON_BAJA"); assertThat(causa("CLIENTE_VARIAS_ASESORAS", "c2")).isEqualTo("COMPARTIDO_ACTIVAS"); assertThat(causa("CLIENTE_VARIAS_ASESORAS", "c3")).isEqualTo("COMPARTIDO_DOS_LO_ATIENDEN"); assertThat(causa("CLIENTE_VARIAS_ASESORAS", "c4")).isEqualTo("COMPARTIDO_SIN_PRINCIPAL"); assertThat(causa("CLIENTE_RELACION_CONTRADICTORIA", "c4")).isEqualTo("CARTERA_DE_BAJA"); assertThat(causa("CLIENTE_CONTACTO_INVALIDO", "c5")).isEqualTo("ID_DE_RED_SOCIAL");
        assertThat(causa("PROSPECTO_INCOMPLETO", "l5")).isEqualTo("CANAL_SIN_TELEFONO"); assertThat(causa("PROSPECTO_INCOMPLETO", "l6")).isEqualTo("PROSPECTO_SIN_DATOS"); assertThat(causa("PROSPECTO_PROPIEDAD_DESCONOCIDA", "l7")).isEqualTo("PROPIA_SIN_PUBLICAR");
        assertThat(jdbc.queryForObject("select count(*) from calidad_incidencia where causa is null", Integer.class)).as("ninguno se queda sin explicación").isZero(); assertThat(abiertas("CLIENTE_VARIAS_ASESORAS")).as("los válidos no se esconden").hasSize(4);
    }
    @Autowired com.jlprime.api.c21.Importador importador;
    @Test void unPrecioArribaDelTopeEntraSoloSiDireccionConfirmaEseMismo() throws Exception {
        guarda("Property", "700031", "{'StandardStatus':'Active','ListPrice':900000000,'ListPriceCurrency':'MXN','LotSizeArea':60000}"); revisa(); long id = jdbc.queryForObject("select id from calidad_incidencia where regla = 'PROPIEDAD_FUERA_DE_SALVIA' and registro = '700031'", Long.class);
        assertThat(jdbc.queryForObject("select evidencia from calidad_incidencia where id = ?", String.class, id)).contains("$15,000 por m² de terreno");
        java.util.function.Function<String, String> entra = precio -> importador.revisar(List.of(Map.ofEntries(Map.entry("id", "x1"), Map.entry("clave", "700031--656"), Map.entry("estado", "activo"), Map.entry("operación", "VENTA"), Map.entry("tipo", "Terreno"), Map.entry("subtipo", ""), Map.entry("colonia", "Centro"), Map.entry("municipio / ciudad", "Cuernavaca"), Map.entry("precio", precio), Map.entry("moneda", "MXN")))).filas().getFirst().accion();
        assertThat(entra.apply("900000000")).isEqualTo("ERROR"); String si = "{\"estado\":\"NO_ES_PROBLEMA\",\"nota\":\"Es correcto\"}";
        web.perform(put("/api/v1/calidad/" + id).with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(si)).andExpect(status().is4xxClientError()); assertThat(entra.apply("900000000")).isEqualTo("ERROR");
        web.perform(put("/api/v1/calidad/" + id).with(como("DIRECCION")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(si)).andExpect(status().isOk()); assertThat(entra.apply("900000000")).isEqualTo("NUEVA"); assertThat(entra.apply("900000001")).as("otro precio se vuelve a confirmar").isEqualTo("ERROR");
        web.perform(put("/api/v1/calidad/" + id).with(como("OFICINA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"POR_REVISAR\"}")).andExpect(status().isOk()); assertThat(entra.apply("900000000")).isEqualTo("ERROR");
    }
    @Test void propiedadesYLoQueSoloExisteEnSalvia() {
        Propiedad x = buena("700021--656"), y = buena("700022--656"); x.captadorId = null; y.captadorId = null; propiedades.saveAll(List.of(x, y)); guarda("Property", "700021", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'MXN','Latitude':1,'Longitude':1,'ListAgentFullName':'Cuenta Rara'}"); guarda("Property", "700022", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'MXN','ListAgentKey':'m9','ListAgentFullName':'Se Fue'}");
        guarda("Property", "700031", "{'StandardStatus':'Active','ListPrice':900000000,'ListPriceCurrency':'MXN'}"); guarda("Property", "700032", "{'StandardStatus':'Active','ListPrice':100,'ListPriceCurrency':'MXN'}"); guarda("Property", "700033", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'MXN'}"); lead("l8", "Ya Esta Alla", "7771110018", "m1", "700001", "Portal", "Nuevo");
        Lead copia = llega("7771110018", "Hola", null), solo = llega("7771110019", "Hola", null); jdbc.update("update lead set asesor_id = null where id in (?, ?)", copia.id, solo.id); revisa();
        assertThat(causa("PROPIEDAD_SIN_CAPTADORA", "700021--656")).isEqualTo("CAPTADORA_SIN_CLAVE"); assertThat(causa("PROPIEDAD_SIN_CAPTADORA", "700022--656")).isEqualTo("CAPTADORA_SIN_FICHA"); assertThat(causa("PROPIEDAD_SIN_UBICACION", "700022--656")).isEqualTo("DIRECCION_RESERVADA"); assertThat(causa("PROPIEDAD_FUERA_DE_SALVIA", "700031")).isEqualTo("PRECIO_SOBRE_EL_TOPE"); assertThat(causa("PROPIEDAD_FUERA_DE_SALVIA", "700032")).isEqualTo("PRECIO_DE_CAPTURA");
        assertThat(causa("PROPIEDAD_FUERA_DE_SALVIA", "700033")).as("3 millones es un precio de venta normal").isNotIn("PRECIO_SOBRE_EL_TOPE", "PRECIO_DE_CAPTURA");
        assertThat(causa("PROSPECTO_SIN_ASESORA", "S" + copia.id)).isEqualTo("COPIA_LOCAL"); assertThat(causa("PROSPECTO_SIN_ASESORA", "S" + solo.id)).isEqualTo("SOLO_EN_SALVIA");
    }
    @Test void laReconciliacionAvisaSiSalviaSeAtrasa() {
        guarda("Member", "m3", "{'MemberFullName':'Caro Tres','MemberStatus':'Active'}"); Asesor caro = asesor("Caro Tres", "7770000003"); caro.externoId = "m3"; asesores.save(caro); lead("l9", "Distinto", "7771110021", "m3", "700001", "Portal", "Nuevo"); Lead l = llega("7771110021", "Hola", null); jdbc.update("update lead set externo_id = 'l9', asesor_id = ? where id = ?", ana.id, l.id);
        guarda("Property", "700001", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'MXN','Latitude':18.9,'Longitude':-99.2,'ListAgentKey':'m3'}"); revisa(); assertThat(causa("PROSPECTO_DATOS_DISTINTOS", "l9")).isEqualTo("RESPONSABLE_ATRASADO"); assertThat(evidencia("PROSPECTO_DATOS_DISTINTOS")).contains("Ana Uno", "Caro Tres"); assertThat(evidencia("PROPIEDAD_DATOS_DISTINTOS")).contains("la captó otra persona");
        jdbc.update("update lead set asesor_id = ?", caro.id); revisa(); assertThat(abiertas("PROSPECTO_DATOS_DISTINTOS")).isEmpty();
    }
    @Test void filtraYComparaDatoPorDato() throws Exception {
        cliente("c1", "Con Baja", "7771110011", "a@b.test", "m1", "'m1','m2'"); cliente("c2", "Sin Nadie", "7771110012", "b@b.test", null, ""); revisa(); var oficina = como("OFICINA");
        web.perform(get("/api/v1/calidad/resumen").with(oficina)).andExpect(jsonPath("$.registros").value(3)).andExpect(jsonPath("$.tipos.VALIDO").value(1)).andExpect(jsonPath("$.tipos.CONFIRMADO").value(1)).andExpect(jsonPath("$.tipos.CONFIGURACION").value(1)).andExpect(jsonPath("$.origenes.INCONSISTENCIA_PRESENTE_EN_C21").value(1));
        for (var x : Map.of("etiqueta", "CASO_VALIDO", "origen", "CASO_COMERCIAL_VALIDO", "quien", "NADIE").entrySet()) web.perform(get("/api/v1/calidad").param(x.getKey(), x.getValue()).with(oficina)).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.filas[0].registro").value("c1")).andExpect(jsonPath("$.filas[0].porque").isNotEmpty()).andExpect(jsonPath("$.filas[0].comprobada_en").isNotEmpty());
        web.perform(get("/api/v1/calidad").param("fuente", "SALVIA").with(oficina)).andExpect(jsonPath("$.total").value(1)); web.perform(get("/api/v1/calidad").param("asesora", "m1").with(oficina)).andExpect(jsonPath("$.total").value(1)); web.perform(get("/api/v1/calidad").param("desde", "2026-12-17").with(oficina)).andExpect(jsonPath("$.total").value(0)); web.perform(get("/api/v1/calidad").param("desde", "2026-12-16").param("hasta", "2026-12-16").with(oficina)).andExpect(jsonPath("$.total").value(3)); web.perform(get("/api/v1/calidad").param("certeza", "BAJA").with(oficina)).andExpect(jsonPath("$.total").value(0));
        for (Long id : jdbc.queryForList("select id from calidad_incidencia", Long.class)) web.perform(get("/api/v1/calidad/" + id + "/comparar").with(oficina)).andExpect(status().isOk()).andExpect(jsonPath("$.filas").isNotEmpty());
        Propiedad p = buena("700041--656"); p.captadorId = null; propiedades.save(p); guarda("Property", "700041", "{'StandardStatus':'Active','ListPrice':3000000,'ListPriceCurrency':'USD','Latitude':1,'Longitude':1}"); revisa(); Long id = jdbc.queryForObject("select id from calidad_incidencia where regla = 'PROPIEDAD_MONEDA'", Long.class);
        web.perform(get("/api/v1/calidad/" + id + "/comparar").with(oficina)).andExpect(jsonPath("$.filas[0].dato").value("Precio")).andExpect(jsonPath("$.filas[0].igual").value(true)).andExpect(jsonPath("$.filas[1].alla").value("USD")).andExpect(jsonPath("$.filas[1].igual").value(false)); web.perform(get("/api/v1/calidad/" + id + "/comparar").with(como("ASESOR"))).andExpect(status().isForbidden());
    }
}
