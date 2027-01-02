package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.modelo.Asesor;
import com.jlprime.api.web.Prioridades;
import com.jlprime.api.web.Prioridades.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

/** Lo que Dirección debe atender primero. Personas ficticias; es miércoles 16-dic-2026, 10:00. */
class PrioridadesTest extends Base {
    @Autowired Prioridades prioridades; int n;
    @AfterEach void sale() { SecurityContextHolder.clearContext(); }
    Timestamp hace(int min) { return Timestamp.from(reloj.t.minusSeconds(min * 60L)); }
    long caso(String tel, String estado) { return jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, simulado, estado, desde, creado_en) values (?, ?, false, ?, now(), now()) returning id", Long.class, "c" + tel, "52" + tel, estado); }
    void dice(long caso, String autor, String texto, int min) { jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, ?, ?, ?, ?)", caso, "x" + ++n, autor, texto, hace(min)); }
    void lead(String llave, String de, Instant entro) { jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Lead', ?, jsonb_build_object('FirstName', 'Persona', 'LastName', ?::text, 'ContactMedium', 'WhatsApp', 'Stage', 'Nuevo', 'AssignedMemberKey', ?::text, 'OriginalEntryTimestamp', ?::text), now())", llave, llave, de, entro.toString()); }
    List<Pendiente> de(String sobre) { return prioridades.lista().stream().filter(p -> p.sobre().equals(sobre)).toList(); }
    List<String> avisos(String tipo) { return jdbc.queryForList("select texto from alerta where tipo = ? and not resuelta", String.class, tipo); }

    @Test void clientesQueEsperanPorUrgencia() {
        dice(caso("7770000001", "HUMANO"), "CLIENTE", "¿Podríamos visitarla hoy?", 60);
        long b = caso("7770000002", "HUMANO"); dice(b, "CLIENTE", "¿Sigue disponible?", 90); dice(b, "PERSONA", "Sí", 80); dice(b, "CLIENTE", "¿Y qué medidas tiene?", 60);
        long c = caso("7770000003", "HUMANO"); dice(c, "PERSONA", "Listo", 50); dice(c, "CLIENTE", "Gracias 🙏", 40);
        long d = caso("7770000004", "HUMANO"); dice(d, "CLIENTE", "quiero visitarla", 90); dice(d, "PERSONA", "Claro", 80);
        dice(caso("7770000005", "IA"), "CLIENTE", "quiero visitarla", 60); dice(caso("7770000006", "HUMANO"), "CLIENTE", "quiero verla", 5);
        dice(caso("7770000007", "HUMANO"), "CLIENTE", "¿Me marcan?", 25 * 60); dice(caso("7770000008", "HUMANO"), "CLIENTE", "¿Precio?", 20 * 60); dice(caso("7770000009", "HUMANO"), "CLIENTE", "quiero visitarla", 4 * 24 * 60);
        assertThat(de("CLIENTE")).extracting(p -> p.quien().substring(p.quien().length() - 4) + " " + p.nivel()).containsExactly("0008 URGENTE", "0001 URGENTE", "0002 ALTA", "0007 ALTA");
        assertThat(de("CLIENTE")).filteredOn(p -> p.quien().endsWith("0001")).first().satisfies(p -> { assertThat(p.que()).isEqualTo("Parece que quiere visitar"); assertThat(p.cierra()).isEqualTo(reloj.t.plusSeconds(23 * 3600)); });
        assertThat(de("CLIENTE").getLast()).satisfies(p -> { assertThat(p.cierra()).isNull(); assertThat(p.hacer()).contains("24 horas"); });
    }
    @Test void quienYaNoBuscaNoEsUrgente() {
        dice(caso("7770000001", "HUMANO"), "CLIENTE", "Agradezco su respuesta, de momento hemos encontrado una propiedad", 20 * 60); dice(caso("7770000002", "HUMANO"), "CLIENTE", "Ya no me interesa", 60); dice(caso("7770000003", "HUMANO"), "CLIENTE", "Ya no me interesa esa, ¿puedo ver otra?", 60);
        assertThat(de("CLIENTE")).extracting(p -> p.quien().substring(p.quien().length() - 4) + " " + p.nivel()).containsExactlyInAnyOrder("0003 URGENTE", "0001 REVISAR", "0002 REVISAR");
    }
    @Test void sinAsesorSeAvisaUnaVezSeCorrigeSoloYElHistoricoNoCuenta() {
        lead("viejo", null, Instant.parse("2019-05-01T10:00:00Z")); lead("reciente", null, reloj.t.minusSeconds(600)); lead("suyo", "m1", reloj.t.minusSeconds(7200)); prioridades.vuelta();
        assertThat(avisos("PROSPECTO_SIN_ASESOR")).as("ni el histórico ni el que acaba de entrar").isEmpty(); assertThat(de("SIN_ASESOR")).singleElement().satisfies(p -> { assertThat(p.nivel()).isEqualTo(Nivel.REVISAR); assertThat(p.que()).contains("1 prospecto anterior"); });
        pasan(25); prioridades.vuelta(); prioridades.vuelta(); assertThat(avisos("PROSPECTO_SIN_ASESOR")).singleElement().asString().contains("Persona reciente").doesNotContain("viejo", "suyo"); assertThat(de("SIN_ASESOR").getFirst().nivel()).isEqualTo(Nivel.URGENTE);
        lead("otro", null, reloj.t.minusSeconds(7200)); prioridades.vuelta(); assertThat(avisos("PROSPECTO_SIN_ASESOR")).as("uno solo, con los dos").singleElement().asString().contains("reciente", "otro");
        jdbc.update("update alerta set resuelta = true"); prioridades.vuelta(); assertThat(avisos("PROSPECTO_SIN_ASESOR")).as("ya lo vieron: hoy no se repite").isEmpty();
        jdbc.update("update espejo21 set datos = datos || '{\"AssignedMemberKey\":\"m1\"}' where llave in ('reciente', 'otro')"); prioridades.vuelta(); assertThat(de("SIN_ASESOR")).hasSize(1); assertThat(enviados).as("nada por WhatsApp").isEmpty(); assertThat(jdbc.queryForObject("select count(*) from salida", Long.class)).isZero();
    }
    @Test void guardiasSinNadieConHuecoYConUnaSolaPersona() {
        Asesor a = asesor("Ana Uno", "7770000001"), b = asesor("Beto Dos", "7770000002"); guardia(a, "2026-12-16"); guardia(b, "2026-12-16"); guardia(a, "2026-12-17"); guardia(a, "2026-12-18"); guardia(b, "2026-12-18"); jdbc.update("update guardia set inicio = '12:00' where fecha = '2026-12-18'");
        assertThat(de("GUARDIA")).extracting(p -> p.nivel() + " " + p.que()).contains("ALTA Una sola guardia el jueves 17 de diciembre", "REVISAR Sin guardia el viernes 18 de diciembre de 09:00 a 12:00", "ALTA Sin guardia el domingo 20 de diciembre").noneMatch(x -> x.contains("miércoles 16"));
        prioridades.vuelta(); prioridades.vuelta(); assertThat(avisos("GUARDIA_SIN_RESPALDO")).singleElement().asString().contains("jueves 17"); guardia(b, "2026-12-17"); prioridades.vuelta(); assertThat(avisos("GUARDIA_SIN_RESPALDO")).isEmpty();
        a("2026-12-16T21:00"); jdbc.update("delete from guardia where fecha = '2026-12-17' and asesor_id = ?", b.id); prioridades.vuelta(); assertThat(avisos("GUARDIA_SIN_RESPALDO")).as("cerrado no avisa").isEmpty();
    }
    @Test void soloDireccion() { for (String rol : List.of("ASESOR", "CONSULTA", "OFICINA")) { CalendarioTest.soy(rol); assertThatThrownBy(() -> prioridades.ver()).isInstanceOfAny(AccessDeniedException.class, IllegalArgumentException.class); } }
}
