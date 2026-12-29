package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.asignacion.FuenteLeads21.*;
import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.Asesor;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.*;

/** Fuentes de leads contra un 21Online SIMULADO, con cada respuesta que podría dar. Prueba a Salvia, no a 21Online. */
class Entradas21Test extends Base {
    @Autowired Entradas21 entradas; @Autowired Control control; @MockitoBean FuenteLeads21 fuente; @MockitoSpyBean Espejo21 espejo;
    static final String T = "7771110001";
    @BeforeEach void arma() {
        jdbc.execute("truncate espejo21, espejo21_cambio, entrada21, zernio_evento, asignacion_cambio, c21_consumo restart identity cascade"); jdbc.update("update asignacion_control set valor = case clave when 'fuente_leads' then 'si' when 'api_mes' then '100000' else 'no' end where clave in ('fuente_leads','api_mes','emergencia')");
        Asesor beto = asesor("Beto Dos", "7770000002"); beto.externoId = "m2"; asesores.save(beto); propiedad("700001--656", beto); propiedad("700002--656", beto); doNothing().when(espejo).prospectos(); doReturn(true).when(espejo).listo("Lead");
    }
    boolean pide(String origen, String clave) { return entradas.pedir(new Solicitud(origen, "Persona Ficticia", "+521" + T, null, "Me interesa", "Venta", clave)); }
    void crea(String k, String de, String casa) { jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) values ('Lead', ?, ?::jsonb, now(), now())", k, "{\"LeadKey\":\"" + k + "\",\"Phones\":[{\"number\":\"" + T + "\"}],\"AssignedMemberKey\":\"" + de + "\"" + (casa == null ? "" : ",\"InterestListingKey\":\"" + casa + "\"") + "}"); }
    void simula(Runnable x) { doAnswer(i -> { x.run(); return null; }).when(fuente).mandar(any()); }
    void vueltas(int n) { for (int i = 0; i < n; i++) { entradas.vuelta(); pasan(3); } }
    String estado(String origen) { return jdbc.queryForObject("select estado from entrada21 where origen = ?", String.class, origen); }
    void mandadas(int n) { verify(fuente, times(n)).mandar(any()); }

    @Test void quedaConSuPropiedadYCaptadoraYSeBorranSusDatos() { simula(() -> crea("l1", "m2", "700001")); pide("a", "700001"); vueltas(2); assertThat(jdbc.queryForMap("select * from entrada21")).containsEntry("estado", "CONFIRMADA").containsEntry("lead_key", "l1").containsEntry("datos", null); mandadas(1); }
    @Test void elMismoAvisoOLaMismaPeticionNoSeRepiten() { assertThat(pide("a", "700001")).isTrue(); assertThat(pide("a", "700001")).isFalse(); assertThat(pide("b", "700001--656")).isFalse(); simula(() -> crea("l1", "m2", "700001")); vueltas(4); mandadas(1); }
    @Test void dosPropiedadesDeLaMismaPersonaVanDeUnaEnUna() { pide("a", "700001"); pide("b", "700002"); vueltas(1); mandadas(1); assertThat(estado("b")).isEqualTo("PENDIENTE"); crea("l1", "m2", "700001"); vueltas(3); assertThat(estado("a")).isEqualTo("CONFIRMADA"); assertThat(estado("b")).isEqualTo("YA_EXISTIA"); mandadas(1); }
    @Test void siNoContestaPeroSiLaGuardoSeConfirma() { simula(() -> { crea("l1", "m2", "700001"); throw new IllegalStateException("se cortó"); }); pide("a", "700001"); vueltas(2); assertThat(estado("a")).isEqualTo("CONFIRMADA"); mandadas(1); }
    @Test void siNuncaApareceQuedaComoIncidenciaYNoSeReenvia() { simula(() -> { throw new IllegalStateException("se cortó"); }); pide("a", "700001"); vueltas(15); assertThat(estado("a")).isEqualTo("INCIDENCIA"); mandadas(1); }
    @Test void siLaRechazaTerminaAhi() { simula(() -> { throw new Rechazo("Clave desconocida"); }); pide("a", "700001"); vueltas(3); assertThat(estado("a")).isEqualTo("RECHAZADA"); mandadas(1); }
    @Test void siQuedoSinPropiedadOConOtraPersonaSeDice() { simula(() -> crea("l1", "m2", null)); pide("a", "700001"); vueltas(2); assertThat(estado("a")).isEqualTo("DIFERENTE"); jdbc.execute("truncate espejo21, entrada21"); simula(() -> crea("l2", "m9", "700001")); pide("b", "700001"); vueltas(2); assertThat(estado("b")).isEqualTo("DIFERENTE"); }
    @Test void siDuplicoSeAvisa() { simula(() -> { crea("l1", "m2", "700001"); crea("l2", "m2", "700001"); }); pide("a", "700001"); vueltas(2); assertThat(estado("a")).isEqualTo("INCIDENCIA"); }
    @Test void aQuienYaEstaOYaEscribioNoSeLeManda() { crea("l1", "m3", null); pide("a", "700001"); vueltas(1); assertThat(estado("a")).isEqualTo("YA_EXISTIA"); jdbc.update("delete from espejo21"); jdbc.update("insert into zernio_evento(id, tipo, telefono, dicho_en, recibido_en) values ('z', 'message.received', ?, now(), now())", T); pide("b", "700001"); vueltas(1); assertThat(estado("b")).isEqualTo("YA_EXISTIA"); mandadas(0); }
    @Test void unReinicioAMediasSoloComprueba() { pide("a", "700001"); jdbc.update("update entrada21 set estado = 'ENVIANDO', enviada_en = ?", java.sql.Timestamp.from(reloj.t)); crea("l1", "m2", "700001"); vueltas(2); assertThat(estado("a")).isEqualTo("CONFIRMADA"); mandadas(0); }
    @Test void variasCopiasALaVezMandanUna() throws Exception { simula(() -> crea("l1", "m2", "700001")); try (var x = Executors.newFixedThreadPool(6)) { for (var f : x.invokeAll(Collections.nCopies(12, () -> pide("a", "700001")))) f.get(); for (var f : x.invokeAll(Collections.nCopies(12, () -> { entradas.vuelta(); return null; }))) f.get(); } mandadas(1); }
    @Test void apagadaDetenidaOSinLecturaNoManda() {
        pide("a", "700001"); jdbc.update("update asignacion_control set valor = 'no' where clave = 'fuente_leads'"); entradas.vuelta(); jdbc.update("update asignacion_control set valor = 'si' where clave in ('fuente_leads','emergencia')"); entradas.vuelta(); jdbc.update("update asignacion_control set valor = 'no' where clave = 'emergencia'");
        doReturn(false).when(espejo).listo("Lead"); entradas.vuelta(); doReturn(true).when(espejo).listo("Lead"); when(fuente.falta()).thenReturn("sin documentar"); entradas.vuelta(); mandadas(0); assertThat(estado("a")).isEqualTo("PENDIENTE");
    }
    @Test void loIncompletoNoEntra() { assertThatThrownBy(() -> pide("a", "no-existe")).isInstanceOf(IllegalArgumentException.class); assertThatThrownBy(() -> entradas.pedir(new Solicitud("a", "X", "123", null, null, null, "700001"))).isInstanceOf(IllegalArgumentException.class); assertThat(jdbc.queryForObject("select count(*) from entrada21", Integer.class)).isZero(); }
}
