package com.jlprime.api.asignacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import org.junit.jupiter.api.Test;

/** Qué se le recomienda a Dirección: ninguna opción se fuerza y el robot permanente nunca sale solo. */
class RecomendacionTest {
    private static String opcion(long total, long correctas, long incorrectas, long posibles, long automatizables, long prevenibles, long cobertura) {
        Map<String, Object> r = new HashMap<>(); r.put("total", total); r.put("correctas", correctas); r.put("incorrectas", incorrectas); r.put("posibles", posibles); r.put("sin_responsable", 0L); r.put("automatizables", automatizables); r.put("prevenibles", prevenibles);
        return (String) Campana.recomendar(r, cobertura, 14 * 86400, true).get("opcion");
    }
    @Test void cadaOpcionTieneSuRazon() {
        assertThat(opcion(3, 3, 0, 0, 0, 0, 100)).as("pocos prospectos").isEqualTo("F"); assertThat(opcion(400, 300, 5, 0, 0, 0, 60)).as("muchas horas sin datos").isEqualTo("F"); assertThat(opcion(400, 2, 1, 0, 0, 10, 100)).as("casi nada comprobado").isEqualTo("F");
        assertThat(opcion(400, 20, 2, 5, 1, 300, 100)).as("llegan sin clave").isEqualTo("B"); assertThat(opcion(400, 300, 5, 5, 5, 20, 100)).as("pocas excepciones").isEqualTo("A"); assertThat(opcion(400, 200, 60, 10, 50, 20, 100)).as("repetidas y comprobadas").isEqualTo("D"); assertThat(opcion(400, 200, 30, 40, 5, 20, 100)).as("las decide una persona").isEqualTo("C");
    }
    @Test void elRitmoSaleDeLosDiasObservados() {
        Map<String, Object> r = new HashMap<>(Map.of("total", 400L, "correctas", 200L, "incorrectas", 28L, "posibles", 0L, "sin_responsable", 0L, "automatizables", 14L, "prevenibles", 0L));
        assertThat(Campana.recomendar(r, 100, 14 * 86400, true).toString()).contains("incorrectasPorDia=2", "incorrectasPorSemana=14", "incorrectasPorMes=60", "automatizablesPorMes=30");
    }
}
