package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.Asesor;
import com.jlprime.api.reparto.Horario;
import com.jlprime.api.tv.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** El tema de la televisión y lo que enseña en vivo. Todo ficticio. */
class AmbienteTest extends Base {
    @Autowired Ambiente ambiente; @Autowired Piso piso;
    private static final String AUTO = "{'modo':'AUTO','intensidad':'MEDIA','animaciones':true,'mensajes':[],'oculta':[],'fiestas':{%s},'eventos':[%s]}";
    @BeforeEach void deFabrica() { jdbc.update("update tv_ambiente set datos = null, version = 0"); }
    String tema(String dia) { a(dia + "T12:00"); return ambiente.hoy().tema(); }
    org.springframework.test.web.servlet.ResultActions pone(int version, String ajustes, String rol) throws Exception {
        return web.perform(put("/api/v1/televisiones/ambiente").with(csrf()).with(TelevisoresTest.como(TelevisoresTest.usuario(rol, false))).contentType(MediaType.APPLICATION_JSON).content(("{'version':" + version + ",'ajustes':" + ajustes + "}").replace('\'', '"')));
    }

    @Test void cadaFechaTieneSuTemaYRegresaSola() {
        String[][] son = {{"2027-01-01", "anio_nuevo"}, {"2027-01-04", "anio_nuevo"}, {"2027-01-05", "reyes"}, {"2027-01-07", "inicio_anio"}, {"2027-02-01", "normal"}, {"2027-02-05", "constitucion"}, {"2027-02-24", "bandera"}, {"2028-02-29", "normal"}, {"2027-03-18", "normal"}, {"2027-05-01", "trabajo"}, {"2027-02-14", "san_valentin"}, {"2027-03-08", "mujer"}, {"2027-03-20", "primavera"},
            {"2027-03-21", "semana_santa"}, {"2027-03-28", "semana_santa"}, {"2027-03-29", "primavera"}, {"2027-04-30", "nino"}, {"2027-05-10", "madres"}, {"2027-05-15", "maestro"}, {"2027-06-20", "padre"}, {"2027-06-21", "normal"}, {"2027-07-15", "verano"},
            {"2027-09-01", "patrias"}, {"2027-09-15", "independencia"}, {"2027-09-16", "independencia"}, {"2027-09-17", "patrias"}, {"2027-10-15", "otono"}, {"2027-10-29", "otono"}, {"2027-10-31", "muertos"}, {"2027-11-02", "muertos"}, {"2027-11-20", "revolucion"}, {"2027-11-25", "cierre_anio"}, {"2027-12-15", "navidad"}, {"2027-12-16", "posadas"}, {"2027-12-24", "navidad"}, {"2027-12-31", "fin_de_anio"}, {"2028-01-01", "anio_nuevo"}, {"2028-04-16", "semana_santa"}, {"2028-06-18", "padre"}};
        for (String[] x : son) assertThat(tema(x[0])).as(x[0]).isEqualTo(x[1]);
        a("2027-01-01T00:00"); assertThat(ambiente.hoy().titulo()).isEqualTo("¡Feliz Año Nuevo 2027!"); assertThat(ambiente.hoy().mensaje()).isEqualTo("CENTURY 21 JL Prime les desea un excelente 2027."); assertThat(ambiente.hoy().hasta()).isEqualTo("2027-01-04");
        a("2026-12-31T23:59"); assertThat(ambiente.hoy().tema()).as("cambia a medianoche de México").isEqualTo("fin_de_anio");
        assertThat(Horario.cerrado(LocalDate.parse("2027-03-26"))).as("un tema no cierra la oficina").isFalse();
    }
    @Test void elCalendarioCubreCadaDiaDelAnio() throws Exception {
        for (int y = 2027; y <= 2040; y++) { var dias = ambiente.anio(y); assertThat(dias).hasSize(Year.of(y).length()).allSatisfy(x -> assertThat(x.tema()).isNotBlank()); assertThat(dias).filteredOn(x -> x.tema().equals("padre")).hasSize(3); assertThat(dias).filteredOn(x -> x.tema().equals("semana_santa")).as("" + y).hasSize(8); }
        pone(0, AUTO.formatted("", "{'nombre':'Aniversario','tema':'aniversario','desde':'2028-02-29','hasta':'2028-02-29','prioridad':80,'activo':true}"), "DIRECCION").andExpect(status().isOk());
        web.perform(get("/api/v1/televisiones/ambiente/2028").with(TelevisoresTest.como(TelevisoresTest.usuario("DIRECCION", false)))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(366)).andExpect(jsonPath("$[59].titulo").value("Aniversario")).andExpect(jsonPath("$[60].tema").value("normal"));
        web.perform(get("/api/v1/televisiones/ambiente/1").with(TelevisoresTest.como(TelevisoresTest.usuario("DIRECCION", false)))).andExpect(status().is4xxClientError());
        web.perform(get("/api/v1/televisiones/ambiente/2028").with(TelevisoresTest.como(TelevisoresTest.usuario("ASESOR", false)))).andExpect(status().isForbidden());
    }
    @Test void direccionDecideYElOrdenEsSiempreElMismo() throws Exception {
        a("2027-10-31T12:00"); String dos = "{'nombre':'Zeta','tema':'meta','desde':'2027-10-31','hasta':'2027-10-31','prioridad':70,'activo':true},{'nombre':'Alfa','tema':'aniversario','desde':'2027-10-31','hasta':'2027-10-31','prioridad':70,'activo':true}";
        pone(0, AUTO.formatted("'halloween':{'activa':true,'prioridad':50}", dos), "DIRECCION").andExpect(status().isOk()).andExpect(jsonPath("$.hoy.tema").value("aniversario")).andExpect(jsonPath("$.hoy.titulo").value("Alfa"));
        pone(0, AUTO.formatted("", ""), "DIRECCION").andExpect(status().isConflict()); pone(1, AUTO.formatted("'halloween':{'activa':true,'prioridad':90},'muertos':{'activa':false,'prioridad':70}", ""), "ADMIN").andExpect(jsonPath("$.hoy.tema").value("halloween"));
        pone(2, AUTO.formatted("'navidad':{'activa':true,'desde':'12-15','hasta':'01-02','prioridad':99}", ""), "DIRECCION").andExpect(status().isOk()); assertThat(tema("2028-01-02")).as("un periodo puede cruzar de año").isEqualTo("navidad"); assertThat(tema("2028-01-03")).isEqualTo("anio_nuevo");
        a("2027-06-01T12:00"); String fijo = "{'modo':'MANUAL','tema':'cumpleanos','hasta':'2027-06-02','titulo':'¡Felicidades!','intensidad':'SUTIL','animaciones':false,'mensajes':['Hola'],'oculta':['perdidos'],'fiestas':{},'eventos':[]}";
        pone(3, fijo, "DIRECCION").andExpect(jsonPath("$.hoy.tema").value("cumpleanos")).andExpect(jsonPath("$.hoy.titulo").value("¡Felicidades!")); assertThat(tema("2027-06-03")).as("vence y regresa sola").isEqualTo("normal");
        pone(4, AUTO.replace("AUTO", "NORMAL").formatted("", ""), "DIRECCION").andExpect(status().isOk()); assertThat(tema("2027-12-25")).isEqualTo("normal");
        assertThat(jdbc.queryForObject("select count(*) from auditoria where accion = 'TV_AMBIENTE'", Long.class)).isEqualTo(5);
    }
    @Test void noAceptaCualquierCosaNiDeCualquiera() throws Exception {
        for (String rol : List.of("ASESOR", "CONSULTA", "MARKETING")) pone(0, AUTO.formatted("", ""), rol).andExpect(status().isForbidden());
        for (String mal : List.of(AUTO.formatted("'inventada':{'activa':true,'prioridad':1}", ""), AUTO.formatted("'reyes':{'activa':true,'desde':'13-40','hasta':'01-02','prioridad':1}", ""), AUTO.formatted("'reyes':{'activa':true,'desde':'01-02','prioridad':1}", ""),
            AUTO.formatted("", "{'nombre':'X','tema':'meta','desde':'2027-02-02','hasta':'2027-02-01','prioridad':1,'activo':true}"), AUTO.formatted("", "{'nombre':'X','tema':'no','desde':'2027-02-02','hasta':'2027-02-03','prioridad':1,'activo':true}"), AUTO.replace("AUTO", "MANUAL").formatted("", "")))
            pone(0, mal, "DIRECCION").andExpect(status().is4xxClientError());
        assertThat(jdbc.queryForObject("select version from tv_ambiente", Integer.class)).isZero();
    }

    // ---- Lo que pasa ahora
    void guarda(String tipo, String k, String datos) { var ya = java.sql.Timestamp.from(reloj.ahora()); jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en, visto_desde) values (?, ?, ?::jsonb, ?, ?, ?) on conflict (tipo, llave) do update set datos = excluded.datos", tipo, k, datos.replace('\'', '"'), ya, ya, ya); }
    void lead(String k, String tel, String quien, String etapa, int hace) { guarda("Lead", k, "{'FirstName':'Laura','LastName':'Mendoza Ruiz','Phones':[{'number':'" + tel + "'}],'ContactMedium':'WhatsApp','Stage':'" + etapa + "','AssignedMemberKey':" + (quien == null ? "null" : "'" + quien + "'") + ",'OriginalEntryTimestamp':'" + reloj.ahora().minusSeconds(hace * 60L) + "'}"); }
    @Test void siLaLecturaFallaDescansaUnMinutoYVuelveSola() {
        a("2027-03-03T12:00"); jdbc.execute("alter table canal_vencido rename to canal_vencido_x"); try { assertThatThrownBy(piso::ver).isInstanceOf(RuntimeException.class); } finally { jdbc.execute("alter table canal_vencido_x rename to canal_vencido"); }
        assertThatThrownBy(piso::ver).hasMessageContaining("hace menos de un minuto"); reloj.t = reloj.t.plusSeconds(61); assertThat(piso.ver().hoy()).isZero();
    }
    /** Como en producción: la copia se llenó hace pocos días y todos los prospectos cuentan como recién vistos. */
    @Test void conMilesDeProspectosLaLecturaEsRapida() {
        a("2027-01-02T12:00"); var ya = java.sql.Timestamp.from(reloj.ahora());
        jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) select 'Lead', 'v' || i, jsonb_build_object('FirstName', 'Persona', 'Stage', 'Nuevo', 'Phones', jsonb_build_array(jsonb_build_object('number', '52777' || lpad(i::text, 7, '0'))), 'AssignedMemberKey', 'm1', 'OriginalEntryTimestamp', case when i <= 30 then '2027-01-02T17:00:00Z' else '2026-11-02T17:00:00Z' end), ?, ? from generate_series(1, 2500) i", ya, ya);
        jdbc.update("insert into piloto_caso(conversacion_id, telefono, estado, saludado, perfil, desde, creado_en) select 'v' || i, '52777' || lpad(i::text, 7, '0'), 'HUMANO', true, '{}'::jsonb, ?, ? from generate_series(1, 200) i", ya, ya);
        long antes = System.nanoTime(); var t = piso.ver(); assertThat(Duration.ofNanos(System.nanoTime() - antes)).isLessThan(Duration.ofSeconds(2)); assertThat(t.cuantos().get(com.jlprime.api.tv.Piso.Estado.ATENCION)).isEqualTo(30);
    }
    long caso(String tel, String estado, boolean saludado, String perfil) { return jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, estado, saludado, perfil, desde, creado_en) values (?, ?, ?, ?, ?::jsonb, ?, ?) returning id", Long.class, "c" + tel, "52" + tel, estado, saludado, perfil.replace('\'', '"'), java.sql.Timestamp.from(reloj.ahora()), java.sql.Timestamp.from(reloj.ahora())); }
    Map<String, Piso.Vivo> ve() { pasan(0); reloj.t = reloj.t.plusSeconds(13); var m = new HashMap<String, Piso.Vivo>(); piso.ver().vivos().forEach(v -> m.put(v.id(), v)); return m; }
    @Test void cadaEstadoSaleDeUnHecho() throws Exception {
        Asesor ana = asesor("Ana Uno Dos", "7770000001"); ana.externoId = "m1"; asesores.save(ana); guarda("Member", "m1", "{'MemberFullName':'Ana Uno Dos'}"); guardia(ana, "2026-12-16");
        lead("nuevo", "7771110001", "m1", "Nuevo", 1); lead("solo", "7771110002", null, "Nuevo", 30); lead("asignado", "7771110003", "m1", "Nuevo", 30); lead("atendido", "7771110004", "m1", "Contactado", 30); lead("cerrado", "7771110005", "m1", "Cerrado Perdido", 30); lead("viejo", "7771110006", "m1", "Nuevo", 3000);
        lead("ia", "7771110007", "m1", "Nuevo", 8); caso("7771110007", "IA", true, "{}"); lead("perfil", "7771110008", "m1", "Nuevo", 8); caso("7771110008", "IA", true, "{'zona':'Burgos'}"); lead("baja", "7771110009", "m1", "Nuevo", 8); caso("7771110009", "BAJA", true, "{}");
        lead("corre", "7771110010", "m1", "Nuevo", 8); long c = caso("7771110010", "ENTREGADO", true, "{}"); var ya = java.sql.Timestamp.from(reloj.ahora());
        jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, estado, no_antes, comprobo, turno_en, creado_en, cambiado_en) select id, prueba, ?, 'Ana Uno Dos', 'Guardia', 'nota', 'ASIGNADO_EN_21ONLINE', ?, '21Online', ?, ?, ? from piloto_caso where id = ?", ana.id, ya, ya, ya, ya, c);
        var v = ve(); assertThat(v.keySet()).containsExactlyInAnyOrder("nuevo", "solo", "asignado", "atendido", "ia", "perfil", "corre");
        assertThat(v.get("nuevo").estado()).isEqualTo(Piso.Estado.NUEVO); assertThat(v.get("solo").estado()).isEqualTo(Piso.Estado.SIN_ASESOR); assertThat(v.get("asignado").estado()).isEqualTo(Piso.Estado.ASIGNADO); assertThat(v.get("atendido").estado()).isEqualTo(Piso.Estado.ATENCION);
        assertThat(v.get("ia").estado()).isEqualTo(Piso.Estado.CENTURIONSITO); assertThat(v.get("perfil").estado()).isEqualTo(Piso.Estado.PERFILANDO); assertThat(v.get("corre").estado()).isEqualTo(Piso.Estado.ASIGNADO); assertThat(v.get("corre").total()).isEqualTo(10); assertThat(v.get("corre").asesor()).isEqualTo("Ana Uno");
        pasan(7); assertThat(ve().get("corre").estado()).as("con el plazo real").isEqualTo(Piso.Estado.POR_VENCER);
        jdbc.update("update piloto_canalizacion set aceptado_en = ?", java.sql.Timestamp.from(reloj.ahora())); assertThat(ve().get("corre").estado()).isEqualTo(Piso.Estado.ACEPTADO);
        jdbc.update("update piloto_canalizacion set estado = 'ERROR_ASIGNACION'"); assertThat(ve().get("corre").estado()).isEqualTo(Piso.Estado.DIRECCION);
        jdbc.update("insert into espejo21_cambio(tipo, llave, campo, antes, despues, visto_en) values ('Lead', 'asignado', 'RESPONSABLE', 'm0', 'm1', ?)", ya); assertThat(ve().get("asignado").estado()).isEqualTo(Piso.Estado.REASIGNADO);
        var g = piso.ver().guardias(); assertThat(g.hoy()).extracting(Piso.Turno::nombre, Piso.Turno::ahora).containsExactly(tuple("Ana Uno", true));
        assertThat(new tools.jackson.databind.ObjectMapper().writeValueAsString(piso.ver())).as("ni apellidos ni teléfonos ni motivos").doesNotContain("Mendoza", "777", "nota", "motivo");
    }
}
