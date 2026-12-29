package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Recomendador;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

/** Lo que el recomendador de clientes no debe ofrecer. */
class RecomendadorTest extends Base {
    @Autowired Recomendador recomendador;
    Propiedad con(String clave, String caracteristicas) { Propiedad p = propiedad(clave, null); p.caracteristicas = caracteristicas; p.fichaUrl = "https://sitio.invalid/" + clave; p.descripcion = "Casa."; return propiedades.save(p); }
    @Test void siLaFichaDiceMenosLugaresNoSeOfreceYSiNoLoDiceSi() {
        con("730001", "Estacionamientos: 1."); con("730002", "Estacionamientos: 3."); con("730003", "");
        assertThat(recomendador.elegir(new HashMap<>(Map.of("operacion", "VENTA", "estacionamientos", 3)), Set.of()).propiedades()).extracting(p -> p.clave).containsExactlyInAnyOrder("730002", "730003");
        assertThat(recomendador.elegir(new HashMap<>(Map.of("operacion", "VENTA")), Set.of()).propiedades()).hasSize(3);
    }
}
