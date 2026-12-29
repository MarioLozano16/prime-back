package com.jlprime.api.asistente;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.asistente.Buscador.*;
import com.jlprime.api.asistente.Origen.Casa;
import com.jlprime.api.modelo.Propiedad;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Las frases con las que de verdad se pide una propiedad. Inventario inventado. */
class BuscadorTest {
    static Casa casa(long id, String tipo, String op, String zona, long precio, Integer rec, Integer cajones, String texto) { Propiedad p = new Propiedad(); p.id = id; p.clave = "7" + id; p.tipo = tipo; p.operacion = op; p.zona = zona; p.precio = BigDecimal.valueOf(precio); p.recamaras = rec; p.descripcion = texto; p.titulo = tipo + " en " + zona; return new Casa(p, null, null, null, cajones, null, null, null, null); }
    static final List<Casa> HAY = List.of(
        casa(1, "Casa", "VENTA", "Vista Hermosa, Cuernavaca", 3_900_000, 3, 3, "Casa de una planta con alberca y jardín."),
        casa(2, "Casa", "VENTA", "Delicias, Cuernavaca", 2_000_000, 3, null, "Casa con jardín."),
        casa(3, "Casa", "VENTA", "Delicias, Cuernavaca", 3_500_000, 3, 1, "Casa de dos niveles, sin alberca."),
        casa(4, "Departamento", "VENTA", "Lomas de la Selva, Cuernavaca", 2_100_000, 2, 1, "Departamento con terraza."),
        casa(5, "Casa", "RENTA", "Vista Hermosa, Cuernavaca", 25_000, 3, 2, "Casa con alberca y jardín."),
        casa(6, "Casa", "VENTA", "Burgos, Temixco", 3_800_000, 4, 4, "Residencia con alberca, jardín amplio."),
        casa(7, "Casa", "VENTA", "Vista Hermosa, Cuernavaca", 4_300_000, 4, 3, "Casa con alberca."));
    static Resultado busca(String t) { return Buscador.buscar(HAY, Buscador.leer(t, null, HAY)); }
    static List<Long> ids(List<Hallazgo> hs) { return hs.stream().map(h -> h.casa().p().id).toList(); }

    @Test void casaEnCuernavacaHastaCuatroMillonesConAlbercaYTresHabitaciones() {
        var f = Buscador.leer("casa en Cuernavaca de hasta 4 millones con alberca y tres habitaciones", null, HAY); assertThat(f.max).isEqualByComparingTo("4000000"); assertThat(f.recamaras).isEqualTo(3); assertThat(f.caracteristicas).containsExactly("alberca"); assertThat(f.flexible).isFalse();
        var r = Buscador.buscar(HAY, f); assertThat(ids(r.exactas())).as("primero la que sí la tiene; luego la que no lo dice, aunque cueste la mitad").containsExactly(1L, 2L); assertThat(r.exactas().getFirst().razones()).contains("dentro de tu presupuesto", "cumple: alberca", "tiene 3 recámaras"); assertThat(r.exactas().get(1).porConfirmar()).containsExactly("alberca");
        assertThat(r.alternativas()).allMatch(h -> !h.difiere().isEmpty()); assertThat(r.alternativas()).filteredOn(h -> h.casa().p().id == 3).first().satisfies(h -> assertThat(h.difiere()).containsExactly("no tiene alberca")); assertThat(r.alternativas()).filteredOn(h -> h.casa().p().id == 7).first().satisfies(h -> assertThat(h.difiere()).containsExactly("pasa de tu presupuesto"));
    }
    @Test void cercaDeAceptaElMunicipioYDiceQueNoMidioLaDistancia() {
        var f = Buscador.leer("busco casa en venta, algo cerca de Vista Hermosa", null, HAY); assertThat(f.zona).isEqualTo("Vista Hermosa"); assertThat(f.cerca).isTrue(); var r = Buscador.buscar(HAY, f);
        assertThat(ids(r.exactas()).subList(0, 2)).containsExactlyInAnyOrder(1L, 7L); assertThat(ids(r.exactas())).contains(2L, 3L).doesNotContain(6L); assertThat(r.exactas().getLast().razones().toString()).contains("mismo municipio que Vista Hermosa", "distancia no está medida");
        assertThat(ids(busca("casa en venta en Vista Hermosa").exactas())).containsExactlyInAnyOrder(1L, 7L);
    }
    @Test void unaColoniaQueSoloEstaEnElInventarioTambienSeEntiende() { assertThat(Buscador.leer("departamento en lomas de la selva", null, HAY).zona).isEqualTo("Lomas de la Selva"); }
    @Test void departamentoParaInversionEsCompra() { var f = Buscador.leer("departamento para inversión", null, HAY); assertThat(f.inversion).isTrue(); assertThat(f.operacion).isEqualTo("VENTA"); assertThat(ids(Buscador.buscar(HAY, f).exactas())).containsExactly(4L); }
    @Test void casaDeUnaPlanta() { var r = busca("casa en venta de una planta"); assertThat(ids(r.exactas()).getFirst()).isEqualTo(1L); assertThat(ids(r.exactas())).as("la de dos niveles no cumple").doesNotContain(3L); assertThat(r.exactas().get(1).porConfirmar()).containsExactly("un nivel"); }
    @Test void jardinYEstacionamientoParaTresCoches() {
        var f = Buscador.leer("casa en venta con jardín y estacionamiento para tres coches", null, HAY); assertThat(f.cajones).isEqualTo(3); assertThat(f.caracteristicas).containsExactly("jardín"); var r = Buscador.buscar(HAY, f);
        assertThat(ids(r.exactas()).subList(0, 2)).containsExactlyInAnyOrder(1L, 6L); assertThat(r.exactas()).filteredOn(h -> h.casa().p().id == 2).first().satisfies(h -> assertThat(h.porConfirmar()).contains("lugares de estacionamiento")); assertThat(Buscador.leer("casa con 2 estacionamientos", null).cajones).isEqualTo(2);
    }
    @Test void parecidasPeroMasEconomicas() {
        var m = new Memoria(); m.seleccion = "71"; var o = Interprete.leer("parecidas pero más económicas", m); assertThat(o.que()).isEqualTo("buscar_propiedades_similares"); assertThat(o.dato()).containsEntry("clave", "71").containsEntry("mas_economicas", true);
        var hs = Buscador.similares(HAY, HAY.getFirst(), true); assertThat(ids(hs)).containsExactly(3L, 6L); assertThat(hs).allMatch(h -> h.casa().p().precio.compareTo(HAY.getFirst().p().precio) < 0); assertThat(hs.getFirst().razones()).containsExactly("mismo municipio", "cuesta $400,000 MXN menos");
        assertThat(ids(Buscador.similares(HAY, HAY.getFirst(), false))).containsExactly(7L, 3L, 6L); assertThat(Interprete.leer("parecidas pero más económicas", new Memoria()).que()).as("sin saber a cuál, pregunta").isEqualTo("DICE");
    }
    @Test void casasSimilaresAUnaClave() { var o = Interprete.leer("casas similares a la 631049", new Memoria()); assertThat(o.que()).isEqualTo("buscar_propiedades_similares"); assertThat(o.dato()).containsEntry("clave", "631049").containsEntry("mas_economicas", false); }
    @Test void loIndispensableNoEsLoMismoQueUnaPreferencia() {
        var f = Buscador.leer("casa en venta con jardín, de preferencia con alberca", null, HAY); assertThat(f.caracteristicas).containsExactly("jardín"); assertThat(f.deseables).containsExactly("alberca"); var r = Buscador.buscar(HAY, f);
        assertThat(ids(r.exactas()).subList(0, 2)).as("tiene las dos").containsExactlyInAnyOrder(1L, 6L); assertThat(ids(r.exactas())).as("sin alberca no se descarta").contains(3L); assertThat(r.exactas()).filteredOn(h -> h.casa().p().id == 3).first().satisfies(h -> assertThat(h.razones()).contains("sin alberca, que era preferencia"));
    }
    @Test void elTopeFirmeNoSePasaYElFlexibleHastaDiezPorCiento() {
        assertThat(ids(busca("casa en venta en Vista Hermosa de hasta 4 millones").exactas())).containsExactly(1L); var f = Buscador.leer("casa en venta en Vista Hermosa de alrededor de 4 millones", null, HAY); assertThat(f.flexible).isTrue();
        assertThat(Buscador.buscar(HAY, f).exactas()).filteredOn(h -> h.casa().p().id == 7).first().satisfies(h -> assertThat(h.razones()).contains("pasa un poco de tu presupuesto, que es flexible"));
    }
    @Test void enDolaresSoloSeBuscaEnDolares() { var f = Buscador.leer("casa en venta de hasta 4 millones de dólares", null, HAY); assertThat(f.moneda).isEqualTo("USD"); assertThat(Buscador.buscar(HAY, f).exactas()).isEmpty(); }
}
