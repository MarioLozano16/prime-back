package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.c21.Calendario21;
import com.jlprime.api.modelo.*;
import com.jlprime.api.piloto.Destino21;
import com.jlprime.api.reparto.Horario;
import java.net.URI;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.*;

/** Un 21Online de mentira que obedece: prueba lo que haría el robot sin tocar el verdadero. */
@TestPropertySource(properties = "jlprime.asignacion.ejecucion=true")
class OperacionesTest extends Base {
    @Autowired Operaciones operaciones; @Autowired Guardias21 guardias21; @Autowired Robot robot; @Autowired AsignacionesApi api; @Autowired com.jlprime.api.bot.Reportes reportes; @Autowired com.jlprime.api.web.Api general;
    @MockitoBean Destino21 destino; @MockitoSpyBean Calendario21 calendario; Asesor ana, beto; final Usuario u = new Usuario();
    final List<Destino21.Turno> turnos = new ArrayList<>(); final List<Destino21.CitaAlla> citasAlla = new ArrayList<>(); final Map<String, String> conversacion = new HashMap<>(), etapa = new HashMap<>();

    @BeforeEach void arma() {
        turnos.clear(); citasAlla.clear(); conversacion.clear(); etapa.clear(); u.nombre = "Dirección"; jdbc.execute("truncate asignacion_cambio");
        jdbc.update("update asignacion_control set valor = case clave when 'sombra_desde' then '-' when 'caducidad_minutos' then '120' when 'api_mes' then '100000' when 'modo' then 'DESACTIVADO' when 'autorizacion' then '-' when 'operaciones' then '-' else 'no' end");
        ana = asesor("Ana Uno", "7770000001"); ana.externoId = "m1"; ana = asesores.save(ana); beto = asesor("Beto Dos", "7770000002"); beto.externoId = "m2"; beto = asesores.save(beto);
        when(destino.falta()).thenReturn(null);
        when(destino.turnos(any(), any())).thenAnswer(i -> turnos.stream().filter(t -> !t.fecha().isBefore(i.getArgument(0)) && !t.fecha().isAfter(i.getArgument(1))).toList()); doAnswer(i -> turnos.add(i.getArgument(0))).when(destino).turno(any());
        when(destino.conversacion(any())).thenAnswer(i -> conversacion.get(i.<String>getArgument(0))); doAnswer(i -> conversacion.put(i.getArgument(0), i.getArgument(1))).when(destino).transferir(any(), any());
        when(destino.etapa(any())).thenAnswer(i -> etapa.get(i.<String>getArgument(0))); doAnswer(i -> etapa.put(i.getArgument(0), i.getArgument(1))).when(destino).etapa(any(), any());
        when(destino.citas(any(), any())).thenAnswer(i -> citasAlla.stream().filter(c -> c.miembro().equals(i.getArgument(0))).toList());
        doAnswer(i -> { Destino21.CitaAlla c = i.getArgument(0); citasAlla.removeIf(x -> x.id().equals(c.id())); return citasAlla.add(new Destino21.CitaAlla(c.id() == null ? "c" + citasAlla.size() : c.id(), c.miembro(), c.prospecto(), c.inicio(), c.fin(), false)); }).when(destino).agendar(any());
        doAnswer(i -> citasAlla.removeIf(c -> c.id().equals(i.getArgument(0)))).when(destino).cancelar(any(), any());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, "x", AuthorityUtils.createAuthorityList("ROLE_DIRECCION")));
    }
    @AfterEach void suelta() { SecurityContextHolder.clearContext(); }
    void autoriza(String... son) { jdbc.update("update asignacion_control set valor = 'AUTOMATICO' where clave = 'modo'"); jdbc.update("update asignacion_control set valor = 'Oficio QA' where clave = 'autorizacion'"); jdbc.update("update asignacion_control set valor = ? where clave = 'operaciones'", String.join(",", son)); }
    String pide(Operaciones.Tipo t, String objeto, String... kv) { var m = new HashMap<String, String>(); for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]); return api.operar(new AsignacionesApi.Operacion(t, objeto, m), u).get("estado"); }
    void vueltas(int n) { for (int i = 0; i < n; i++) { robot.vuelta(); pasan(3); } }
    List<String> estados() { return jdbc.queryForList("select estado from robot_operacion order by id", String.class); }
    void pausa(Asesor x, String desde, String hasta) { api.pausar(new AsignacionesApi.Pausa(x.id, LocalDateTime.parse(desde), hasta == null ? null : LocalDateTime.parse(hasta), "Comida"), u); }

    // ---- Domingo y descansos
    @Test void elDomingoLaGuardiaRecibeHastaLasOcho() {
        assertThat(Horario.finGuardia(LocalDate.parse("2026-12-20"))).isEqualTo(LocalTime.of(20, 0)); assertThat(Horario.finGuardia(LocalDate.parse("2026-12-21"))).isEqualTo(LocalTime.of(17, 45)); assertThat(Horario.finGuardia(LocalDate.parse("2028-12-24"))).as("domingo que cierra a las 15:00").isEqualTo(LocalTime.of(15, 0));
        guardia(ana, "2026-12-20"); jdbc.update("update guardia set fin = '20:00'"); a("2026-12-20T19:30"); assertThat(de(llega("7771110001", "Hola", null))).isEqualTo("Ana Uno");
    }
    @Test void enSuComidaNoRecibeNuevosYAlVolverSiSinPerderSuGuardia() {
        guardia(ana, "2026-12-16"); guardia(beto, "2026-12-16"); pausa(ana, "2026-12-16T10:00", "2026-12-16T11:00");
        assertThat(de(llega("7771110001", "Hola", null))).isEqualTo("Beto Dos"); assertThat(guardias.count()).isEqualTo(2);
        a("2026-12-16T11:00"); assertThat(de(llega("7771110002", "Hola", null))).as("ya volvió y lleva menos").isEqualTo("Ana Uno");
    }
    @Test void sinHoraDeRegresoDuraHastaQueAvisan() {
        beto.estado = "APAGADO"; asesores.save(beto); guardia(ana, "2026-12-16"); pausa(ana, "2026-12-16T09:50", null); Lead l = llega("7771110001", "Hola", null); assertThat(de(l)).isNull(); assertThatThrownBy(() -> pausa(ana, "2026-12-16T10:30", "2026-12-16T10:40")).hasMessageContaining("Ya tiene un descanso");
        pasan(5); api.regresa(jdbc.queryForObject("select id from asesor_pausa", Long.class), u); assertThat(de(llega("7771110002", "Hola", null))).isEqualTo("Ana Uno");
    }
    @Test void unDescansoFuturoSeBorraYDisponibilidadLoDice() {
        guardia(ana, "2026-12-16"); pausa(ana, "2026-12-16T09:30", "2026-12-16T10:30"); pausa(ana, "2026-12-16T14:00", "2026-12-16T15:00");
        assertThat(api.disponibilidad(LocalDate.parse("2026-12-16")).getFirst()).containsEntry("nombre", "Ana Uno").containsEntry("impide", "En un descanso").extractingByKey("pausas").asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).hasSize(2);
        api.regresa(jdbc.queryForObject("select max(id) from asesor_pausa", Long.class), u); assertThat(jdbc.queryForObject("select count(*) from asesor_pausa", Integer.class)).isEqualTo(1);
    }

    // ---- Operaciones del robot
    @Test void sinPermisoTodoQuedaSimuladoYNadaSaleA21Online() {
        String t = "2026-12-17T17:00:00Z", f = "2026-12-17T17:45:00Z";
        assertThat(List.of(pide(Operaciones.Tipo.TURNO, "2027-01-04", "miembro", "m1", "inicio", "09:00", "fin", "18:00"), pide(Operaciones.Tipo.TRANSFERIR, "l1", "a", "m1"), pide(Operaciones.Tipo.ETAPA, "l1", "de", "Nuevo", "a", "Contactado"), pide(Operaciones.Tipo.CITA_CREAR, "l1", "miembro", "m1", "inicio", t, "fin", f),
            pide(Operaciones.Tipo.CITA_MOVER, "c1", "miembro", "m1", "inicio", t, "fin", f), pide(Operaciones.Tipo.CITA_CANCELAR, "c1", "miembro", "m1", "inicio", t))).containsOnly("SIMULADA");
        pide(Operaciones.Tipo.TRANSFERIR, "l1", "a", "m1"); assertThat(estados()).as("repetirlo no lo duplica").hasSize(6); vueltas(2);
        verify(destino, never()).turno(any()); verify(destino, never()).transferir(any(), any()); verify(destino, never()).etapa(any(), any()); verify(destino, never()).agendar(any()); verify(destino, never()).cancelar(any(), any()); assertThat(estados()).containsOnly("SIMULADA");
    }
    @Test void conPermisoHaceCadaCosaUnaVezYLaComprueba() {
        autoriza("TURNO", "TRANSFERIR", "ETAPA", "CITA_CREAR", "CITA_MOVER", "CITA_CANCELAR"); conversacion.put("l1", "m2"); etapa.put("l1", "Nuevo"); Instant t = Instant.parse("2026-12-17T17:00:00Z"); citasAlla.add(new Destino21.CitaAlla("vieja", "m2", "l9", t, t.plusSeconds(2700), false));
        pide(Operaciones.Tipo.TURNO, "2027-01-04", "miembro", "m1", "inicio", "09:00", "fin", "18:00"); pide(Operaciones.Tipo.TRANSFERIR, "l1", "de", "m2", "a", "m1"); pide(Operaciones.Tipo.ETAPA, "l1", "de", "Nuevo", "a", "Contactado"); pide(Operaciones.Tipo.CITA_CREAR, "l1", "miembro", "m1", "inicio", "" + t, "fin", "" + t.plusSeconds(2700));
        pide(Operaciones.Tipo.CITA_MOVER, "vieja", "miembro", "m2", "inicio", "" + t.plusSeconds(7200), "fin", "" + t.plusSeconds(9900)); vueltas(1); assertThat(estados()).hasSize(5).containsOnly("CONFIRMADA");
        pide(Operaciones.Tipo.CITA_CANCELAR, "vieja", "miembro", "m2", "inicio", "" + t.plusSeconds(7200)); vueltas(3); assertThat(estados()).hasSize(6).containsOnly("CONFIRMADA"); verify(destino, times(1)).turno(any()); verify(destino, times(1)).transferir("l1", "m1"); verify(destino, times(2)).agendar(any());
    }
    @Test void soloHaceLoQueNombraElPermiso() { autoriza("ETAPA"); assertThat(pide(Operaciones.Tipo.TRANSFERIR, "l1", "a", "m1")).isEqualTo("SIMULADA"); assertThat(pide(Operaciones.Tipo.ETAPA, "l1", "de", "Nuevo", "a", "Contactado")).isEqualTo("PENDIENTE"); }
    @Test void siSeCortaCompruebaPeroNoRepite() {
        autoriza("TRANSFERIR"); conversacion.put("l1", "m2"); doThrow(new Destino21.Error("se cortó", true)).when(destino).transferir(any(), any()); pide(Operaciones.Tipo.TRANSFERIR, "l1", "de", "m2", "a", "m1"); vueltas(9);
        verify(destino, times(1)).transferir(any(), any()); assertThat(estados()).containsExactly("ERROR");
    }
    @Test void respetaLaConversacionDeOtroYLaEtapaQueCambio() {
        autoriza("TRANSFERIR", "ETAPA", "TURNO"); conversacion.put("l1", "m9"); etapa.put("l1", "Calificado"); turnos.add(new Destino21.Turno("m1", LocalDate.parse("2027-01-04"), LocalTime.of(9, 0), LocalTime.of(13, 0), true));
        pide(Operaciones.Tipo.TRANSFERIR, "l1", "de", "m2", "a", "m1"); pide(Operaciones.Tipo.ETAPA, "l1", "de", "Nuevo", "a", "Contactado"); pide(Operaciones.Tipo.TURNO, "2027-01-04", "miembro", "m1", "inicio", "09:00", "fin", "18:00"); vueltas(2);
        assertThat(estados()).containsOnly("CANCELADA"); verify(destino, never()).transferir(any(), any()); verify(destino, never()).etapa(any(), any()); verify(destino, never()).turno(any());
    }
    @Test void laVisitaSoloLaAcreditaSuReporteYNoSeInventanEtapas() {
        assertThatThrownBy(() -> pide(Operaciones.Tipo.ETAPA, "l1", "de", "Calificado", "a", "Visita")).hasMessageContaining("Reporte de visita"); assertThatThrownBy(() -> pide(Operaciones.Tipo.ETAPA, "l1", "de", "Nuevo", "a", "Apartado")).hasMessageContaining("no existe");
        assertThat(pide(Operaciones.Tipo.ETAPA, "l1", "de", "Calificado", "a", "Visita", "evidencia", "Reporte 12")).isEqualTo("SIMULADA"); assertThatThrownBy(() -> pide(Operaciones.Tipo.CITA_CREAR, "l1", "miembro", "m1", "inicio", "mañana", "fin", "x")).hasMessageContaining("mal escrita");
    }
    @Test void elPermisoPorOperacionExigeElDocumento() { assertThatThrownBy(() -> api.permitir(new AsignacionesApi.Permitidas(Set.of("TURNO"), "x"), u)).hasMessageContaining("autorización escrita"); }

    // ---- Relevar a quien no contestó
    void responsable(String k) { conversacion.put("r", k); }
    void escribe() { autoriza("TRANSFERIR"); when(destino.responsable("l1")).thenAnswer(i -> conversacion.get("r")); responsable("m1"); conversacion.put("l1", "m1"); doAnswer(i -> { responsable(i.getArgument(2)); return null; }).when(destino).reasignar(any(), any(), any()); }
    boolean releva(String vuelta) { return operaciones.relevar("l1", "m1", "m2", vuelta, null); }
    @Test void relevaUnaSolaVezLoCompruebaYLlevaSuConversacion() {
        escribe(); assertThat(releva("1")).isTrue(); assertThat(releva("1")).isTrue(); vueltas(3); assertThat(releva("1")).as("ya se hizo").isFalse(); vueltas(2);
        verify(destino, times(1)).reasignar("l1", "m1", "m2"); verify(destino, times(1)).transferir("l1", "m2"); assertThat(estados()).containsExactly("CONFIRMADA", "CONFIRMADA");
    }
    @Test void noRelevaSiCambioDeManosNiSiYaLoAtienden() {
        escribe(); releva("1"); responsable("m9"); vueltas(1); assertThat(estados()).containsExactly("CANCELADA"); responsable("m1"); releva("2");
        jdbc.update("insert into canal_conversacion(id, cuenta, plataforma, persona, lead_key) values ('c', 'k', 'instagram', '17841400000000001', 'l1')"); jdbc.update("insert into canal_mensaje values ('x', 'c', 'PERSONA', ?)", java.sql.Timestamp.from(reloj.t.plusSeconds(5))); vueltas(1);
        assertThat(estados()).containsExactly("CANCELADA", "CANCELADA"); verify(destino, never()).reasignar(any(), any(), any());
    }
    @Test void sinPermisoOSinRobotElRelevoLoHaceUnaPersona() {
        assertThat(releva("1")).as("desactivado").isFalse(); jdbc.update("update asignacion_control set valor = 'SUPERVISION' where clave = 'modo'"); assertThat(releva("1")).isFalse(); releva("1"); assertThat(estados()).containsExactly("SIMULADA");
        escribe(); when(destino.falta()).thenReturn("El robot no está conectado"); assertThat(releva("2")).isFalse(); vueltas(2); verify(destino, never()).reasignar(any(), any(), any());
    }
    @Test void loSimuladoNoSeHaceAlDarPermisoNiSePisaACambioDeUnaPersona() {
        jdbc.update("update asignacion_control set valor = 'SUPERVISION' where clave = 'modo'"); releva("1"); escribe(); assertThat(releva("1")).as("se decidió cuando no había permiso").isFalse(); vueltas(2); verify(destino, never()).reasignar(any(), any(), any());
        jdbc.update("insert into espejo21_cambio(tipo, llave, campo, antes, despues, visto_en) values ('Lead', 'l1', 'RESPONSABLE', 'm0', 'm1', ?)", java.sql.Timestamp.from(reloj.t)); assertThat(operaciones.relevar("l1", "m1", "m2", "entrega 9/0", 9L)).isFalse();
        jdbc.update("delete from espejo21_cambio where llave = 'l1'"); assertThat(operaciones.relevar("l1", "m1", "m2", "entrega 9/0", 9L)).isTrue();
    }
    @Test void sinConexionGuardaLoPendienteYLoHaceAlVolverSiSigueVigente() {
        autoriza("TURNO", "CITA_CREAR"); when(destino.falta()).thenReturn("El robot no está conectado"); Instant t = reloj.t.plus(Duration.ofHours(30));
        assertThat(pide(Operaciones.Tipo.TURNO, "2027-01-04", "miembro", "m1", "inicio", "09:00", "fin", "18:00")).isEqualTo("PENDIENTE"); assertThat(pide(Operaciones.Tipo.CITA_CREAR, "l1", "miembro", "m1", "inicio", "" + t, "fin", "" + t.plusSeconds(2700))).isEqualTo("PENDIENTE");
        vueltas(2); assertThat(estados()).containsOnly("PENDIENTE"); pasan(48 * 60); when(destino.falta()).thenReturn(null); vueltas(1); assertThat(estados()).containsExactly("CONFIRMADA", "CANCELADA"); verify(destino, never()).agendar(any()); verify(destino, times(1)).turno(any());
    }
    @Test void avisaSiElServidorDelRobotDejaDeResponderYQuitaElAvisoAlVolver() {
        when(destino.estado()).thenReturn(Map.of("configurado", true, "conectado", false)); vueltas(4); assertThat(alertas.findAll()).noneMatch(a -> a.tipo.equals("ROBOT_SIN_CONEXION")); vueltas(2);
        assertThat(alertas.findAll()).filteredOn(a -> a.tipo.equals("ROBOT_SIN_CONEXION")).hasSize(1).allMatch(a -> !a.resuelta); when(destino.estado()).thenReturn(Map.of("configurado", true, "conectado", true, "falta", "La sesión se cerró", "ultimaBuena", "x")); vueltas(1);
        assertThat(alertas.findAll()).filteredOn(a -> a.tipo.equals("ROBOT_SIN_CONEXION")).allMatch(a -> a.resuelta); assertThat(alertas.findAll()).anyMatch(a -> a.tipo.equals("ROBOT_SIN_SESION") && !a.resuelta);
    }
    @Test void siLaPaginaCambioEsperaAvisaYCaducaSinRepetir() {
        escribe(); doThrow(new Destino21.Error("21Online no mostró su lista de asesores", true, true)).when(destino).reasignar(any(), any(), any()); releva("1"); vueltas(1); assertThat(estados()).containsExactly("PENDIENTE"); assertThat(alertas.findAll()).anySatisfy(a -> assertThat(a.tipo).isEqualTo("ROBOT_PANTALLA"));
        vueltas(12); assertThat(estados()).containsExactly("CANCELADA"); assertThat(releva("1")).isFalse(); assertThat(alertas.findAll()).anySatisfy(a -> assertThat(a.tipo).isEqualTo("ROBOT_SIN_HACER"));
    }
    @Test void laAgendaDelEquipoOcupaSusHorasSinPisarSuEnlace() {
        autoriza("LEER_GUARDIAS"); LocalDate d = LocalDate.parse("2026-12-17"); Instant t = Instant.parse("2026-12-17T17:00:00Z"); when(destino.agenda(any())).thenAnswer(i -> i.getArgument(0).equals(d) ? Map.of("m1", List.of(new Destino21.CitaAlla("ajena|1", "m1", null, t, t.plusSeconds(3600), false)), "m2", List.of()) : Map.of());
        guardias21.vuelta(); guardias21.vuelta(); verify(destino, times(3)).agenda(any()); assertThat(citas.libres(ana.id, d)).doesNotContain(LocalTime.of(11, 0)); assertThat(citas.libres(beto.id, d)).contains(LocalTime.of(11, 0)); assertThat(api.disponibilidad(d).toString()).contains("Ocupado");
    }

    // ---- Guardias
    @Test void leerGuardiasExigePermisoYLasExcepcionesDeSalviaMandan() {
        assertThatThrownBy(() -> guardias21.sincronizar()).hasMessageContaining("no cubre leer"); autoriza("LEER_GUARDIAS"); guardia(beto, "2026-12-18"); LocalDate d18 = LocalDate.parse("2026-12-18");
        turnos.add(new Destino21.Turno("m1", d18, LocalTime.of(9, 0), LocalTime.of(18, 0), true)); turnos.add(new Destino21.Turno("m2", d18, LocalTime.of(9, 0), LocalTime.of(13, 0), true)); turnos.add(new Destino21.Turno("m1", d18.plusDays(1), LocalTime.of(9, 0), LocalTime.of(18, 0), true)); turnos.add(new Destino21.Turno("zz", d18, LocalTime.of(9, 0), LocalTime.of(18, 0), true));
        assertThat(guardias21.sincronizar()).satisfies(r -> { assertThat(r.nuevas()).isEqualTo(2); assertThat(r.conservadas()).isEqualTo(1); assertThat(r.desconocidas()).isEqualTo(1); assertThat(r.mesesVacios()).containsExactly("2027-01"); });
        turnos.removeIf(t -> t.fecha().equals(d18.plusDays(1))); assertThat(guardias21.sincronizar().quitadas()).isEqualTo(1); assertThat(guardias.findAll()).hasSize(2).anySatisfy(g -> assertThat(g.fin).isEqualTo(LocalTime.of(17, 45)));
        Long de21 = jdbc.queryForObject("select id from guardia where origen = '21ONLINE'", Long.class); assertThatThrownBy(() -> general.borrarGuardia(de21, u)).hasMessageContaining("viene de 21Online"); turnos.clear(); assertThat(guardias21.sincronizar().quitadas()).as("vacío allá no borra nada").isZero(); assertThat(guardias.count()).isEqualTo(2);
    }
    @Test void dosTurnosElMismoDiaSeCopianSinRepetirYElMediodiaNoLeToca() {
        autoriza("LEER_GUARDIAS"); LocalDate d = LocalDate.parse("2026-12-18"); turnos.add(new Destino21.Turno("m1", d, LocalTime.of(9, 0), LocalTime.of(12, 0), true)); turnos.add(new Destino21.Turno("m1", d, LocalTime.of(15, 0), LocalTime.of(17, 45), true)); turnos.addFirst(new Destino21.Turno("m2", d, LocalTime.of(12, 0), LocalTime.of(15, 0), true));
        assertThat(guardias21.sincronizar().nuevas()).isEqualTo(3); assertThat(guardias21.sincronizar()).satisfies(r -> assertThat(r.nuevas() + r.cambiadas() + r.quitadas() + r.conservadas()).isZero()); assertThat(guardias.count()).isEqualTo(3);
        a("2026-12-18T13:00"); assertThat(de(llega("7771110001", "Hola", null))).isEqualTo(beto.nombre); a("2026-12-18T15:01"); assertThat(de(llega("7771110002", "Hola", null))).isEqualTo(ana.nombre);
        turnos.removeLast(); assertThat(guardias21.sincronizar().quitadas()).isEqualTo(1); assertThat(guardias.findAll()).extracting(g -> g.inicio).containsExactlyInAnyOrder(LocalTime.of(9, 0), LocalTime.of(12, 0));
    }
    @Test void cargarElMesConservaCadaHorarioYNoDuplica() {
        guardia(ana, "2027-01-04"); guardia(beto, "2027-01-04"); jdbc.update("update guardia set fin = '13:00' where asesor_id = ?", beto.id);
        assertThat(api.cargarGuardias(YearMonth.of(2027, 1), u)).containsEntry("turnos", 2).containsEntry("estado", "SIMULADA"); api.cargarGuardias(YearMonth.of(2027, 1), u); assertThat(estados()).hasSize(2); assertThat(turnos).isEmpty();
        autoriza("TURNO"); api.cargarGuardias(YearMonth.of(2027, 1), u); vueltas(1); assertThat(turnos).extracting(t -> t.miembro() + t.fin()).containsExactlyInAnyOrder("m117:45", "m213:00"); api.cargarGuardias(YearMonth.of(2027, 1), u); vueltas(1); verify(destino, times(2)).turno(any());
    }

    // ---- Calendario suscrito
    static final String ICS = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:1\r\nDTSTART;TZID=America/Mexico_City:20261217T110000\r\nDTEND;TZID=America/Mexico_City:20261217T120000\r\nSUMMARY:Visita\\, casa \r\n en Burgos\r\nBEGIN:VALARM\r\nDURATION:PT5M\r\nEND:VALARM\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nUID:2\r\nDTSTART:20261217T200000Z\r\nDURATION:PT30M\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nUID:3\r\nSTATUS:CANCELLED\r\nDTSTART:20261217T230000Z\r\nEND:VEVENT\r\nEND:VCALENDAR";
    @Test void leeElCalendarioDeUnAsesorYNoOfreceEsasHoras() throws Exception {
        assertThat(Calendario21.leer(ICS)).containsExactly(new Calendario21.Cita("1", Instant.parse("2026-12-17T17:00:00Z"), Instant.parse("2026-12-17T18:00:00Z"), "Visita, casa en Burgos"), new Calendario21.Cita("2", Instant.parse("2026-12-17T20:00:00Z"), Instant.parse("2026-12-17T20:30:00Z"), "Ocupado"));
        for (String malo : List.of("http://app.21online.lat/x", "https://21online.lat.malo.com/x", "https://localhost/x", "https://a@21online.lat/x")) assertThatThrownBy(() -> api.calendario(ana.id, new AsignacionesApi.Enlace(malo), u)).isInstanceOf(IllegalArgumentException.class);
        doReturn(ICS).when(calendario).bajar(any(URI.class)); LocalDate d = LocalDate.parse("2026-12-17"); assertThat(citas.libres(ana.id, d)).contains(LocalTime.of(11, 0), LocalTime.of(14, 0)); api.calendario(ana.id, new AsignacionesApi.Enlace("webcal://app.21online.lat/cal/secreto-qa.ics"), u); calendario.vuelta();
        assertThat(citas.libres(ana.id, d)).contains(LocalTime.of(9, 0), LocalTime.of(12, 0)).doesNotContain(LocalTime.of(11, 0), LocalTime.of(14, 0)); assertThat(citas.libres(beto.id, d)).as("solo es de quien lo compartió").contains(LocalTime.of(11, 0));
        assertThat(api.disponibilidad(d).toString()).contains("Visita, casa en Burgos").doesNotContain("secreto-qa"); assertThat(jdbc.queryForList("select detalle from auditoria", String.class)).noneMatch(x -> x != null && x.contains("secreto"));
        doThrow(new java.io.IOException("caído")).when(calendario).bajar(any(URI.class)); calendario.vuelta(); assertThat(jdbc.queryForObject("select count(*) from cita21", Integer.class)).as("si falla conserva lo último").isEqualTo(2);
    }

    // ---- Alertas técnicas
    void alerta(String tipo, String texto) { Alerta x = new Alerta(); x.tipo = tipo; x.texto = texto; x.urgente = true; x.en = reloj.ahora(); alertas.save(x); }
    @Test void deNocheSaleLoTecnicoASuNumeroYLoComercialEspera() {
        jdbc.update("update ajuste set valor = '7779990001' where clave = 'reportes_telefonos'"); jdbc.update("update ajuste set valor = '7779990002' where clave = 'alertas_tecnicas_telefonos'"); a("2026-12-16T23:00"); alerta("ASISTENTE_DETENIDO", "Centurionsito está detenido"); alerta("INVERSIONISTA", "Un inversionista");
        reportes.alertas(); envia(); assertThat(enviados).singleElement().satisfies(s -> { assertThat(s.telefono).isEqualTo("7779990002"); assertThat(s.cuerpo).contains("detenido").doesNotContain("inversionista"); });
        a("2026-12-17T09:00"); reportes.alertas(); envia(); assertThat(enviados).hasSize(2).last().satisfies(s -> { assertThat(s.telefono).isEqualTo("7779990001"); assertThat(s.cuerpo).contains("inversionista"); });
    }
    @Test void direccionPuedeApagarElAvisoNocturno() { jdbc.update("update ajuste set valor = '7779990001' where clave = 'reportes_telefonos'"); jdbc.update("update ajuste set valor = 'no' where clave = 'alertas_tecnicas'"); a("2026-12-16T23:00"); alerta("ASISTENTE_DETENIDO", "x"); reportes.alertas(); envia(); assertThat(enviados).isEmpty(); }
    @Test void siLaConversacionNoPasaConElProspectoSeAvisa() {
        autoriza("TRANSFERIR"); conversacion.put("l1", "m9"); doThrow(new Destino21.Error("Omnicanal no dejó transferir", false, true)).when(destino).transferir(any(), any()); pide(Operaciones.Tipo.TRANSFERIR, "l1", "de", "m9", "a", "m1"); vueltas(1);
        assertThat(jdbc.queryForObject("select texto from alerta where tipo = 'ROBOT_SIN_HACER'", String.class)).contains("Transfiéranla en Omnicanal");
    }
}
