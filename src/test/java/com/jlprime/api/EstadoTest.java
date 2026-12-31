package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.web.Estado;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;

/** Tener la llave no es estar conectado, y lo que no se puede medir no se cuenta como desatendido. */
@WithMockUser(roles = "ADMIN")
class EstadoTest extends Base {
    @Autowired com.jlprime.api.asignacion.Control control; @Autowired org.springframework.context.ApplicationContext ctx; @Autowired com.jlprime.api.bot.Reportes reportes;
    private Estado estado() { return org.springframework.test.util.AopTestUtils.getTargetObject(ctx.getBean(Estado.class)); }
    private Estado.Pieza pieza(String n) { return ((java.util.List<?>) estado().ver().get("piezas")).stream().map(x -> (Estado.Pieza) x).filter(x -> x.nombre().startsWith(n)).findFirst().orElseThrow(); }

    @Test void configuradoNoEsConectado() {
        assertThat(pieza("WhatsApp").estado()).isEqualTo(Estado.Como.SIN_COMPROBAR); assertThat(pieza("21Online").estado()).isEqualTo(Estado.Como.INCOMPLETO); assertThat(pieza("Control").estado()).isEqualTo(Estado.Como.APAGADO); assertThat(pieza("Base").estado()).isEqualTo(Estado.Como.CONECTADO);
        asesor("Ana Uno", "7770000001"); llega("7771110001", "Hola", null); envia(); assertThat(pieza("WhatsApp").estado()).isIn(Estado.Como.SIN_COMPROBAR, Estado.Como.CONECTADO);
        assertThat(estado().ver().toString()).doesNotContain("falso", "secreto", "solo-para-pruebas");
    }
    @Test void robotGoogleYFichasDicenLaVerdadSinEstarConectados() {
        assertThat(pieza("Robot").estado()).isEqualTo(Estado.Como.APAGADO); assertThat(pieza("Google").estado()).isEqualTo(Estado.Como.INCOMPLETO); assertThat(pieza("Fichas").estado()).isEqualTo(Estado.Como.APAGADO);
        jdbc.update("update piloto_control set fichas_desde = now()"); assertThat(pieza("Fichas")).satisfies(p -> { assertThat(p.estado()).isEqualTo(Estado.Como.SIN_COMPROBAR); assertThat(p.detalle()).contains("0 avisos"); });
    }
    @SuppressWarnings("unchecked") @Test void elConsumoSeEstimaSoloConDiasCompletos() {
        jdbc.update("insert into c21_consumo values ('2026-12-16', 100)"); var c = (Estado.Consumo) estado().ver().get("consumo21"); assertThat(c.alCierre()).isNull(); assertThat(c.hoy()).isEqualTo(100);
        jdbc.update("insert into c21_consumo values ('2026-12-14', 400), ('2026-12-15', 600), ('2026-11-30', 9999)"); c = (Estado.Consumo) estado().ver().get("consumo21"); assertThat(c.van()).isEqualTo(1100); assertThat(c.alCierre()).as("500 al día por 16 días que quedan, más lo ya gastado").isEqualTo(9000); assertThat(c.nivel()).isEqualTo("BIEN");
    }
    @Test void loQueVieneDe21OnlineNoCuentaComoSinAtender() {
        var a = asesor("Ana Uno", "7770000001"); var l = llega("7771110001", "Hola", null); l = ver(l); l.externoId = "x1"; l.importadoEn = reloj.ahora(); l.asesorId = a.id; l.atendidoEn = reloj.ahora().plusSeconds(60); leads.save(l); pasan(5);
        var r = reportes.ahora().cifras; assertThat(r).containsEntry("Atendidos por su asesor", 0L).containsEntry("Prospectos de 21Online, sin medir su atención", 1L).doesNotContainKey("Minutos promedio del aviso al primer mensaje");
    }
}
