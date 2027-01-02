package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;

import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

/** Del espejo a Salvia, con personas y propiedades ficticias. */
@org.springframework.test.context.TestPropertySource(properties = "jlprime.c21.office-id=656")
class Aplicador21Test extends Base {
    @Autowired Aplicador21 aplicador; final Espejo21 listo = org.mockito.Mockito.mock(Espejo21.class);
    static final String FOTO = "01a00000-0000-7000-8000-00000000000";
    @BeforeEach void vacio() { jdbc.execute("truncate espejo21"); org.mockito.Mockito.when(listo.listo(any())).thenReturn(true); }
    void hay(String tipo, String llave, String datos) { jdbc.update("insert into espejo21 values (?, ?, ?::jsonb, now(), now(), null) on conflict (tipo, llave) do update set datos = excluded.datos", tipo, llave, datos); }
    void persona(String k, String nombre, String tel, String estado) { hay("Member", k, "{\"MemberKey\":\"%s\",\"MemberFullName\":\"%s\",\"MemberPhone\":\"+52 %s\",\"MemberEmail\":\"%s@ejemplo.test\",\"MemberStatus\":\"%s\"}".formatted(k, nombre, tel, k, estado)); }
    void casa(String k, String asesor, String nombre, int precio, int foto) { hay("Property", k, "{\"ListingKey\":\"%s\",\"StandardStatus\":\"Active\",\"OperationType\":\"ForSale\",\"PropertySubType\":\"Single Family Residence\",\"SubdivisionName\":\"Burgos\",\"City\":\"Temixco\",\"ListPrice\":%d,\"ListPriceCurrency\":\"MXN\",\"LivingArea\":150.0,\"PublicRemarks\":\"Bonita casa\",\"ListAgentKey\":%s,\"ListAgentFullName\":\"%s\",\"Media\":[{\"MediaURL\":\"https://cdn.example/media/properties/%s%d/1.jpg\"}]}".formatted(k, precio, asesor == null ? "null" : "\"" + asesor + "\"", nombre, FOTO, foto)); }
    void caso(String k, String asesor, String tel, String etapa, String casa) { hay("Lead", k, "{\"LeadKey\":\"%s\",\"FirstName\":\"Cliente\",\"LastName\":\"%s\",\"Phones\":[{\"number\":\"+52%s\",\"isPrimary\":true}],\"Emails\":[],\"Stage\":\"%s\",\"AssignedMemberKey\":\"%s\",\"ContactMedium\":\"WhatsApp\",\"InterestListingKey\":%s,\"OriginalEntryTimestamp\":\"2026-12-01T10:00:00+00:00\"}".formatted(k, k, tel, etapa, asesor, casa == null ? "null" : "\"" + casa + "\"")); }
    void cliente(String k, String asesor, String tel) { hay("Client", k, "{\"ClientKey\":\"%s\",\"PrimaryMemberKey\":\"%s\",\"Phones\":[{\"number\":\"%s\"}],\"OriginalEntryTimestamp\":\"2026-06-01T10:00:00+00:00\"}".formatted(k, asesor, tel)); jdbc.update("update espejo21 set modificado = '2026-11-01T10:00:00Z' where tipo = 'Client'"); }
    Propiedad de(String clave) { return propiedades.findByClaveIgnoreCase(clave).orElseThrow(); }
    Long deCartera(String tel) { return jdbc.queryForList("select asesor_id from cartera where telefono = ?", Long.class, tel).stream().findFirst().orElse(null); }

    @Test void uneAsesoresSinEncenderANadieYApagaLasBajas() {
        Asesor ana = asesor("Ana Uno", "7770000001"); persona("m1", "Ana Uno Pérez", "7770000001", "Active"); persona("m2", "Beto Dos", "7770000002", "Active"); persona("m3", "Se Fue", "7770000003", "Inactive");
        aplicador.aplicar(listo); aplicador.aplicar(listo); assertThat(asesores.count()).isEqualTo(2); assertThat(asesores.findById(ana.id).orElseThrow()).satisfies(a -> { assertThat(a.externoId).isEqualTo("m1"); assertThat(a.nombre).isEqualTo("Ana Uno Pérez"); assertThat(a.estado).isEqualTo("ACTIVO"); });
        assertThat(asesores.findByTelefono("7770000002").orElseThrow()).satisfies(a -> { assertThat(a.estado).isEqualTo("APAGADO"); assertThat(a.recibe).isFalse(); });
        persona("m1", "Ana Uno Pérez", "7770000001", "Inactive"); aplicador.aplicar(listo); assertThat(asesores.findById(ana.id).orElseThrow().estado).isEqualTo("APAGADO");
    }
    @Test void lasPropiedadesSeUnenPorClaveConSuCaptadorDeHoyYLasRetiradasDejanDeOfrecerse() {
        Asesor ana = asesor("Ana Uno", "7770000001"); persona("m1", "Ana Uno", "7770000001", "Active");
        Propiedad p = propiedad("700001--656", ana), q = propiedad("700002--656", ana), r = propiedad("GI-ABC", ana); p.origenId = FOTO + "1"; p.tipo = "Casa sola"; p.fichaUrl = "https://ejemplo.test/p"; q.origenId = FOTO + "2"; r.origenId = FOTO + "3"; propiedades.saveAll(List.of(p, q, r));
        casa("700001", "m1", "Ana Uno", 3500000, 1); casa("GI-ABC", "m9", "Se Fue", 2000000, 3); casa("700009", null, "Ana Uno", 4000000, 9); aplicador.aplicar(listo);
        assertThat(de("700001--656")).satisfies(x -> { assertThat(x.id).isEqualTo(p.id); assertThat(x.precio).isEqualByComparingTo("3500000"); assertThat(x.tipo).isEqualTo("Casa sola"); assertThat(x.fichaUrl).isEqualTo("https://ejemplo.test/p"); assertThat(x.captadorId).isEqualTo(ana.id); assertThat(x.descripcion).isEqualTo("Bonita casa"); });
        assertThat(de("GI-ABC").captadorId).as("quien captó ya no está: no se queda el anterior").isNull(); assertThat(de("700009--656").captadorId).isEqualTo(ana.id); assertThat(de("700009--656").tipo).isEqualTo("Casa"); assertThat(de("700002--656").estado).isEqualTo("PENDIENTE");
        int veces = jdbc.queryForObject("select count(*) from auditoria", Integer.class); aplicador.aplicar(listo); assertThat(propiedades.count()).isEqualTo(4); assertThat(jdbc.queryForObject("select count(*) from auditoria", Integer.class)).as("sin cambios no se llena la bitácora").isEqualTo(veces);
    }
    @Test void siDeGolpeLlegaSinPrecioOSinCaptadorNoSeAplica() {
        persona("m1", "Ana Uno", "7770000001", "Active"); for (int i = 0; i < 12; i++) casa("70010" + i, "m1", "Ana Uno", 3000000, i); aplicador.aplicar(listo); long con = propiedades.findAll().stream().filter(p -> p.captadorId != null).count(); assertThat(con).isEqualTo(12);
        for (int i = 0; i < 8; i++) casa("70010" + i, null, "", 3000000, i); try { aplicador.aplicar(listo); } catch (com.jlprime.api.c21.Cliente21.Error e) { assertThat(e).hasMessageContaining("sin captador"); } assertThat(propiedades.findAll().stream().filter(p -> p.captadorId != null).count()).isEqualTo(12);
    }
    @Test void siLaApiNoDiceQuienCaptoValeLoLeidoEnLaFicha() {
        Asesor ana = asesor("Ana Uno", "7770000001"), beto = asesor("Beto Dos", "7770000002"); persona("m1", "Ana Uno", "7770000001", "Active"); persona("m2", "Beto Dos", "7770000002", "Active"); Propiedad p = propiedad("700001--656", null); p.origenId = FOTO + "1"; propiedades.save(p);
        casa("700001", null, "", 3500000, 1); aplicador.aplicar(listo); assertThat(de("700001--656").captadorId).isNull();
        jdbc.update("insert into captador_ficha(propiedad_id, asesor_id, de) values (?, ?, 'Dirección')", p.id, ana.id); aplicador.aplicar(listo); assertThat(de("700001--656").captadorId).isEqualTo(ana.id);
        casa("700001", null, "JL Prime", 3500000, 1); aplicador.aplicar(listo); assertThat(de("700001--656").captadorId).as("la API pone el nombre de la oficina").isEqualTo(ana.id);
        casa("700001", "m2", "Beto Dos", 3500000, 1); aplicador.aplicar(listo); assertThat(de("700001--656").captadorId).as("si la API lo dice, manda la API").isEqualTo(beto.id);
    }
    @Test void siLasClavesNoCoincidenNoTocaElInventario() {
        persona("m1", "Ana Uno", "7770000001", "Active"); for (int i = 1; i < 4; i++) { Propiedad p = propiedad("70000" + i + "--656", null); p.origenId = FOTO + i; propiedades.save(p); } casa("999999", "m1", "Ana Uno", 3500000, 8);
        aplicador.aplicar(listo); assertThat(propiedades.count()).isEqualTo(3); assertThat(de("700001--656").estado).isEqualTo("ACTIVA"); assertThat(aplicador.estado().get("Propiedades")).startsWith("No se aplicó");
    }
    @Test void quienAtiendeSaleDelProspectoAbiertoYLuegoDelClienteYElRepartoLoRespeta() {
        Asesor ana = asesor("Ana Uno", "7770000001"), beto = asesor("Beto Dos", "7770000002"); guardia(beto, "2026-12-16"); persona("m1", "Ana Uno", "7770000001", "Active"); persona("m2", "Beto Dos", "7770000002", "Active");
        jdbc.update("insert into cartera values ('7771119999', ?, now())", ana.id);
        cliente("c1", "m2", "+52 777 111 0001"); caso("l1", "m1", "7771110001", "Contactado", null); cliente("c2", "m1", "5217771110002"); cliente("c3", "m2", "7771110003"); caso("l3", "m1", "7771110003", "Cerrado Perdido", null); cliente("c4", "m9", "7771110004"); aplicador.aplicar(listo);
        assertThat(deCartera("7771110001")).isEqualTo(ana.id); assertThat(deCartera("7771110002")).isEqualTo(ana.id); assertThat(deCartera("7771110003")).isEqualTo(beto.id); assertThat(deCartera("7771110004")).isNull(); assertThat(deCartera("7771119999")).as("lo que ya no está en 21Online sale").isNull();
        assertThat(de(llega("7771110002", "Busco casa", null))).isEqualTo("Ana Uno"); assertThat(enviados).isEmpty();
    }
    @Test void losProspectosEntranUnaVezLigadosASuPropiedadYSinAvisar() {
        Asesor ana = asesor("Ana Uno", "7770000001"); persona("m1", "Ana Uno", "7770000001", "Active"); casa("700001", "m1", "Ana Uno", 3500000, 1); caso("l1", "m1", "7771110001", "Contactado", "700001"); caso("l2", "m1", "7771110002", "Nuevo", null);
        aplicador.aplicar(listo); aplicador.aplicar(listo); assertThat(leads.count()).isEqualTo(2); Lead l = leads.findAll().stream().filter(x -> "l1".equals(x.externoId)).findFirst().orElseThrow();
        assertThat(l.asesorId).isEqualTo(ana.id); assertThat(l.etapa).isEqualTo("CONTACTADO"); assertThat(l.propiedadId).isEqualTo(de("700001--656").id); motor.vuelta(); envia(); assertThat(enviados).isEmpty();
        caso("l1", "m1", "7771110001", "Propuesta", "700001"); aplicador.aplicar(listo); assertThat(ver(l).etapa).isEqualTo("PROPUESTA"); jdbc.update("update espejo21 set datos = datos || '{\"Stage\":\"Cerrado Ganado\",\"ModificationTimestamp\":\"2026-12-14T10:00:00Z\"}' where llave = 'l1'"); aplicador.aplicar(listo); assertThat(ver(l).etapa).isEqualTo("GANADO"); assertThat(ver(l).etapaEn).as("el cierre no lleva la fecha de llegada").isEqualTo(java.time.Instant.parse("2026-12-14T10:00:00Z"));
    }
    @Test void siLosProspectosTienenOtroIdentificadorNoSeDuplican() {
        persona("m1", "Ana Uno", "7770000001", "Active"); for (int i = 1; i < 4; i++) caso("l" + i, "m1", "777111000" + i, "Nuevo", null); aplicador.aplicar(listo); jdbc.update("update espejo21 set llave = 'z' || llave, datos = jsonb_set(datos, '{LeadKey}', to_jsonb('z' || llave)) where tipo = 'Lead'");
        aplicador.aplicar(listo); assertThat(leads.count()).isEqualTo(3); assertThat(aplicador.estado().get("Prospectos")).contains("se duplicarían");
    }

    // ---- Fotos y precio cuando la API anterior ya no está
    void medios(String k, String... xs) { jdbc.update("update espejo21 set datos = jsonb_set(datos, '{Media}', ?::jsonb) where llave = ?", "[" + String.join(",", Arrays.stream(xs).map(x -> { String[] y = x.split(" "); return "{\"MediaCategory\":\"" + y[0] + "\",\"MediaURL\":\"https://cdn.example/media/properties/" + FOTO + "1/" + y[1] + "\"}"; }).toList()) + "]", k); }
    List<String> se(Long id) { return jdbc.queryForList("select origen from foto where propiedad_id = ? and retirada_en is null order by orden", String.class, id); }
    @Test void lasFotosOficialesEntranSinBorrarLasDeAntes() {
        persona("m1", "Ana Uno", "7770000001", "Active"); casa("700001", "m1", "Ana Uno", 3500000, 1); medios("700001", "photo a.jpg", "floorplan plano.jpg", "photo b.jpg"); aplicador.aplicar(listo); Long id = de("700001--656").id; assertThat(se(id)).as("los planos no son fotos").hasSize(2).noneMatch(u -> u.contains("plano"));
        medios("700001", "photo c.jpg", "photo b.jpg"); aplicador.aplicar(listo); assertThat(se(id)).hasSize(2).first().asString().endsWith("c.jpg"); assertThat(jdbc.queryForObject("select count(*) from foto", Integer.class)).as("la que salió se guarda").isEqualTo(3); assertThat(de("700001--656").fotoUrl).endsWith("c.jpg"); medios("700001"); aplicador.aplicar(listo); assertThat(se(id)).as("vacío no las quita").hasSize(2);
        jdbc.update("delete from foto"); for (int i = 0; i < 2; i++) jdbc.update("insert into foto(propiedad_id, orden, origen, url) values (?, ?, ?, 'https://res.example/x.jpg')", id, i, "https://cdn.vieja.example/uploads/" + i + ".jpg"); medios("700001", "photo a.jpg", "photo b.jpg"); aplicador.aplicar(listo); assertThat(se(id)).as("son las mismas: no se vuelven a subir").allMatch(u -> u.contains("uploads"));
        medios("700001", "photo a.jpg", "photo b.jpg", "photo d.jpg"); aplicador.aplicar(listo); assertThat(se(id)).hasSize(3).noneMatch(u -> u.contains("uploads")); assertThat(jdbc.queryForObject("select count(*) from foto where retirada_en is not null", Integer.class)).isEqualTo(2);
    }
    @Test void siNoSeSabeSiElPrecioSePublicaNoSeOfreceHastaQueAlguienLoConfirme() {
        persona("m1", "Ana Uno", "7770000001", "Active"); casa("700001", "m1", "Ana Uno", 3500000, 1); aplicador.aplicar(listo); assertThat(de("700001--656")).satisfies(p -> { assertThat(p.precioOculto).isTrue(); assertThat(p.precioOcultoDe).isEqualTo("SIN_DATO"); assertThat(p.precio).isEqualByComparingTo("3500000"); });
        jdbc.update("update propiedad set precio_oculto = false, precio_oculto_de = 'PERSONA'"); casa("700001", "m1", "Ana Uno", 3600000, 1); aplicador.aplicar(listo); assertThat(de("700001--656")).satisfies(p -> { assertThat(p.precioOculto).isFalse(); assertThat(p.precioOcultoDe).isEqualTo("PERSONA"); assertThat(p.precio).isEqualByComparingTo("3600000"); });
    }
    @Test void siElPrecioNuevoNoSirveElAnteriorDejaDeDecirse() {
        persona("m1", "Ana Uno", "7770000001", "Active"); casa("700001", "m1", "Ana Uno", 3500000, 1); aplicador.aplicar(listo); jdbc.update("update propiedad set precio_oculto = false, precio_oculto_de = 'PERSONA'");
        casa("700001", "m1", "Ana Uno", 100, 1); aplicador.aplicar(listo); assertThat(de("700001--656")).satisfies(p -> { assertThat(p.estado).isEqualTo("ACTIVA"); assertThat(p.precio).isEqualByComparingTo("3500000"); assertThat(p.precioOculto).isTrue(); });
    }
    @Test void unTerrenoMideLoDelTerrenoAunqueTengaUnCuarto() {
        persona("m1", "Ana Uno", "7770000001", "Active"); casa("700001", "m1", "Ana Uno", 3500000, 1); casa("700002", "m1", "Ana Uno", 3500000, 2); jdbc.update("update espejo21 set datos = datos || '{\"LivingArea\":21,\"LotSizeArea\":995}' where tipo = 'Property'"); jdbc.update("update espejo21 set datos = datos || '{\"PropertySubType\":\"Unimproved Land\"}' where llave = '700001'");
        aplicador.aplicar(listo); assertThat(de("700001--656").superficieM2).isEqualByComparingTo("995"); assertThat(de("700002--656").superficieM2).as("una casa, su construcción").isEqualByComparingTo("21");
    }
    @Test void siCambiaLaPalabraActivoNoSeApagaATodoElEquipo() {
        for (int i = 1; i <= 3; i++) persona("m" + i, "Persona " + i + " Uno", "777000000" + i, "Active"); aplicador.aplicar(listo); jdbc.update("update asesor set estado = 'ACTIVO', recibe = true");
        for (int i = 1; i <= 3; i++) persona("m" + i, "Persona " + i + " Uno", "777000000" + i, "Activo"); aplicador.aplicar(listo); assertThat(asesores.findAll()).allMatch(a -> a.recibe && a.estado.equals("ACTIVO")); assertThat(alertas.findAll()).anyMatch(a -> a.tipo.equals("APLICAR_21_ASESORES") && !a.resuelta);
        for (int i = 1; i <= 3; i++) persona("m" + i, "Persona " + i + " Uno", "777000000" + i, "Active"); aplicador.aplicar(listo); assertThat(alertas.findAll()).noneMatch(a -> a.tipo.equals("APLICAR_21_ASESORES") && !a.resuelta);
    }
    @Test void laVendidaQueSigueEnLaLecturaDejaDeOfrecerse() {
        persona("m1", "Ana Uno", "7770000001", "Active"); for (int i = 1; i <= 3; i++) casa("70000" + i, "m1", "Ana Uno", 3000000 + i, i); aplicador.aplicar(listo); assertThat(de("700001--656").estado).isEqualTo("ACTIVA");
        jdbc.update("update espejo21 set datos = jsonb_set(datos, '{StandardStatus}', '\"Closed\"') where llave = '700001'"); jdbc.update("update espejo21 set datos = jsonb_set(datos, '{StandardStatus}', '\"Withdrawn\"') where llave = '700002'"); aplicador.aplicar(listo);
        assertThat(de("700001--656").estado).isEqualTo("CERRADA"); assertThat(de("700002--656").estado).isEqualTo("CANCELADA"); assertThat(de("700003--656").estado).isEqualTo("ACTIVA");
    }
}
