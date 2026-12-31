package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.modelo.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

/** Cómo pide la gente una propiedad y qué tan seguro se puede estar. Mensajes ficticios. */
class IdentificadorTest extends Base {
    @Autowired Identificador cual; static final String T = "7771110001"; long caso;
    @BeforeEach void arma() {
        casa("700001--656", "Casa", "Burgos, Temixco", 3000000, 3, "VENTA", "Con alberca"); casa("700002--656", "Casa", "Burgos, Temixco", 4500000, 4, "VENTA", "Con jardín"); casa("700003--656", "Departamento", "Palmira, Cuernavaca", 18000, 2, "RENTA", ""); casa("700004--656", "Terreno", "Sumiya, Jiutepec", 3000000, null, "VENTA", "");
    }
    Propiedad casa(String clave, String tipo, String zona, long precio, Integer cuartos, String operacion, String tiene) { Propiedad p = propiedad(clave, null); p.tipo = tipo; p.zona = zona; p.precio = BigDecimal.valueOf(precio); p.recamaras = cuartos; p.operacion = operacion; p.caracteristicas = tiene; return propiedades.save(p); }
    Identificador.Hallazgo de(String texto) { return cual.de(texto, "", "", T, reloj.t); }
    void segura(String texto, String clave, String origen) { assertThat(de(texto)).as(texto).satisfies(h -> { assertThat(propiedades.porClave(h.clave()).orElseThrow().clave).isEqualTo(clave); assertThat(h.confianza()).isEqualTo("ALTA"); assertThat(h.origen()).isEqualTo(origen); }); }
    void podria(String texto, String confianza, String... claves) { assertThat(de(texto)).as(texto).satisfies(h -> { assertThat(h.clave()).as("nunca decide").isNull(); assertThat(h.confianza()).isEqualTo(confianza); assertThat(h.candidatas()).containsExactlyInAnyOrder(claves); assertThat(h.duda()).isNotBlank(); }); }
    void nada(String texto) { assertThat(de(texto)).as(texto).satisfies(h -> { assertThat(h.confianza()).isNull(); assertThat(h.clave()).isNull(); }); }
    void mandadas(String... claves) {
        caso = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, desde, creado_en) values (gen_random_uuid()::text, ?, ?, ?) returning id", Long.class, "52" + T, Timestamp.from(reloj.t), Timestamp.from(reloj.t)); int n = 0;
        for (String c : claves) jdbc.update("insert into piloto_opcion(caso_id, prueba, ronda, numero, propiedad_id, en) values (?, 0, 1, ?, ?, ?)", caso, ++n, propiedades.porClave(c).orElseThrow().id, Timestamp.from(reloj.t.minusSeconds(600)));
    }

    @Test void laNombraDeCualquierForma() {
        for (String t : List.of("Me interesa la propiedad 700001", "clave: 700001", "Hola, info de la 700001 porfa", "700001", "700001--656", "https://century21mexico.com/propiedad/700001_casa-en-burgos", "ID 700001 y me la quedo con la 700001")) segura(t, "700001--656", "MENSAJE");
        assertThat(de("me interesa la propiedad 999999").clave()).as("la nombró aunque no sea nuestra").isEqualTo("999999");
    }
    @Test void unNumeroCualquieraNoEsUnaClave() { propiedad("850000--656", null); for (String t : List.of("Tengo $700001 pesos", "mi presupuesto es 700,001", "marquen al 777 700 001 22", "son 850000 lo que tengo", "código 123456", "700001 pesos")) nada(t); }
    @Test void siNombraVariasDecideUnaPersona() { podria("Me interesan la 700001 y la 700002", "BAJA", "700001", "700002"); }
    @Test void laDescribeYSoloUnaCoincide() {
        podria("Me interesa la casa de Burgos de 3 millones", "MEDIA", "700001--656"); podria("¿sigue disponible la casa de 4 recámaras en burgos?", "MEDIA", "700002--656"); podria("info de la casa en Burgos con alberca", "MEDIA", "700001--656"); podria("el depa en renta de palmira de 18 mil", "MEDIA", "700003--656");
    }
    @Test void siCoincidenVariasONingunaNoAdivina() { podria("me interesa la casa de Burgos", "BAJA", "700001--656", "700002--656"); podria("¿sigue disponible la casa?", "BAJA"); podria("la casa de Burgos de 9 millones", "BAJA"); podria("vi https://www.inmuebles24.com/propiedades/casa-12345678.html", "BAJA"); }
    @Test void buscarNoEsPedirUna() { for (String t : List.of("Hola", "Busco casa en Burgos de 3 millones", "¿Tienen casas en Burgos?", "Quiero vender mi casa", "necesito un departamento en renta en Palmira")) nada(t); }
    @Test void laSegundaEsLaQueSeLeMando() {
        nada("me gustó la segunda"); mandadas("700003", "700001", "700004"); segura("Me gustó la segunda", "700001--656", "OPCION"); segura("la 3 porfa", "700004--656", "OPCION"); segura("quiero ver la última", "700004--656", "OPCION"); segura("opción 1", "700003--656", "OPCION");
        podria("me gustó una de las que me mandaron", "BAJA", "700003--656", "700001--656", "700004--656"); podria("la 7", "BAJA", "700003--656", "700001--656", "700004--656"); nada("el 2 de enero puedo"); nada("a la 1 pm"); nada("es la primera vez que busco");
        assertThat(cual.de("la segunda", "", "", "7779998888", reloj.t).clave()).as("no se mezcla con otra persona").isNull(); pasan(60 * 24 * 31); nada("la segunda");
    }
    @Test void laUltimaRondaManda() { mandadas("700001", "700002"); jdbc.update("insert into piloto_opcion(caso_id, prueba, ronda, numero, propiedad_id, en) values (?, 0, 2, 3, ?, ?)", caso, propiedades.porClave("700003").orElseThrow().id, Timestamp.from(reloj.t)); segura("me quedo con la primera", "700003--656", "OPCION"); podria("la que me mandaron", "MEDIA", "700003--656"); }
    @Test void loRetiradoNoSeSugierePeroSiSeReconocePorClave() { Propiedad p = propiedades.porClave("700001").orElseThrow(); p.estado = "CERRADA"; propiedades.save(p); podria("la casa de Burgos de 3 millones", "BAJA"); segura("la propiedad 700001", "700001--656", "MENSAJE"); }
    @Test void elAnuncioSugierePeroElMensajeManda() {
        assertThat(cual.de("Info", "", "Casa en Burgos con alberca $3,000,000", T, reloj.t)).satisfies(h -> { assertThat(h.confianza()).isEqualTo("MEDIA"); assertThat(h.origen()).isEqualTo("ANUNCIO"); assertThat(h.candidatas()).containsExactly("700001--656"); });
        assertThat(cual.de("me interesa la 700002", "", "Casa clave 700001", T, reloj.t).clave()).isEqualTo("700002"); assertThat(cual.de("Info", "700004", "Casa clave 700001", T, reloj.t).origen()).isEqualTo("PRODUCTO");
    }
    /** 21Online anuncia con GI-1234567 y la oficina usa 700001: es la misma casa. */
    @Test void laClaveDelAnuncioYLaDeLaOficinaSonLaMisma() {
        String llamada = "GI-1889365 | 700001 | Burgos"; assertThat(propiedades.porClave("GI-1889365")).isEmpty();
        cual.anota("k1", "c", T, "Info", new tools.jackson.databind.ObjectMapper().valueToTree(Map.of("ad", Map.of("adId", "9", "name", llamada))), "whatsapp", reloj.t, reloj.t);
        assertThat(jdbc.queryForObject("select clave from zernio_evento where id = 'k1'", String.class)).isEqualTo("700001"); assertThat(propiedades.porClave("gi-1889365").orElseThrow().clave).isEqualTo("700001--656");
        segura("me interesa la GI-1889365", "700001--656", "MENSAJE"); segura("la GI-1889365, antes 700001", "700001--656", "MENSAJE"); podria("la GI-1889365 y la 700002", "BAJA", "700001", "700002");
        assertThat(cual.nombra(llamada)).containsExactly("700001--656", null);
    }
    @Test void loQueEscribeUnClienteNoEnsenaClaves() { cual.anota("k2", "c", T, "GI-1889365 | 700001 |", new tools.jackson.databind.ObjectMapper().createObjectNode(), "whatsapp", reloj.t, reloj.t); assertThat(propiedades.porClave("GI-1889365")).isEmpty(); }
    @Test void laGiDesconocidaSoloSeSugiereYUnaPersonaLaConfirma() {
        casa("GI-CB73DD8CBD15", "Casa", "Colinas de Altar, Temixco", 1300000, 3, "VENTA", ""); String a = "GI-1921551 | Colinas de Altar"; assertThat(cual.nombra(a)).containsExactly(null, "GI-CB73DD8CBD15"); assertThat(propiedades.porClave("GI-1921551")).isEmpty();
        cual.confirma(a, propiedades.porClave("GI-CB73DD8CBD15").orElseThrow().id, "Oficina"); assertThat(propiedades.porClave("GI-1921551").orElseThrow().clave).isEqualTo("GI-CB73DD8CBD15"); assertThat(cual.nombra(a)).containsExactly("GI-CB73DD8CBD15", null);
        cual.confirma(a, propiedades.porClave("700001").orElseThrow().id, "Oficina"); assertThat(propiedades.porClave("GI-1921551").orElseThrow().clave).as("la corrige una persona").isEqualTo("700001--656");
    }
}
