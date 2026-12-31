package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.web.Directorio;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/** Los dos reportes de dirección, letra por letra, y el directorio de la oficina. */
class ReportesTest extends Base {
    @Autowired Reportes reportes; @Autowired Repos.Reportes guardados; @Autowired Directorio directorio;
    private Reporte de(String tipo) { return guardados.findTop60ByOrderByIdDesc().stream().filter(r -> r.tipo.equals(tipo)).findFirst().orElseThrow(); }
    private Lead entra(String cuando, String tel, String canal) { a(cuando); return bot.llega(new Coordinador.Llegada(canal, "Cliente " + tel.substring(7), tel, null, "Busco casa", null, null)); }
    private void atiende(Lead l, String cuando) { a(cuando); Lead x = ver(l); motor.atendido(x, "asesor"); leads.save(x); }
    private void destino() { jdbc.update("update ajuste set valor='7779990001' where clave='reportes_telefonos'"); }

    @Test void textosOriginalesConCeroClientes() {
        guardia(asesor("Ana Uno", "7770000001"), "2026-12-23"); destino();
        a("2026-12-21T20:30"); reportes.vuelta(); envia(); a("2026-12-22T09:00"); reportes.vuelta();
        assertThat(de("MANANA").texto).isEqualTo("""
                🌙 Reporte de la noche · 21/12 20:30 a 22/12 09:00

                Llegaron 0 clientes (sin canales).
                A las 9:00 se repartieron entre las guardias del día: sin guardia en el calendario.
                Cada guardia tiene 10 minutos por cliente a partir de las 9:10.

                CENTURY 21 JL Prime · reporte automático""");
        assertThat(de("NOCHE").texto).isEqualTo("""
                📊 Reporte del día · 20/12 20:30 a 21/12 20:30

                Clientes recibidos: 0
                Atendidos por la Bandeja: 0 (—) · ayer —
                Primer mensaje al cliente: —
                Relevos: 0 · Faltas: 0
                Sin mensaje todavía: ninguno
                Respuesta más rápida: —

                CENTURY 21 JL Prime · reporte automático""");
        reportes.vuelta(); envia();
        assertThat(enviados.stream().filter(s -> s.para.equals("DIRECCION")).toList()).allSatisfy(s -> { assertThat(s.tipo).isEqualTo("PLANTILLA"); assertThat(s.telefono).isEqualTo("7779990001"); }).extracting(s -> s.extra.get("plantilla")).containsExactlyInAnyOrder("reporte_noche_v3", "reporte_dia_v2");
    }
    @Test void elReporteSumaLoDelNumeroInstitucionalSinEnsayos() {
        destino();
        try {
            for (boolean ensayo : new boolean[] {false, true}) { a("2026-12-21T12:00"); var en = java.sql.Timestamp.from(reloj.t); Long id = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, simulado, desde, creado_en) values (?, ?, ?, ?, ?) returning id", Long.class, "rep" + ensayo, ensayo ? "527770009992" : "527770009991", ensayo, en, en);
                jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, 'r1', 'CLIENTE', 'Hola', ?), (?, 'r2', 'BOT', 'Buenas', ?)", id, en, id, en); jdbc.update("insert into piloto_evento(caso_id, tipo, detalle, en) values (?, 'FALTA_OBSERVADA', 'x', ?)", id, en); }
            a("2026-12-21T20:30"); reportes.vuelta(); String t = de("NOCHE").texto; assertThat(t).contains("Clientes que escribieron a la oficina: 1.", "Contestó el asistente: 1.", "Faltas observadas, sin contar: 1.").doesNotContain("7770009991").endsWith("CENTURY 21 JL Prime · reporte automático");
        } finally { jdbc.execute("truncate piloto_caso restart identity cascade"); }
    }
    @Test void jornadaCompletaDel22() {
        Asesor x = asesor("Ana Uno", "7770000001"), y = asesor("Beto Dos", "7770000002"); destino();
        for (String t : List.of("2026-12-21", "2026-12-22")) { guardia(x, t); guardia(y, t); }
        Lead a = entra("2026-12-21T20:29", "7771110001", "WHATSAPP"), b = entra("2026-12-21T20:30", "7771110002", "WHATSAPP"), c = entra("2026-12-22T08:59", "7771110003", "FORMULARIO");
        assertThat(entra("2026-12-22T08:59", "7771110003", "FORMULARIO").id).isEqualTo(c.id);
        jdbc.update("update lead set reparto='MANUAL', reloj_en='2026-12-22T15:00Z' where id=?", a.id);
        a("2026-12-22T09:00"); reportes.vuelta(); assertThat(guardados.count()).isZero();                      // espera al reparto
        motor.vuelta(); envia(); reportes.vuelta(); envia();
        assertThat(de("MANANA").texto).contains("Llegaron 2 clientes (Formulario de Meta 1, WhatsApp 1).", "guardias del día: Ana Uno (1), Beto Dos (1).");
        long antes = jdbc.queryForObject("select count(*) from lead_evento", Long.class);
        reportes.vuelta(); assertThat(jdbc.queryForObject("select count(*) from lead_evento", Long.class)).isEqualTo(antes);
        Lead d = entra("2026-12-22T09:00", "7771110004", "WHATSAPP"); jdbc.update("update lead set asesor_id=?, reparto='AVISADO' where id=?", x.id, d.id); atiende(d, "2026-12-22T09:03"); atiende(b, "2026-12-22T09:14"); atiende(a, "2026-12-22T10:30");
        entra("2026-12-22T20:29", "7771110005", "WHATSAPP"); entra("2026-12-22T20:30", "7771110006", "WHATSAPP");
        reportes.vuelta(); Reporte r = de("NOCHE");
        assertThat(r.texto).contains("Clientes recibidos: 4 (WhatsApp 3, Formulario de Meta 1)", "Atendidos por la Bandeja: 2 (50 %)", "Sin mensaje todavía: Cliente 003 (", "Cliente 005 (en reparto)").doesNotContain("Cliente 001", "Cliente 006");
        assertThat(r.casos).hasSize(4).doesNotContain(a.id); assertThat(r.conIa).isFalse();
    }
    @Test void ayerPromedioRelevosYRespuestaMasRapida() {
        Asesor x = asesor("Ana Uno Tres", "7770000001"), y = asesor("Beto Dos", "7770000002");
        List<Lead> ayer = new ArrayList<>(); for (int i = 0; i < 4; i++) ayer.add(entra("2026-12-16T11:0" + i, "777222000" + i, "WHATSAPP")); for (int i = 0; i < 3; i++) atiende(ayer.get(i), "2026-12-16T11:10");
        int[] m = {2, 4, 12}; for (int i = 0; i < 3; i++) { Lead l = entra("2026-12-17T12:00", "777333000" + i, "FACEBOOK"); jdbc.update("update lead set asesor_id=?, reparto='AVISADO' where id=?", i == 0 ? x.id : y.id, l.id);
            jdbc.update("insert into lead_evento(lead_id, asesor_id, tipo, detalle, autor, en) values (?,?,'ASIGNADO','GUARDIA','s',now())".replace("now()", "'2026-12-17T18:00Z'"), l.id, i == 0 ? x.id : y.id);
            if (i == 2) jdbc.update("insert into lead_evento(lead_id, asesor_id, tipo, detalle, autor, en) values (?,?,'ASIGNADO','GUARDIA','s','2026-12-17T18:00Z')", l.id, x.id);
            atiende(l, "2026-12-17T12:" + String.format("%02d", m[i])); }
        a("2026-12-17T20:31"); reportes.vuelta(); String t = de("NOCHE").texto;
        assertThat(t).contains("3 (100 %) · ayer 75 %", "Primer mensaje al cliente: 6 min en promedio", "Relevos: 1 · Faltas: 0", "Respuesta más rápida: Ana Uno (2 min)");
    }
    @Test void ceroNoEsLoMismoQueSinDatos() {
        a("2026-12-22T09:12"); reportes.vuelta(); assertThat(de("MANANA").texto).contains("guardias del día: Calendario no disponible."); assertThat(de("MANANA").nota).contains("falta el WhatsApp de Dirección"); assertThat(salidas.count()).isZero();
        a("2026-12-22T09:20"); Lead l = llega("7771110001", "Busco casa", null); asesor("Ana Uno", "7770000001"); motor.vuelta(); assertThat(ver(l).reparto).isEqualTo("PENDIENTE"); assertThat(alertas.findAll()).extracting(z -> z.tipo).contains("SIN_CALENDARIO");
    }
    @Test void tardeYDiaCerradoSeGuardanSinEnviar() {
        destino(); a("2026-12-22T15:00"); reportes.vuelta(); assertThat(de("MANANA").nota).contains("dos horas"); a("2026-12-25T20:31"); reportes.vuelta(); assertThat(de("NOCHE").nota).isNull(); assertThat(salidas.count()).isEqualTo(1); assertThat(de("MANANA").nota).isNotNull();
        a("2027-01-02T09:12"); reportes.vuelta(); assertThat(de("MANANA").texto).contains("01/01 20:30 a 02/01 09:00"); assertThat(salidas.count()).isEqualTo(2);
    }

    @Test void directorioYGuardiasSeRevisanAntesYNadieQuedaPrendido() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("x", "x", AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        try {
            var f = json("{\"leido\":\"x\",\"personas\":{\"Ana Uno\":{\"puesto\":\"Asesor Inmobiliario\",\"correo\":\"ana@ejemplo.test\",\"telefono_21online\":\"527770000001\",\"recibe_por_guardia_o_menos_leads\":true,\"marketing\":false},\"Rosa Mesa\":{\"puesto\":\"Recepción\",\"correo\":\"\",\"telefono_21online\":\"\",\"recibe_por_guardia_o_menos_leads\":false}}}");
            Directorio.Plan p = directorio.revisar(f); assertThat(p.cuenta().get("NUEVA")).isEqualTo(2); assertThat(asesores.count()).isZero();
            directorio.aplicar(f, p.huella(), null); assertThat(asesores.findAll()).allSatisfy(z -> assertThat(z.estado).isEqualTo("APAGADO")).extracting(z -> z.recibe).containsExactly(true, false);
            assertThatThrownBy(() -> directorio.aplicar(f, p.huella(), null)).isInstanceOf(IllegalStateException.class);
            assertThat(directorio.revisar(f).cuenta().get("IGUAL")).isEqualTo(2);
            assertThat(directorio.revisar(json("{\"personas\":{\"ANA UNO\":{\"telefono_21online\":\"527770000099\"}}}")).cuenta().get("ERROR")).isEqualTo(1);
            var g = json("{\"_nota\":\"x\",\"2026-12-15\":[{\"asesor\":\"Ana Uno\",\"inicio\":\"09:00\",\"fin\":\"17:45\",\"estado\":\"Activo\"}],\"2026-12-18\":[{\"asesor\":\"Ana Uno\",\"inicio\":\"09:00\",\"fin\":\"01:00\",\"estado\":\"Activo\"},{\"asesor\":\"Nadie\",\"inicio\":\"09:00\",\"fin\":\"17:45\"}]}");
            Directorio.Plan q = directorio.revisar(g); assertThat(q.cuenta()).containsEntry("NUEVA", 1L).containsEntry("OMITIDA", 1L).containsEntry("ERROR", 1L);
            directorio.aplicar(g, q.huella(), null); assertThat(guardias.findAll()).singleElement().satisfies(z -> assertThat(z.fin).isEqualTo(LocalTime.of(23, 59)));
        } finally { SecurityContextHolder.clearContext(); }
    }
    private static MockMultipartFile json(String t) { return new MockMultipartFile("archivo", "d.json", "application/json", t.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    @Test void lasAlertasUrgentesLleganJuntasYUnaSolaVez() {
        a("2026-12-16T11:00"); Lead l = llega("7771110001", "Hola", null), m = llega("7771110002", "Hola", null); envia(); jdbc.update("update alerta set avisada_en = now()"); enviados.clear(); destino();
        dAlerta(l, "UNA", "Primera cosa", true); dAlerta(m, "DOS", "Segunda cosa", true); dAlerta(m, "TRES", "Sin prisa", false);
        reportes.alertas(); envia(); reportes.alertas(); envia();
        assertThat(enviados).singleElement().satisfies(s -> { assertThat(s.para).isEqualTo("DIRECCION"); assertThat(s.extra.get("plantilla")).isEqualTo("alerta_direccion"); assertThat(s.cuerpo).contains("atender: 2", "Primera cosa", "Segunda cosa").doesNotContain("Sin prisa"); });
        dAlerta(l, "CUATRO", "Otra más", true); pasan(1); reportes.alertas(); envia(); assertThat(enviados).hasSize(1); pasan(5); reportes.alertas(); envia(); assertThat(enviados).hasSize(2);
    }
    @Test void sinTelefonoDeDireccionLoViejoNoSeMandaDespues() {
        Lead l = llega("7771110001", "Hola", null); envia(); enviados.clear(); dAlerta(l, "UNA", "Vieja", true); reportes.alertas(); destino(); pasan(10); reportes.alertas(); envia(); assertThat(enviados).isEmpty();
    }
    @Test void deNocheLasAlertasEsperanALasNueveYLoResueltoNoSale() {
        a("2026-12-16T11:00"); Lead l = llega("7771110001", "Hola", null), m = llega("7771110002", "Hola", null); envia(); jdbc.update("update alerta set avisada_en = now()"); enviados.clear(); destino();
        a("2026-12-16T20:01"); dAlerta(l, "UNA", "Sigue abierta", true); dAlerta(m, "DOS", "Ya se arregló", true); reportes.alertas(); envia(); assertThat(enviados).isEmpty();
        jdbc.update("update alerta set resuelta = true where tipo = 'DOS'"); a("2026-12-17T09:00"); reportes.alertas(); envia(); assertThat(enviados.stream().filter(s -> s.uso.equals("ALERTA"))).singleElement().satisfies(s -> assertThat(s.cuerpo).contains("Sigue abierta").doesNotContain("Ya se arregló"));
    }
    private void dAlerta(Lead l, String tipo, String texto, boolean urgente) { Alerta x = new Alerta(); x.leadId = l.id; x.tipo = tipo; x.texto = texto; x.urgente = urgente; x.en = reloj.ahora(); alertas.save(x); }
    @Test void laCarteraDe21OnlineSeImportaSinCrearClientes() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("x", "x", AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        try {
            asesor("Ana Uno", "7770000001"); var f = excel(List.of("Cliente", "Teléfono", "Asesor"), List.of("Uno", "+527771110001", "ANA UNO"), List.of("Dos", "7771110002", ""), List.of("Tres", "7771110003", "Nadie"));
            Directorio.Plan p = directorio.revisar(f); assertThat(p.que()).isEqualTo("CARTERA"); assertThat(p.cuenta()).containsEntry("NUEVA", 1L).containsEntry("OMITIDA", 1L).containsEntry("ERROR", 1L);
            directorio.aplicar(f, p.huella(), null); assertThat(jdbc.queryForObject("select count(*) from cartera", Long.class)).isEqualTo(1); assertThat(clientes.count()).isZero(); assertThat(directorio.revisar(f).cuenta()).containsEntry("IGUAL", 1L);
        } finally { SecurityContextHolder.clearContext(); }
    }
    @Test void losProspectosDe21OnlineEntranUnaVezYSinAvisarANadie() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("x", "x", AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        try {
            a("2026-12-16T11:00"); Asesor ana = asesor("Ana Uno", "7770000001"), beto = asesor("Beto Dos", "7770000002"); beto.estado = "APAGADO"; asesores.save(beto); destino();
            String cab = "ID,Name,Email,Phone,Stage,Temperature,Lead Type,Estimated Value,Source,Assigned User,Next Follow-Up,Last Follow-Up,Last Stage Moved,Created At,Client Tags\r\n", z = "T10:00:00+00:00";
            String filas = "a1,\"Uno, S.A.\",uno@x.mx,5217771110001,Contactado,warm,Comprador,2500000.00,Manual,ANA UNO,,2026-12-10" + z + ",,2026-12-01" + z + ",comprador\r\n"
                    + "a2,Uno viejo,,+527771110001,Nuevo,,,0.00,,Beto Dos,,,,2026-11-01" + z + ",\r\n" + "a3,Uno perdido,,7771110001,Cerrado Perdido,,,0.00,,Beto Dos,,,,2026-10-01" + z + ",\r\n"
                    + "a4,Dos,,52017771110002,Negociación,,,0.00,mercadolibre,Beto Dos,,,,2026-12-16" + z + ",\r\n" + "a5,Tres,UNO@x.mx,,Visita,,,0.00,instagram,Quien Se Fue,,,,2026-12-02" + z + ",\r\n" + "a6,Cuatro,,17841400000000000,Nuevo,,,0.00,instagram,Quien Se Fue,,,,2026-12-02" + z + ",\r\n";
            var f = json("\uFEFF" + cab + filas); Directorio.Plan p = directorio.revisar(f); assertThat(leads.count()).isZero();
            assertThat(p.que()).isEqualTo("PROSPECTOS"); assertThat(p.cuenta()).containsEntry("NUEVA", 4L).containsEntry("OMITIDA", 2L).containsEntry("ERROR", 0L);
            directorio.aplicar(f, p.huella(), null); assertThat(clientes.count()).isEqualTo(3); assertThat(directorio.revisar(f).cuenta()).containsEntry("NUEVA", 0L).containsEntry("CAMBIA", 0L).containsEntry("IGUAL", 4L);
            motor.vuelta(); reportes.alertas(); envia(); assertThat(enviados).isEmpty(); assertThat(jdbc.queryForObject("select count(*) from alerta", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select asesor_id from cartera where telefono = '7771110001'", Long.class)).isEqualTo(ana.id);

            Lead uno = llega("7771110001", "Hola, sigo interesado", null); envia();            // vuelve a escribir: mismo expediente y mismo asesor
            assertThat(uno.externoId).isEqualTo("a1"); assertThat(clientes.count()).isEqualTo(3); assertThat(ver(uno).asesorId).isEqualTo(ana.id); assertThat(enviados.stream().filter(s -> s.para.equals("ASESOR"))).singleElement().satisfies(s -> assertThat(s.asesorId).isEqualTo(ana.id));
            enviados.clear(); Lead dos = llega("7771110002", "Hola", null); envia();             // su asesor no recibe aquí: decide la oficina
            assertThat(ver(dos).reparto).isEqualTo("MANUAL"); assertThat(enviados.stream().filter(s -> s.para.equals("ASESOR"))).isEmpty();
            var g = json(cab + filas.replace("Contactado", "Visita").replace("Quien Se Fue", "Ana Uno")); Directorio.Plan q = directorio.revisar(g);
            assertThat(q.cuenta()).containsEntry("CAMBIA", 1L).containsEntry("NUEVA", 0L); directorio.aplicar(g, q.huella(), null); assertThat(ver(uno).etapa).isEqualTo("CONTACTADO");      // lo que ya se trabaja aquí no se pisa
        } finally { SecurityContextHolder.clearContext(); }
    }
    @SafeVarargs private static MockMultipartFile excel(List<String>... filas) {
        StringBuilder h = new StringBuilder("<worksheet><sheetData>"); int n = 0;
        for (List<String> f : filas) { n++; h.append("<row>"); for (int i = 0; i < f.size(); i++) h.append("<c r=\"").append((char) ('A' + i)).append(n).append("\" t=\"inlineStr\"><is><t>").append(f.get(i)).append("</t></is></c>"); h.append("</row>"); }
        var b = new java.io.ByteArrayOutputStream(); try (var z = new java.util.zip.ZipOutputStream(b)) { z.putNextEntry(new java.util.zip.ZipEntry("xl/worksheets/sheet1.xml")); z.write(h.append("</sheetData></worksheet>").toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return new MockMultipartFile("archivo", "c.xlsx", null, b.toByteArray());
    }
    @Test void cuentaLosProspectosDe21OnlineYNoAfirmaLoQueNoVe() {
        destino(); a("2026-12-21T12:00"); var en = java.sql.Timestamp.from(reloj.t);
        try {
            jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Member', 'm1', '{\"MemberFullName\":\"Ana Uno\"}', ?)", en);
            for (String[] x : new String[][] {{"r1", "7770009991", "WhatsApp", "Uno"}, {"r2", "7770009992", "WhatsApp", "Dos"}, {"r3", "7770009993", "Facebook", "Tres"}, {"r4", "7770009994", "Manual", "Cuatro"}})
                jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) values ('Lead', ?, ?::jsonb, ?)", x[0], "{\"FirstName\":\"" + x[3] + "\",\"Phones\":[{\"number\":\"" + x[1] + "\"}],\"Stage\":\"Nuevo\",\"AssignedMemberKey\":\"m1\",\"ContactMedium\":\"" + x[2] + "\",\"OriginalEntryTimestamp\":\"" + reloj.t + "\"}", en);
            for (String t : List.of("7770009991", "7770009992")) { Long id = jdbc.queryForObject("insert into piloto_caso(conversacion_id, telefono, simulado, desde, creado_en) values (?, ?, false, ?, ?) returning id", Long.class, "de21" + t, "52" + t, en, en); jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, 'c', 'CLIENTE', 'Hola', ?)", id, en); if (t.endsWith("1")) jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, en) values (?, 'p', 'PERSONA', 'Buenas', ?)", id, java.sql.Timestamp.from(reloj.t.plusSeconds(240))); }
            a("2026-12-21T20:30"); reportes.vuelta(); envia(); String t = de("NOCHE").texto;
            assertThat(t).contains("Clientes recibidos: 3 (", "WhatsApp 2", "Facebook 1", "1 de 2 que se pueden comprobar (50 %)", "Sin mensaje todavía: Dos (").doesNotContain("Tres (", "Cuatro");
            assertThat(enviados.stream().filter(s -> "reporte_dia_v2".equals(s.extra.get("plantilla"))).toList()).singleElement().satisfies(s -> assertThat(s.extra.toString()).contains("3 (", "1 de 2"));
        } finally { jdbc.execute("truncate piloto_caso restart identity cascade"); }
    }
}
