package com.jlprime.api.asistente;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Más de cien maneras de preguntar y lo que se entiende de cada una. IA: se lo deja a la inteligencia artificial. BUSCA: es una búsqueda y se entiende también sin IA. */
class ConsultasTest {
    private static String entiende(String t) {
        var o = Interprete.leer(t, new Memoria()); if (o == null) return Interprete.busqueda(t, new Memoria()) == null ? "IA" : "BUSCA"; var d = new TreeMap<>(o.dato()); d.remove("dias"); return o.que() + (d.isEmpty() || o.que().equals("DICE") ? "" : " " + d);
    }
    @Test void cadaPreguntaLlegaADondeDebe() throws Exception {
        var mal = new ArrayList<String>(); int n = 0;
        for (String l : Files.readAllLines(Path.of("src/test/resources/consultas-asistente.txt"))) { String[] x = l.split(" => "); String da = entiende(x[0]); n++; if (!da.equals(x[1])) mal.add(x[0] + ": " + da + " en vez de " + x[1]); }
        assertThat(mal).isEmpty(); assertThat(n).isGreaterThan(100);
    }
}
