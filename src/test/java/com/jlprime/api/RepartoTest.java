package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Horario;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.junit.jupiter.api.Test;

class RepartoTest extends Base {
    static final String HOY = "2026-12-16";

    @Test void captadorTiene25MinutosConDosRecordatoriosYLuegoVaALaGuardiaConUnaFalta() {
        Asesor cap = asesor("Captador", "7770000001"), g = asesor("Guardia", "7770000002"); guardia(g, HOY); propiedad("P-1001", cap);
        Lead l = llega("7771110001", "Hola", "P-1001"); envia();
        assertThat(de(l)).isEqualTo("Captador");
        corre(24);
        assertThat(de(l)).isEqualTo("Captador");
        assertThat(enviados.stream().filter(s -> s.uso.equals("RECORDATORIO"))).hasSize(2);
        corre(1);
        assertThat(de(l)).isEqualTo("Guardia");
        assertThat(faltas.findAll()).singleElement().satisfies(f -> { assertThat(f.asesorId).isEqualTo(cap.id); assertThat(f.cuenta).isTrue(); });
    }
    @Test void captadorRecibeMaximoDiezAlDia() {
        Asesor cap = asesor("Captador", "7770000001"), g = asesor("Guardia", "7770000002"); guardia(g, HOY); propiedad("P-1001", cap);
        for (int i = 0; i < 10; i++) assertThat(de(llega("777111000" + i, "Hola", "P-1001"))).isEqualTo("Captador");
        assertThat(de(llega("7771110010", "Hola", "P-1001"))).isEqualTo("Guardia");
    }
    @Test void laGuardiaRotaPorQuienHaRecibidoMenosHoy() {
        for (int i = 1; i <= 3; i++) guardia(asesor("G" + i, "777000000" + i), HOY);
        assertThat(IntStream.range(0, 6).mapToObj(i -> de(llega("777111000" + i, "Hola", null))).collect(Collectors.groupingBy(x -> x, Collectors.counting()))).containsOnly(Map.entry("G1", 2L), Map.entry("G2", 2L), Map.entry("G3", 2L));
    }
    @Test void siNadieAceptaRecorreTodosUnaSolaVezYTerminaEnLaOficina() {
        guardia(asesor("G1", "7770000001"), HOY); guardia(asesor("G2", "7770000002"), HOY); asesor("Otra", "7770000003");
        Lead l = llega("7771110001", "Hola", null); envia();
        Set<String> vistos = new LinkedHashSet<>(List.of(de(l)));
        for (int i = 0; i < 31; i++) { corre(1); if (de(l) != null) vistos.add(de(l)); }
        assertThat(vistos).containsExactly("G1", "G2", "Otra");
        assertThat(ver(l).reparto).isEqualTo("MANUAL");
        corre(30);
        assertThat(alertas.findAll()).extracting(x -> x.tipo).contains("ASIGNAR_A_MANO", "SIN_ASIGNAR_15", "SIN_ASIGNAR_30");
    }
    @Test void noDisponiblePasaSinFaltaYElBotonViejoNoSirve() {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"); guardia(uno, HOY); guardia(dos, HOY);
        Lead l = llega("7771110001", "Hola", null);
        assertThat(motor.noDisponible(l.id, uno.id)).isTrue();
        assertThat(de(l)).isEqualTo("G2"); assertThat(faltas.count()).isZero();
        assertThat(motor.aceptar(l.id, uno.id)).isFalse();
        assertThat(motor.aceptar(l.id, dos.id)).isTrue();
    }
    @Test void aceptarYNoEscribirEnDiezMinutosTambienPasa() {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"); guardia(uno, HOY); guardia(dos, HOY);
        Lead l = llega("7771110001", "Hola", null); envia(); corre(5); motor.aceptar(l.id, uno.id);
        corre(9); assertThat(de(l)).isEqualTo("G1");
        corre(1); assertThat(de(l)).isEqualTo("G2"); assertThat(faltas.count()).isEqualTo(1);
    }
    @Test void tresFaltasPausanElDiaYVuelveAlSiguiente() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY);
        for (int i = 0; i < 3; i++) { llega("777111000" + i, "Hola", null); envia(); corre(11); }
        assertThat(asesores.findById(uno.id).orElseThrow().estado).isEqualTo("PAUSA");
        assertThat(enviados).anyMatch(s -> s.uso.equals("ADVERTENCIA"));
        motor.quitarFalta(faltas.findAll().getFirst().id, "Dirección");
        assertThat(asesores.findById(uno.id).orElseThrow().estado).isEqualTo("ACTIVO");
    }
    @Test void laPausaTerminaAlDiaSiguiente() {
        Asesor uno = asesor("G1", "7770000001"); uno.estado = "PAUSA"; uno.pausadoEl = LocalDate.parse(HOY); asesores.save(uno);
        motor.vuelta(); assertThat(asesores.findById(uno.id).orElseThrow().estado).isEqualTo("PAUSA");
        a("2026-12-17T09:00"); motor.vuelta(); assertThat(asesores.findById(uno.id).orElseThrow().estado).isEqualTo("ACTIVO");
    }
    @Test void variasFaltasEnDiezMinutosCuentanUna() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY);
        for (int i = 0; i < 4; i++) llega("777111000" + i, "Hola", null);
        envia(); corre(11);
        assertThat(faltas.findAll()).hasSize(4).filteredOn(f -> f.cuenta).hasSize(1);
        assertThat(asesores.findById(uno.id).orElseThrow().estado).isEqualTo("ACTIVO");
    }
    @Test void siElAvisoNoSaleNoHayFalta() {
        guardia(asesor("G1", "7770000001"), HOY); guardia(asesor("G2", "7770000002"), HOY);
        org.mockito.Mockito.doReturn(false).when(wa).listo();
        Lead l = llega("7771110001", "Hola", null); envia(); corre(10);
        assertThat(de(l)).isEqualTo("G2"); assertThat(faltas.count()).isZero();
    }
    @Test void loDeLaNocheSeReparteParejoALasNueveConUnSoloAviso() {
        for (int i = 1; i <= 5; i++) guardia(asesor("G" + i, "777000000" + i), "2026-12-17");
        a("2026-12-16T21:00");
        List<Lead> ls = IntStream.range(0, 11).mapToObj(i -> llega("77711100" + (10 + i), "Hola", null)).toList();
        motor.vuelta(); envia();
        assertThat(enviados).noneMatch(s -> s.para.equals("ASESOR"));
        a("2026-12-17T09:00"); motor.vuelta(); envia();
        assertThat(ls.stream().collect(Collectors.groupingBy(this::de, Collectors.counting())).values()).containsExactlyInAnyOrder(3L, 2L, 2L, 2L, 2L);
        assertThat(enviados.stream().filter(s -> s.para.equals("ASESOR"))).hasSize(5);
        String g1 = de(ls.getFirst());
        assertThat(ls.stream().filter(l -> de(l).equals(g1)).map(l -> ver(l).plazoMin)).containsExactly(10, 20, 30);
        assertThat(ver(ls.getFirst()).relojEn.atZone(Horario.ZONA).toLocalTime()).isEqualTo(LocalTime.of(9, 10));
        corre(19); assertThat(de(ls.getFirst())).isEqualTo(g1);
        corre(1); assertThat(de(ls.getFirst())).isNotEqualTo(g1);
    }
    @Test void despuesDeLas1745EsperaALaGuardiaDeManana() {
        guardia(asesor("G1", "7770000001"), HOY); a("2026-12-16T17:50");
        Lead l = llega("7771110001", "Hola", null); corre(5);
        assertThat(ver(l).reparto).isEqualTo("PENDIENTE");
    }
    long tarde() { return alertas.findAll().stream().filter(x -> x.tipo.equals("TARDE_OFICINA") && !x.resuelta).count(); }
    void ajusta(String clave, String valor) { jdbc.update("update ajuste set valor = ? where clave = ?", valor, clave); }
    static Instant mx(String t) { return LocalDateTime.parse(t).atZone(Horario.ZONA).toInstant(); }
    @Test void deFabricaNadieSeEnteraDespuesDeLaGuardia() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY); guardia(uno, "2026-12-17"); a("2026-12-16T17:44"); assertThat(de(llega("7771110002", "Hola", null))).isEqualTo("G1"); a("2026-12-16T17:45");
        Lead l = llega("7771110001", "Hola", null); corre(60); assertThat(ver(l).reparto).isEqualTo("PENDIENTE"); assertThat(alertas.findAll()).noneMatch(x -> l.id.equals(x.leadId));
    }
    @Test void conElAjusteLaOficinaSeEnteraYLaGuardiaConservaSuLugar() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY); guardia(uno, "2026-12-17"); ajusta("oficina_tarde", "si"); a("2026-12-16T18:00"); Lead l = llega("7771110001", "Hola", null), m = llega("7771110002", "Hola", null); corre(3);
        assertThat(ver(l).reparto).isEqualTo("PENDIENTE"); assertThat(ver(l).asesorId).isNull(); assertThat(tarde()).isEqualTo(2);
        jdbc.update("update alerta set resuelta = true where lead_id = ?", l.id); corre(3); assertThat(tarde()).as("lo que ya vieron no se repite").isEqualTo(1);
        motor.asignarA(m.id, uno.id, "Oficina"); assertThat(de(m)).isEqualTo("G1"); assertThat(tarde()).as("asignado: ya no hay nada que avisar").isZero(); motor.aceptar(m.id, uno.id); motor.atendido(ver(m), "asesor"); jdbc.update("update lead set reparto = 'ATENDIDO', atendido_en = now() where id = ?", m.id);
        a("2026-12-16T20:00"); Lead noche = llega("7771110003", "Hola", null); corre(5); assertThat(tarde()).as("a las 20:00 ya cerró").isZero();
        a("2026-12-17T09:00"); motor.vuelta(); for (Lead x : List.of(l, noche)) { assertThat(ver(x).nivel).isEqualTo("GUARDIA"); assertThat(de(x)).isEqualTo("G1"); }
    }
    @Test void elAjusteNoAvisaEnDomingoNiElDiaQueCierraTemprano() {
        guardia(asesor("G1", "7770000001"), "2026-12-19"); ajusta("oficina_tarde", "si"); int n = 0; for (String t : List.of("2026-12-20T18:00", "2026-12-24T15:30")) { a(t); llega("777111000" + n++, "Hola", null); corre(3); } assertThat(tarde()).isZero();
    }
    @Test void conElAjusteTambienSeRecuerdaLoQueYaEstabaEnLaOficina() {
        a("2026-12-16T17:40"); guardia(asesor("G1", "7770000001"), "2026-12-17"); Asesor suya = asesor("Suya", "7770000002"); suya.estado = "APAGADO"; asesores.save(suya); jdbc.update("insert into cartera values ('7771110001', ?, now())", suya.id); Lead l = llega("7771110001", "Hola", null); assertThat(ver(l).reparto).isEqualTo("MANUAL");
        corre(30); assertThat(alertas.findAll()).noneMatch(x -> x.tipo.startsWith("SIN_ASIGNAR")); ajusta("oficina_tarde", "si"); corre(1); assertThat(alertas.findAll()).anyMatch(x -> x.tipo.equals("SIN_ASIGNAR_30"));
    }
    @Test void elDomingoHayGuardiaPeroLaOficinaNoAsigna() {
        ZonedDateTime dom = LocalDateTime.parse("2026-12-20T11:00").atZone(Horario.ZONA); assertThat(Horario.guardias(dom)).isTrue(); assertThat(Horario.oficina(dom)).isFalse();
        guardia(asesor("G1", "7770000001"), "2026-12-20"); a("2026-12-20T11:00"); assertThat(de(llega("7771110001", "Hola", null))).isEqualTo("G1");
    }
    @Test void el24YEl31LaGuardiaTerminaALasTres() {
        Asesor uno = asesor("G1", "7770000001"); for (String f : List.of("2026-12-24", "2026-12-26", "2026-12-31", "2027-01-02")) guardia(uno, f); int n = 0;
        for (String f : List.of("2026-12-24", "2026-12-31")) { a(f + "T14:59"); assertThat(de(llega("777111000" + n++, "Hola", null))).isEqualTo("G1"); a(f + "T15:00"); Lead l = llega("777111000" + n++, "Hola", null); corre(5); assertThat(ver(l).reparto).as(f).isEqualTo("PENDIENTE"); }
    }
    @Test void cambioDeAnio() {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"); guardia(uno, "2026-12-31"); guardia(uno, "2027-01-01"); guardia(uno, "2027-01-02"); guardia(dos, "2027-01-02");
        a("2026-12-31T23:30"); Lead l = llega("7771110001", "Hola", null); a("2027-01-01T11:00"); Lead m = llega("7771110002", "Hola", null); corre(5); for (Lead x : List.of(l, m)) assertThat(ver(x).reparto).as("el 1 de enero nadie trabaja").isEqualTo("PENDIENTE");
        a("2027-01-02T09:00"); motor.vuelta(); envia(); assertThat(List.of(de(l), de(m))).as("dos de guardia: uno y uno").containsExactlyInAnyOrder("G1", "G2");
        assertThat(ver(l).relojEn).isEqualTo(mx("2027-01-02T09:10")); corre(19); assertThat(ver(l).reparto).isEqualTo("AVISADO"); assertThat(faltas.count()).isZero(); corre(1); assertThat(faltas.count()).isPositive();
    }
    @Test void quienEstaDeGuardiaPeroEnPausaNoRecibe() {
        Asesor uno = asesor("G1", "7770000001"), dos = asesor("G2", "7770000002"); guardia(uno, HOY); guardia(dos, HOY); uno.estado = "PAUSA"; uno.pausadoEl = LocalDate.parse(HOY); asesores.save(uno); for (int i = 0; i < 3; i++) assertThat(de(llega("777111000" + i, "Hola", null))).isEqualTo("G2");
    }

    // ---- Cuánto dura «su asesor» en lo que se atendió aquí
    Lead viejo(String tel, Asesor de, String llego, boolean atendido) {
        Cliente c = clientes.findByTelefono(tel).orElseGet(() -> { Cliente x = new Cliente(); x.nombre = "Cliente QA"; x.telefono = tel; return clientes.save(x); });
        Lead l = new Lead(); l.clienteId = c.id; l.canal = "WHATSAPP"; l.asesorId = de.id; l.llegoEn = l.etapaEn = mx(llego); l.atendidoEn = atendido ? l.llegoEn : null; l.reparto = "ATENDIDO"; l.etapa = "PERDIDO"; l.motivoCierre = "QA"; return leads.save(l);
    }
    Lead abre(Lead l) { l.etapa = "CONTACTADO"; l.motivoCierre = null; return leads.save(l); }
    @Test void suAsesorDuraDoceMesesOLoQueDigaElAjuste() {
        Asesor suya = asesor("Suya", "7770000001"); guardia(asesor("Guardia", "7770000002"), HOY); int n = 0;
        for (var x : List.of(Map.entry("2026-01-16T10:00", "Suya"), Map.entry("2025-12-16T10:00", "Suya"), Map.entry("2025-12-16T09:59", "Guardia"), Map.entry("2025-11-16T10:00", "Guardia"))) { String tel = "777111000" + n++; viejo(tel, suya, x.getKey(), true); assertThat(de(llega(tel, "Hola", null))).as(x.getKey()).isEqualTo(x.getValue()); }
        ajusta("cartera_meses", "14"); viejo("7771110009", suya, "2025-11-16T10:00", true); assertThat(de(llega("7771110009", "Hola", null))).isEqualTo("Suya"); ajusta("cartera_meses", "6"); viejo("7771110008", suya, "2026-05-16T10:00", true); assertThat(de(llega("7771110008", "Hola", null))).isEqualTo("Guardia");
    }
    @Test void unCasoAbiertoNoVenceYElCambioManualManda() {
        Asesor suya = asesor("Suya", "7770000001"), otra = asesor("Otra", "7770000003"); guardia(asesor("Guardia", "7770000002"), HOY); Lead v = abre(viejo("7771110001", suya, "2025-06-01T10:00", true));
        Lead l = llega("7771110001", "Hola", null); assertThat(l.id).isEqualTo(v.id); assertThat(de(l)).isEqualTo("Suya"); motor.asignarA(l.id, otra.id, "Dirección"); motor.aceptar(l.id, otra.id); Lead x = ver(l); motor.atendido(x, "asesor"); leads.save(x);
        a("2026-12-18T10:00"); llega("7771110001", "Hola otra vez", null); assertThat(de(l)).isEqualTo("Otra"); assertThat(ver(l).nivel).isEqualTo("SU_ASESOR");
    }
    @Test void conVariasOportunidadesCuentaLaUltimaQueSiSeAtendio() { Asesor suya = asesor("Suya", "7770000001"), otra = asesor("Otra", "7770000003"); guardia(asesor("Guardia", "7770000002"), HOY); viejo("7771110001", suya, "2026-09-01T10:00", true); viejo("7771110001", otra, "2026-10-01T10:00", false); assertThat(de(llega("7771110001", "Hola", null))).isEqualTo("Suya"); }
    @Test void loQueSoloSeTrajoDe21OnlineNoSePruebaASiMismo() { Asesor suya = asesor("Suya", "7770000001"); guardia(asesor("Guardia", "7770000002"), HOY); Lead v = viejo("7771110001", suya, "2026-12-16T09:30", true); v.externoId = "l1"; v.importadoEn = reloj.t; leads.save(v); assertThat(de(llega("7771110001", "Hola", null))).isEqualTo("Guardia"); }
    @Test void sinTelefonoLoImportadoSiDiceDeQuienEra() {
        Asesor suya = asesor("Suya", "7770000001"); guardia(asesor("Guardia", "7770000002"), HOY); Lead v = viejo("7771110001", suya, "2026-10-01T10:00", true); v.externoId = "l1"; v.importadoEn = reloj.t; leads.save(v); jdbc.update("update cliente set telefono = null where id = ?", v.clienteId);
        Lead l = new Lead(); l.clienteId = v.clienteId; l.canal = "INSTAGRAM"; l.llegoEn = l.etapaEn = reloj.t; l = leads.save(l); motor.vuelta(); assertThat(de(l)).isEqualTo("Suya");
    }
    @Test void aQuienSeFueDeLaOficinaNoSeLeAvisa() {
        Asesor suya = asesor("Suya", "7770000001"); guardia(asesor("Guardia", "7770000002"), HOY); viejo("7771110001", suya, "2026-11-01T10:00", true); Lead abierto = abre(viejo("7771110002", suya, "2026-11-01T10:00", true)); suya.estado = "APAGADO"; asesores.save(suya);
        assertThat(de(llega("7771110001", "Hola", null))).as("caso nuevo").isEqualTo("Guardia"); llega("7771110002", "Hola", null); envia(); assertThat(ver(abierto).reparto).as("caso abierto: decide la oficina").isEqualTo("MANUAL"); assertThat(enviados).noneMatch(s -> suya.id.equals(s.asesorId));
    }
    @Test void navidadCierraYElRelojNoCorre() {
        guardia(asesor("G1", "7770000001"), "2026-12-25"); a("2026-12-25T11:00");
        Lead l = llega("7771110001", "Hola", null); corre(5);
        assertThat(ver(l).reparto).isEqualTo("PENDIENTE"); envia(); assertThat(enviados).isNotEmpty().allSatisfy(s -> assertThat(s.para).isEqualTo("CLIENTE"));      // el bot sí contesta; las personas descansan
        assertThat(Horario.minutos(LocalDateTime.parse("2026-12-24T14:50").atZone(Horario.ZONA).toInstant(), LocalDateTime.parse("2026-12-26T09:05").atZone(Horario.ZONA).toInstant())).isEqualTo(15);
    }
    @Test void elClienteVuelveConSuMismoAsesorYNoSeLoQuitan() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY); guardia(asesor("G2", "7770000002"), HOY);
        Lead l = llega("7771110001", "Hola", null); motor.aceptar(l.id, uno.id);
        Lead x = ver(l); x.reparto = "ATENDIDO"; x.atendidoEn = reloj.ahora(); leads.save(x);
        a("2026-12-18T10:00");
        Lead otra = llega("7771110001", "Hola de nuevo", null); envia();
        assertThat(otra.id).isEqualTo(l.id); assertThat(ver(l).nivel).isEqualTo("SU_ASESOR");
        corre(30);
        assertThat(de(l)).isEqualTo("G1"); assertThat(faltas.count()).isZero();
        assertThat(alertas.findAll()).extracting(q -> q.tipo).contains("SU_ASESOR_NO_ATIENDE");
    }
    @Test void vendedorNoVaAlCaptadorEInversionistaVaADireccion() {
        Asesor cap = asesor("Captador", "7770000001"); guardia(asesor("Guardia", "7770000002"), HOY); propiedad("P-1001", cap);
        assertThat(de(llega("7771110001", "Quiero vender mi casa", "P-1001"))).isEqualTo("Guardia");
        Lead inv = llega("7771110002", "Quiero invertir", null);
        assertThat(inv.nivel).isEqualTo("DIRECCION"); assertThat(inv.asesorId).isNull();
    }
    @Test void dosRevisionesALaVezNoAsignanDosVeces() throws Exception {
        for (int i = 1; i <= 4; i++) guardia(asesor("G" + i, "777000000" + i), "2026-12-17");
        a("2026-12-16T22:00"); for (int i = 0; i < 8; i++) llega("777111000" + i, "Hola", null);
        a("2026-12-17T09:00");
        try (ExecutorService e = Executors.newFixedThreadPool(4)) { for (Future<?> f : IntStream.range(0, 4).mapToObj(i -> e.submit(() -> motor.vuelta())).toList()) f.get(); }
        assertThat(jdbc.queryForObject("select count(*) from lead_evento where tipo='ASIGNADO'", Long.class)).isEqualTo(8);
        assertThat(salidas.findAll().stream().filter(s -> s.para.equals("ASESOR"))).hasSize(4);
    }
    @Test void mismoClienteALaVezCreaUnSoloCaso() throws Exception {
        guardia(asesor("G1", "7770000001"), HOY);
        try (ExecutorService e = Executors.newFixedThreadPool(4)) { for (Future<?> f : IntStream.range(0, 4).mapToObj(i -> e.submit(() -> llega("7771110001", "Hola " + i, null))).toList()) f.get(); }
        assertThat(clientes.count()).isEqualTo(1); assertThat(leads.count()).isEqualTo(1);
    }
    @Test void quienYaEsSuyoNoSeLeQuitaAunqueNoEsteDisponible() {
        Asesor x = asesor("Ana Uno", "7770000001"), y = asesor("Beto Dos", "7770000002"); guardia(x, "2026-12-16"); Lead l = llega("7771110001", "Hola", null); motor.vuelta(); envia();
        Lead v = ver(l); motor.atendido(v, "asesor"); leads.save(v); guardia(y, "2026-12-18"); a("2026-12-18T10:00"); llega("7771110001", "Hola otra vez", null); motor.vuelta(); envia();
        assertThat(ver(l).nivel).isEqualTo("SU_ASESOR"); assertThat(motor.noDisponible(l.id, x.id)).isTrue();
        assertThat(ver(l).asesorId).isEqualTo(x.id); assertThat(alertas.findAll()).extracting(z -> z.tipo).contains("SU_ASESOR_NO_ATIENDE"); assertThat(faltas.count()).isZero();
    }
    @Test void noEsClienteSaleDelRepartoYSePuedeCorregir() {
        Asesor x = asesor("Ana Uno", "7770000001"); guardia(x, "2026-12-16"); Lead l = llega("7771110001", "Vendo publicidad", null); motor.vuelta(); envia();
        motor.noEsCliente(l.id, "Es un proveedor", "Dirección"); corre(15);
        assertThat(ver(l)).satisfies(z -> { assertThat(z.etapa).isEqualTo("OTRO"); assertThat(z.reparto).isEqualTo("ATENDIDO"); assertThat(z.atendidoEn).isNull(); assertThat(z.botPausado).isTrue(); }); assertThat(faltas.count()).isZero();
        guardia(x, "2026-12-18"); a("2026-12-18T10:00"); int antes = enviados.size(); llega("7771110001", "¿Vieron mi oferta?", null); motor.vuelta(); envia();
        assertThat(leads.count()).isEqualTo(1); assertThat(enviados).hasSize(antes);
        motor.alReparto(l.id, "Dirección"); assertThat(ver(l)).satisfies(z -> { assertThat(z.etapa).isEqualTo("NUEVO"); assertThat(z.asesorId).isEqualTo(x.id); assertThat(z.botPausado).isFalse(); });
    }
    @Test void reiniciarFaltasDevuelveAlAsesorAlReparto() {
        Asesor x = asesor("Ana Uno", "7770000001"); Lead l = llega("7771110001", "Hola", null);
        for (int i = 0; i < 3; i++) { Falta f = new Falta(); f.asesorId = x.id; f.leadId = l.id; f.fecha = LocalDate.parse("2026-12-16"); f.en = reloj.ahora(); f.motivo = "No aceptó"; f.cuenta = true; faltas.save(f); }
        x = asesores.findById(x.id).orElseThrow(); x.estado = "PAUSA"; x.pausadoEl = LocalDate.parse("2026-12-16"); asesores.save(x);
        assertThat(motor.reiniciarFaltas(x.id, "Dirección")).isEqualTo(3); assertThat(asesores.findById(x.id).orElseThrow().estado).isEqualTo("ACTIVO");
        assertThat(faltas.findAll()).hasSize(3).allSatisfy(f -> assertThat(f.quitada).isTrue());
    }
    @Test void laProximaAperturaSaltaLosDiasCerrados() {
        for (var x : Map.of("2026-12-24T16:00", "sábado 26 de diciembre a las 9:00", "2026-12-25T08:00", "sábado 26 de diciembre a las 9:00", "2026-12-31T21:00", "sábado 2 de enero a las 9:00", "2026-12-26T07:00", "sábado 26 de diciembre a las 9:00").entrySet())
            assertThat(Horario.cuandoAbre(LocalDateTime.parse(x.getKey()).atZone(Horario.ZONA))).isEqualTo(x.getValue());
    }
    @Test void siVuelveDeNocheSuAsesorSeEnteraAlAbrirYNoPasaAOtro() {
        Asesor uno = asesor("G1", "7770000001"); guardia(uno, HOY); guardia(asesor("G2", "7770000002"), "2026-12-18");
        Lead l = llega("7771110001", "Hola", null); envia(); Lead x = ver(l); motor.atendido(x, "asesor"); leads.save(x);
        a("2026-12-17T22:00"); enviados.clear(); llega("7771110001", "¿Sigue disponible?", null); motor.vuelta(); envia();
        assertThat(ver(l).reparto).isEqualTo("PENDIENTE"); assertThat(de(l)).isEqualTo("G1"); assertThat(enviados).noneMatch(s -> s.para.equals("ASESOR"));
        a("2026-12-18T09:00"); motor.vuelta(); envia();
        assertThat(ver(l).nivel).isEqualTo("SU_ASESOR"); assertThat(de(l)).isEqualTo("G1"); assertThat(enviados.stream().filter(s -> s.para.equals("ASESOR"))).singleElement().satisfies(s -> assertThat(s.cuerpo).contains("volvió a escribir"));
    }
    @Test void respetaAQuienYaLoAtiendeEn21Online() {
        Asesor suyo = asesor("Suyo", "7770000001"), otro = asesor("Otro", "7770000002"); guardia(otro, HOY);
        jdbc.update("insert into cartera values ('7771110001', ?, now()), ('7771110002', ?, now())", suyo.id, suyo.id);
        assertThat(de(llega("7771110001", "Busco casa", null))).isEqualTo("Suyo"); assertThat(de(llega("7771110003", "Busco casa", null))).isEqualTo("Otro");
        suyo.estado = "APAGADO"; asesores.save(suyo); Lead l = llega("7771110002", "Busco casa", null);
        assertThat(ver(l).reparto).isEqualTo("MANUAL"); assertThat(de(l)).isNull(); assertThat(alertas.findAll()).extracting(z -> z.tipo).contains("YA_EN_21ONLINE");
    }
}
