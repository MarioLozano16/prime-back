package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jlprime.api.modelo.*;
import com.jlprime.api.bot.Reportes;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

/** De la visita al cierre (pasos 3 a 5 del documento original). */
class SeguimientoTest extends Base {
    @Autowired Reportes reportes;
    @BeforeEach void apagado() { ajuste("no"); }
    @AfterEach void deja() { ajuste("no"); }
    void ajuste(String v) { jdbc.update("update ajuste set valor = ? where clave = 'seguimiento_negociacion'", v); }
    List<String> abiertas() { return jdbc.queryForList("select tipo from alerta where not resuelta and lead_id is not null and tipo in ('CITA_SIN_CONFIRMAR','SIN_REPORTE','SEGUIMIENTO') order by id", String.class); }
    long eventos(String tipo) { return jdbc.queryForObject("select count(*) from lead_evento where tipo = ?", Long.class, tipo); }
    Lead caso() { Asesor x = asesor("Ana Prueba", "7770000001"); guardia(x, "2026-12-16"); Lead l = llega("7771112233", "Hola", null); motor.asignar(l); envia(); return ver(l); }

    @Test void visitaSinConfirmarYSinReporte() {
        Lead l = caso(); Cita c = citas.proponer(l.id, java.time.LocalDateTime.parse("2026-12-17T09:00").atZone(com.jlprime.api.reparto.Horario.ZONA).toInstant(), "Oficina");
        citas.supervisar(); citas.supervisar(); assertThat(abiertas()).containsExactly("CITA_SIN_CONFIRMAR");
        assertThat(jdbc.queryForObject("select texto from alerta where tipo = 'CITA_SIN_CONFIRMAR'", String.class)).endsWith("Falta: cliente, asesor, acceso");
        for (String q : List.of("cliente", "asesor", "acceso")) citas.cambiar(c.id, q, "x");
        citas.supervisar(); assertThat(abiertas()).isEmpty();
        a("2026-12-17T16:00"); citas.supervisar(); assertThat(abiertas()).containsExactly("SIN_REPORTE");
        citas.reporte(c.id, "Le gustó", "x"); citas.supervisar(); assertThat(abiertas()).isEmpty();
    }
    @Test void propietarioRecuerdaElEstudioUnaVezYNadaDeNoche() {
        Lead l = caso(); jdbc.update("update lead set tipo = 'VENDEDOR' where id = ?", l.id);
        a("2026-12-16T22:00"); citas.supervisar(); assertThat(eventos("ESTUDIO")).isZero();
        a("2026-12-17T10:00"); enviados.clear(); citas.supervisar(); citas.supervisar(); envia();
        assertThat(eventos("ESTUDIO")).isEqualTo(1); assertThat(enviados).hasSize(1).allMatch(s -> s.para.equals("ASESOR") && s.cuerpo.contains("estudio de mercado"));
    }
    @Test void tresDiasDeSilencioEnLaNegociacion() {
        Lead l = caso(); bot.guardar(l, "PERSONA", "Le mando los requisitos", "WHATSAPP", null, null); jdbc.update("update lead set etapa = 'NEGOCIACION' where id = ?", l.id);
        a("2026-12-18T10:00"); citas.supervisar(); assertThat(eventos("SILENCIO")).isZero();
        a("2026-12-21T10:00"); enviados.clear(); citas.supervisar(); envia();
        assertThat(abiertas()).containsExactly("SEGUIMIENTO"); assertThat(enviados).isEmpty();                       // apagado: al cliente no le llega nada
        ajuste("si"); citas.supervisar(); envia(); assertThat(enviados).isEmpty();                                   // y encenderlo no repite el mismo silencio
        bot.guardar(ver(l), "PERSONA", "¿Pudo verlo?", "WHATSAPP", null, null); a("2026-12-28T10:00"); citas.supervisar(); citas.supervisar(); envia();
        assertThat(enviados).hasSize(1).allMatch(s -> s.para.equals("CLIENTE") && "negociacion_recordatorio".equals(s.extra.get("plantilla")));
        jdbc.update("update cliente set baja = true"); bot.guardar(ver(l), "PERSONA", "Quedo atenta", "WHATSAPP", null, null); a("2027-01-05T10:00"); citas.supervisar(); envia(); assertThat(enviados).hasSize(1);
    }
    @Test void elReporteDiceLoDetenidoYLoFirmado() {
        Lead l = caso(); jdbc.update("update lead set etapa = 'VISITA', etapa_en = ? where id = ?", java.sql.Timestamp.from(reloj.t.minusSeconds(8 * 86400)), l.id);
        a("2026-12-16T20:31"); reportes.vuelta();
        assertThat(jdbc.queryForObject("select texto from reporte where tipo = 'NOCHE'", String.class)).contains("De la visita al cierre\nDetenidos en Visita (más de 7 días): 1.").doesNotContain("Negociación");
    }
    @Test void propuestaSeEstancaALosQuinceYNegociacionALosTreinta() {
        Lead l = caso(); String sql = "update lead set etapa = ?, etapa_en = ? where id = ?", ver = "select texto from reporte where tipo = 'NOCHE' order by id desc limit 1"; int dia = 16;
        for (Object[] x : new Object[][] {{"PROPUESTA", 14, false}, {"PROPUESTA", 16, true}, {"NEGOCIACION", 29, false}, {"NEGOCIACION", 31, true}}) {
            a("2026-12-" + dia++ + "T20:31"); jdbc.update(sql, x[0], java.sql.Timestamp.from(reloj.t.minusSeconds((Integer) x[1] * 86400L)), l.id); reportes.vuelta(); String t = jdbc.queryForObject(ver, String.class);
            if ((Boolean) x[2]) assertThat(t).contains(x[0].equals("PROPUESTA") ? "Detenidos en Propuesta (más de 15 días): 1" : "Detenidos en Negociación (más de 30 días): 1"); else assertThat(t).doesNotContain("Detenidos en");
        }
    }
    @Test void siLaHoraSeOcupoMientrasTantoNoSeConfirma() {
        Lead l = caso(); Cita c = citas.proponer(l.id, java.time.LocalDateTime.parse("2026-12-17T11:00").atZone(com.jlprime.api.reparto.Horario.ZONA).toInstant(), "Oficina"); citas.cambiar(c.id, "asesor", "x"); citas.cambiar(c.id, "acceso", "x");
        jdbc.update("insert into asesor_pausa(asesor_id, desde, hasta, motivo, quien, en) values (?, ?, ?, 'comida', 'D', now())", c.asesorId, java.sql.Timestamp.from(c.inicio), java.sql.Timestamp.from(c.inicio.plusSeconds(1800))); citas.cambiar(c.id, "cliente", "x");
        assertThat(citasRepo.findById(c.id).orElseThrow().estado).isEqualTo("PROPUESTA"); assertThat(alertas.findAll()).anyMatch(a -> a.tipo.equals("REAGENDAR")); jdbc.update("delete from asesor_pausa"); citas.cambiar(c.id, "asesor", "x"); assertThat(citasRepo.findById(c.id).orElseThrow().estado).isEqualTo("CONFIRMADA");
    }
}
