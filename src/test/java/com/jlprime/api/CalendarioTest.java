package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.modelo.*;
import com.jlprime.api.web.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/** Cobertura del calendario e importación de guardias. Personas y turnos ficticios. */
class CalendarioTest extends Base {
    @Autowired Calendario calendario; @Autowired Directorio directorio; @Autowired Api api;
    @BeforeEach void entra() { soy("DIRECCION"); }
    @AfterEach void sale() { SecurityContextHolder.clearContext(); }
    static void soy(String rol) { SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("x", "x", AuthorityUtils.createAuthorityList("ROLE_" + rol))); }
    Calendario.Cobertura ve(String a, String b) { return calendario.ver(LocalDate.parse(a), LocalDate.parse(b), new Usuario()); }
    Calendario.Dia dia(String f) { return ve(f, f).dias().getFirst(); }
    void turno(Asesor x, String f, int de, int a) { Guardia g = new Guardia(); g.asesorId = x.id; g.fecha = LocalDate.parse(f); g.inicio = LocalTime.of(de, 0); g.fin = LocalTime.of(a, 0); guardias.save(g); }
    static MockMultipartFile csv(String t, Charset c) { return new MockMultipartFile("archivo", "g.csv", "text/csv", t.getBytes(c)); }

    @Test void huecosDelDia() {
        Asesor a = asesor("Ana Uno", "7770000001"), b = asesor("Beto Dos", "7770000002"), c = asesor("Caro Tres", "7770000003"); turno(a, "2026-12-17", 10, 12); turno(b, "2026-12-17", 11, 13); turno(c, "2026-12-17", 15, 18);
        assertThat(dia("2026-12-17")).satisfies(d -> { assertThat(d.personas()).isEqualTo(3); assertThat(d.huecos()).extracting(h -> h.desde() + "-" + h.hasta()).containsExactly("09:00-10:00", "13:00-15:00"); assertThat(d.avisos()).singleElement().asString().contains("Caro Tres", "solo cuenta de 09:00 a 17:45"); });
        guardia(a, "2026-12-18"); guardia(b, "2026-12-18"); assertThat(dia("2026-12-18").huecos()).as("dos a la vez").isEmpty();
    }
    @Test void fechasEspeciales() {
        Asesor a = asesor("Ana Uno", "7770000001"); turno(a, "2026-12-24", 9, 15); guardia(a, "2026-12-25"); turno(a, "2026-12-31", 16, 18);
        assertThat(dia("2026-12-24")).satisfies(d -> { assertThat(d.fin()).isEqualTo(LocalTime.of(15, 0)); assertThat(d.huecos()).isEmpty(); });
        assertThat(dia("2026-12-25")).satisfies(d -> { assertThat(d.cerrado()).isTrue(); assertThat(d.huecos()).isEmpty(); assertThat(d.avisos().getFirst()).contains("día cerrado"); });
        assertThat(dia("2026-12-31")).satisfies(d -> { assertThat(d.personas()).isZero(); assertThat(d.avisos().getFirst()).contains("fuera del horario"); }); assertThat(dia("2027-01-01").cerrado()).isTrue();
    }
    @Test void quienNoPuedeCubrirSeDice() {
        Asesor ausente = asesor("Ana Ausente", "7770000001"), pausa = asesor("Beto Pausa", "7770000002"), baja = asesor("Caro Baja", "7770000003"), no = asesor("Dani No", "7770000004"); pausa.estado = "PAUSA"; pausa.pausadoEl = LocalDate.parse("2026-12-16"); asesores.save(pausa); baja.externoId = "m3"; asesores.save(baja);
        jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Member', 'm3', '{\"MemberStatus\":\"Inactive\"}', now())"); jdbc.update("insert into asesor_reparto values (?, null, '2026-12-16', '2026-12-16', 'x', 'QA', now()), (?, false, null, null, 'x', 'QA', now())", ausente.id, no.id);
        for (Asesor x : List.of(ausente, pausa, baja, no)) for (String f : List.of("2026-12-16", "2026-12-17")) guardia(x, f);
        assertThat(dia("2026-12-16")).satisfies(d -> { assertThat(d.turnos()).isEqualTo(4); assertThat(d.personas()).isZero(); assertThat(d.huecos()).hasSize(1); assertThat(d.avisos()).hasSize(4).anyMatch(x -> x.contains("en pausa")).anyMatch(x -> x.contains("ausencia")).anyMatch(x -> x.contains("21Online")).anyMatch(x -> x.contains("no participa")); });
        assertThat(dia("2026-12-17")).as("la pausa y la ausencia ya terminaron").satisfies(d -> { assertThat(d.personas()).isEqualTo(2); assertThat(d.avisos()).hasSize(2); });
    }
    @Test void conTodasLasCuentasApagadasNoSeAcusaANadie() {
        Asesor a = asesor("Ana Uno", "7770000001"), b = asesor("Beto Dos", "7770000002"); for (Asesor x : List.of(a, b)) { x.estado = "APAGADO"; asesores.save(x); } guardia(a, "2026-12-17");
        assertThat(dia("2026-12-17").avisos()).isEmpty(); b.estado = "ACTIVO"; asesores.save(b); assertThat(dia("2026-12-17").avisos()).containsExactly("Ana Uno no recibe clientes en Salvia");
    }
    @Test void sieteQuinceYTreintaDiasYEneroVacio() {
        Asesor a = asesor("Ana Uno", "7770000001"); for (int i = 16; i <= 24; i++) guardia(a, "2026-12-" + i); jdbc.update("update guardia set fin = '12:00' where fecha = '2026-12-18'"); var c = ve("2027-01-01", "2027-01-31");
        assertThat(c.proximos()).as("el domingo 20 se cubre hasta las 20:00: a las 17:45 queda hueco").containsExactly(new Calendario.Tramo(7, 7, 5, 2, 0), new Calendario.Tramo(15, 14, 7, 2, 5), new Calendario.Tramo(30, 28, 7, 2, 19));
        assertThat(c.dias()).hasSize(31).allSatisfy(d -> assertThat(d.turnos()).isZero()); assertThat(c.ultima()).isEqualTo("2026-12-24");
    }
    @Test void soloGerenciaYDireccionYSinMezclarLaDemostracion() {
        Asesor x = asesor("Ana Prueba", null); x.prueba = true; asesores.save(x); guardia(x, "2026-12-17"); assertThat(dia("2026-12-17").turnos()).isZero(); assertThat(ve("2026-12-17", "2026-12-17").ultima()).isNull();
        for (String rol : List.of("ASESOR", "CONSULTA")) { soy(rol); assertThatThrownBy(() -> dia("2026-12-17")).isInstanceOf(AccessDeniedException.class); } soy("OFICINA"); assertThatThrownBy(() -> ve("2026-01-01", "2026-12-31")).hasMessageContaining("dos meses");
    }

    @Test void capturaYAjustesRechazanLoQueNoSirve() {
        Asesor a = asesor("Ana Uno", "7770000001"); LocalDate noche = LocalDate.parse("2026-12-24"); assertThatThrownBy(() -> api.guardia(new Api.GuardiaDatos(a.id, noche, LocalTime.of(15, 0), LocalTime.of(17, 45)), new Usuario())).hasMessageContaining("9:00 a 15:00"); assertThat(guardias.count()).isZero();
        for (String[] x : new String[][]{{"oficina_tarde", "12"}, {"oficina_tarde", "Sí"}, {"cartera_meses", "0"}, {"cartera_meses", "-1"}, {"cartera_meses", "si"}}) assertThatThrownBy(() -> api.ajuste(x[0], new Api.Valor(x[1]), new Usuario())).as(x[0] + " " + x[1]).hasMessageContaining("no sirve");
        soy("OFICINA"); assertThatThrownBy(() -> api.ajuste("cartera_meses", new Api.Valor("6"), new Usuario())).isInstanceOf(AccessDeniedException.class);
    }
    @Test void csvDeExcelEnEspanolConVistaPreviaYErrores() {
        Asesor a = asesor("Begoña Uno", "7770000001"); asesor("Ana Dos", "7770000002"); asesor("Ana Dos", "7770000003");
        var f = csv("Fecha;Asesor;Inicio;Fin\r\n05/01/2027;Begoña Uno;09:00;17:45\r\n2027-01-06;BEGOÑA UNO;9:00;18:00\r\n2027-01-07;Begoña;09:00;17:45\r\n2027-01-07;Ana Dos;09:00;17:45\r\n2027-01-08;Begoña Uno;14:00;10:00\r\n2027-01-09;Begoña Uno;18:00;20:00\r\n2027-01-01;Begoña Uno;09:00;17:45\r\n2027-01-05;Begoña Uno;10:00;12:00\r\n31/02/2027;Begoña Uno;09:00;17:45\r\n", Charset.forName("windows-1252"));
        var p = directorio.revisar(f); assertThat(p.que()).isEqualTo("GUARDIAS"); assertThat(p.cuenta()).containsEntry("NUEVA", 2L).containsEntry("OMITIDA", 1L).containsEntry("ERROR", 6L); assertThat(guardias.count()).as("la vista previa no guarda").isZero();
        assertThat(p.filas()).extracting(r -> r.nombre() + ": " + r.motivo()).contains("2027-01-05 · Begoña Uno: null", "2027-01-06 · BEGOÑA UNO: Solo cuenta de 9:00 a 17:45", "2027-01-07 · Begoña: Esa persona no está dada de alta", "2027-01-07 · Ana Dos: Hay dos personas con ese nombre", "2027-01-08 · Begoña Uno: Termina antes de empezar", "2027-01-09 · Begoña Uno: Queda fuera del horario de guardia, 9:00 a 17:45", "2027-01-05 · Begoña Uno: Se repite en el archivo");
        directorio.aplicar(f, p.huella(), null); assertThat(guardias.findAll()).hasSize(2).allMatch(g -> g.asesorId.equals(a.id)); assertThat(directorio.revisar(f).cuenta()).containsEntry("IGUAL", 2L).containsEntry("NUEVA", 0L);
        assertThat(directorio.revisar(csv("fecha,asesor,inicio,fin\n2027-01-05,\"Begoña Uno\",09:00,15:00\n", StandardCharsets.UTF_8)).cuenta()).containsEntry("CAMBIA", 1L);
        assertThat(directorio.revisar(csv("fecha,asesor,inicio,fin\n2027-01-11,Begoña Uno,09:00,12:00\n2027-01-11,Begoña Uno,15:00,17:45\n2027-01-11,Begoña Uno,11:00,13:00\n", StandardCharsets.UTF_8)).cuenta()).as("mañana y tarde sí, encimado no").containsEntry("NUEVA", 2L).containsEntry("ERROR", 1L);
    }
}
