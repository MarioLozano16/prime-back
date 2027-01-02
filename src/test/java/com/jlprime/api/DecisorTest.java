package com.jlprime.api;

import static com.jlprime.api.asignacion.Decisor.*;
import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.asignacion.Decisor.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;

/** Las reglas solas, sin base ni red. */
class DecisorTest {
    static final Reglas R = new Reglas(10, false), ESTRICTAS = new Reglas(10, true);
    static Persona p(long id, String n) { return new Persona(id, "m" + id, n, true, true, null, "ok", 0, 0, 0, null); }
    static Persona no(long id, String n, boolean conserva) { return new Persona(id, "m" + id, n, false, conserva, "En pausa", "no", 0, 0, 0, null); }
    static final Persona ANA = p(1, "Ana"), BETO = p(2, "Beto"), CARO = p(3, "Caro");
    static Relacion suya(Persona x) { return new Relacion(Lazo.VIGENTE, x, false, "cliente", List.of()); }
    static Interes casa(Persona cap) { return new Interes(Casa.PROPIA, "700001", "ACTIVA", cap, null); }
    static Hechos h(boolean guardia, Solicitud s, Relacion r, Interes i, Set<Long> ya, List<Persona> turno, List<Persona> equipo, String... dudas) { return new Hechos(guardia, s, r, i, ya, true, () -> turno, () -> equipo, List.of(dudas)); }
    static Hechos h(Relacion r, Interes i, Persona... turno) { return h(true, Solicitud.NORMAL, r, i, Set.of(), List.of(turno), List.of(ANA, BETO, CARO)); }

    @Test void suAsesorVaAntesQueElCaptadorYSePideCoordinar() { var d = decidir(h(suya(ANA), casa(BETO), CARO), R); assertThat(d.quien()).isEqualTo("Ana"); assertThat(d.regla()).isEqualTo(SU_ASESOR); assertThat(d.incidencias()).contains("COORDINAR_CAPTADOR"); assertThat(d.descartados()).extracting(Descartado::quien).contains("Beto"); }
    @Test void captadorAntesQueGuardia() { var d = decidir(h(Relacion.NADA, casa(BETO), CARO), R); assertThat(d.regla()).isEqualTo(CAPTADOR); assertThat(d.validos()).containsExactly("m2"); assertThat(d.certeza()).isEqualTo(Certeza.ALTA); }
    @Test void captadorNoDisponiblePasaAGuardiaNoAMenosClientes() { var d = decidir(h(Relacion.NADA, casa(no(2, "Beto", true)), CARO), R); assertThat(d.quien()).isEqualTo("Caro"); assertThat(d.regla()).isEqualTo(GUARDIA); }
    @Test void topeDelCaptador() { var lleno = new Persona(2L, "m2", "Beto", true, true, null, "ok", 10, 0, 0, null); var d = decidir(h(Relacion.NADA, casa(lleno), CARO), R); assertThat(d.quien()).isEqualTo("Caro"); assertThat(d.incidencias()).contains("TOPE_CAPTADOR"); }
    @Test void sinPropiedadVaALaGuardiaConMenosDeHoy() { var con = new Persona(1L, "m1", "Ana", true, true, null, "ok", 0, 3, 0, null); var d = decidir(h(Relacion.NADA, Interes.NADA, con, CARO), R); assertThat(d.quien()).isEqualTo("Caro"); assertThat(d.validos()).as("21Online las turna: las dos valen").containsExactlyInAnyOrder("m1", "m3"); }
    @Test void enPausaConservaASuCliente() { assertThat(decidir(h(suya(no(1, "Ana", true)), Interes.NADA, CARO), R).quien()).isEqualTo("Ana"); var d = decidir(h(suya(no(1, "Ana", false)), Interes.NADA, CARO), R); assertThat(d.que()).isEqualTo(Que.OFICINA); assertThat(d.asesorId()).isNull(); }
    @Test void relacionVencidaNoCuenta() { var d = decidir(h(new Relacion(Lazo.VENCIDO, ANA, false, "hace mucho", List.of()), casa(BETO), CARO), R); assertThat(d.quien()).isEqualTo("Beto"); }
    @Test void siNoSePuedeSaberNoAdivina() { var d = decidir(h(new Relacion(Lazo.INSUFICIENTE, null, false, "no se sabe", List.of()), casa(BETO), CARO), R); assertThat(d.que()).isEqualTo(Que.REVISAR); assertThat(d.faltan()).contains("no se sabe"); assertThat(d.certeza()).isEqualTo(Certeza.BAJA); }
    @Test void propiedadAmbiguaDesconocidaOExterna() {
        assertThat(decidir(h(Relacion.NADA, new Interes(Casa.AMBIGUA, null, null, null, "dos"), CARO), R).que()).isEqualTo(Que.REVISAR); assertThat(decidir(h(Relacion.NADA, new Interes(Casa.DESCONOCIDA, "9", null, null, null), CARO), R).que()).isEqualTo(Que.REVISAR); assertThat(decidir(h(Relacion.NADA, new Interes(Casa.EXTERNA, "9", null, null, null), CARO), R).quien()).isEqualTo("Caro");
    }
    @Test void variasPropiedadesVanALaGuardiaSalvoQueYaTengaAsesor() {
        Interes varias = new Interes(Casa.VARIAS, "1, 2", null, null, null); assertThat(decidir(h(Relacion.NADA, varias, CARO), ESTRICTAS)).satisfies(d -> { assertThat(d.regla()).isEqualTo(GUARDIA); assertThat(d.quien()).isEqualTo("Caro"); assertThat(d.certeza()).isEqualTo(Certeza.ALTA); });
        assertThat(decidir(h(suya(ANA), varias, CARO), R).quien()).isEqualTo("Ana"); assertThat(decidir(h(true, Solicitud.DIRECCION, Relacion.NADA, varias, Set.of(), List.of(CARO), null), R).que()).isEqualTo(Que.DIRECCION);
    }
    @Test void sinCaptadorVisibleSoloSeRevisaAlSupervisar() { assertThat(decidir(h(Relacion.NADA, casa(null), CARO), R).quien()).isEqualTo("Caro"); assertThat(decidir(h(Relacion.NADA, casa(null), CARO), ESTRICTAS).regla()).isEqualTo("CAPTADOR_NO_VISIBLE"); }
    @Test void quienOfreceSuCasaVaALaGuardiaAunqueNombreUnaPropiedad() { assertThat(decidir(h(true, Solicitud.OFRECE, Relacion.NADA, casa(BETO), Set.of(), List.of(CARO), null), R).quien()).isEqualTo("Caro"); }
    @Test void direccionVaPrimero() { assertThat(decidir(h(true, Solicitud.DIRECCION, suya(ANA), casa(BETO), Set.of(), List.of(CARO), null), R).que()).isEqualTo(Que.DIRECCION); }
    @Test void fueraDeGuardiaEsperaPeroElCaptadorNo() { assertThat(decidir(h(false, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), List.of(), null), R).que()).isEqualTo(Que.ESPERAR); assertThat(decidir(h(false, Solicitud.NORMAL, Relacion.NADA, casa(BETO), Set.of(), List.of(), null), R).quien()).isEqualTo("Beto"); }
    @Test void avisarALaOficinaNoCambiaAQuienLeToca() {
        Reglas tarde = new Reglas(10, false, true); Hechos nadie = h(false, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), List.of(), null); assertThat(decidir(nadie, R).incidencias()).isEmpty();
        assertThat(decidir(nadie, tarde)).satisfies(d -> { assertThat(d.que()).isEqualTo(Que.ESPERAR); assertThat(d.quien()).isEqualTo(decidir(nadie, R).quien()); assertThat(d.incidencias()).containsExactly("AVISAR_OFICINA"); });
        assertThat(decidir(h(false, Solicitud.NORMAL, Relacion.NADA, casa(BETO), Set.of(), List.of(), null), tarde).incidencias()).isEmpty();
    }
    @Test void sinGuardiaMenosClientesYSinEquipoConocidoLaOficina() {
        var con = new Persona(1L, "m1", "Ana", true, true, null, "ok", 0, 0, 5, null); assertThat(decidir(h(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), List.of(), List.of(con, BETO)), R)).satisfies(d -> { assertThat(d.quien()).isEqualTo("Beto"); assertThat(d.regla()).isEqualTo(MENOS); });
        assertThat(decidir(h(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), List.of(), null), R).regla()).isEqualTo("SIN_EQUIPO"); assertThat(decidir(h(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(1L, 2L), List.of(), List.of(ANA, BETO)), R).que()).isEqualTo(Que.OFICINA);
    }
    @Test void sinCalendarioNoEsSinGuardia() { var d = decidir(new Hechos(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), false, List::of, () -> { throw new AssertionError("no debe repartir por carga"); }, List.of()), R); assertThat(d.regla()).isEqualTo("SIN_CALENDARIO"); }
    @Test void aQuienYaSeLeOfrecioNoSeLeRepite() { var d = decidir(h(true, Solicitud.NORMAL, suya(ANA), casa(BETO), Set.of(1L, 2L), List.of(BETO, CARO), null), R); assertThat(d.quien()).isEqualTo("Caro"); }
    @Test void unaDudaBajaLaCertezaPeroNoEscondeLaRespuesta() { var d = decidir(h(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(), List.of(CARO), null, "no se ve el mensaje"), R); assertThat(d.quien()).isEqualTo("Caro"); assertThat(d.certeza()).isEqualTo(Certeza.MEDIA); }
    @Test void vendidaRetiradaOCanceladaVaConSuCaptadorYSeAvisa() { for (String e : List.of("CERRADA", "CANCELADA", "PENDIENTE")) assertThat(decidir(h(Relacion.NADA, new Interes(Casa.PROPIA, "700001", e, BETO, null), CARO), R)).satisfies(d -> { assertThat(d.quien()).isEqualTo("Beto"); assertThat(d.incidencias()).contains("PROPIEDAD_NO_DISPONIBLE"); }); }
    @Test void siLaCaptadoraEstaDeGuardiaCuentaComoCaptadora() { assertThat(decidir(h(Relacion.NADA, casa(BETO), BETO, CARO), R)).satisfies(d -> { assertThat(d.quien()).isEqualTo("Beto"); assertThat(d.regla()).isEqualTo(CAPTADOR); }); }
    @Test void guardiaAgotadaPasaAMenorCarga() { assertThat(decidir(h(true, Solicitud.NORMAL, Relacion.NADA, Interes.NADA, Set.of(3L), List.of(CARO), List.of(ANA, CARO)), R)).satisfies(d -> { assertThat(d.quien()).isEqualTo("Ana"); assertThat(d.regla()).isEqualTo(MENOS); }); }
    @Test void lasMismasPruebasDanLaMismaRespuesta() { Supplier<Decision> x = () -> decidir(h(Relacion.NADA, casa(BETO), CARO), R); assertThat(x.get()).isEqualTo(x.get()); }
}
