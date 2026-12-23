package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jlprime.api.modelo.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Con el número del piloto puesto, nada sale a nadie más: tampoco a un asesor real dado de alta. */
@TestPropertySource(properties = "jlprime.whatsapp.solo-numeros=+52 1 777 999 0001")
class PilotoTest extends Base {
    @org.springframework.beans.factory.annotation.Autowired com.jlprime.api.bot.Reportes reportes;
    @Test void soloSaleAlNumeroAutorizadoYSinFaltas() {
        Asesor x = asesor("Ana Uno", "7770000001"); guardia(x, "2026-12-16"); Lead l = llega("7779990001", "Busco casa", null); motor.vuelta(); envia(); corre(12);
        assertThat(enviados).isNotEmpty().allSatisfy(s -> assertThat(s.telefono).isEqualTo("7779990001"));
        assertThat(salidas.findAll().stream().filter(s -> s.para.equals("ASESOR")).toList()).isNotEmpty().allSatisfy(s -> assertThat(s.estado).isEqualTo("SIN_CANAL")); assertThat(faltas.count()).isZero(); assertThat(ver(l).id).isNotNull();
        a("2026-12-16T20:30"); enviados.clear(); reportes.vuelta(); reportes.vuelta(); envia();
        assertThat(enviados).singleElement().satisfies(s -> { assertThat(s.tipo).isEqualTo("TEXTO"); assertThat(s.cuerpo).startsWith("📊 Reporte del día · 15/12 20:30 a 16/12 20:30 · piloto\n\nClientes recibidos: 1"); });
    }
}
