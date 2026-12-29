package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jlprime.api.modelo.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Qué propiedades quedan con lo que pidió cada cliente, y lo que se sabe de cada ficha. Hoy es 16 de diciembre de 2026. */
class CoincidenciasTest extends Base {
    Asesor ana, beto; int n;
    RequestPostProcessor como(String rol, Long asesor, boolean prueba) { Usuario u = new Usuario(); u.nombre = "Persona de prueba"; u.rol = rol; u.asesorId = asesor; u.prueba = prueba; return authentication(new UsernamePasswordAuthenticationToken(u, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)))); }
    RequestPostProcessor direccion() { return como("DIRECCION", null, false); }
    Propiedad casa(String clave, long precio, Consumer<Propiedad> con) { Propiedad p = propiedad(clave, ana); p.precio = BigDecimal.valueOf(precio); p.recamaras = 3; con.accept(p); return propiedades.save(p); }
    Lead busca(String tipo, String zona, Long presupuesto, Asesor de, Consumer<Lead> con) {
        Cliente c = new Cliente(); c.nombre = "Cliente " + ++n; c.telefono = "777200" + String.format("%04d", n); c = clientes.save(c);
        Lead l = new Lead(); l.clienteId = c.id; l.canal = "WHATSAPP"; l.tipo = tipo; l.zona = zona; l.presupuesto = presupuesto == null ? null : BigDecimal.valueOf(presupuesto); l.asesorId = de == null ? null : de.id; l.llegoEn = reloj.t; l.etapaEn = reloj.t; con.accept(l); return leads.save(l);
    }
    ResultActions ve(String ruta, RequestPostProcessor quien) throws Exception { return web.perform(get("/api/v1" + ruta).with(quien)); }
    ResultActions revisa(Lead l, Propiedad p, String estado, RequestPostProcessor quien) throws Exception { return web.perform(post("/api/v1/leads/" + l.id + "/coincidencias/" + p.id).contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"" + estado + "\"}").with(quien).with(csrf())); }
    @BeforeEach void equipo() { ana = asesor("Ana Uno", "7770000001"); beto = asesor("Beto Dos", "7770000002"); jdbc.execute("truncate propiedad_historia, piloto_caso, coincidencia cascade"); }

    @Test void diceQueCumpleQueNoYQueFalta() throws Exception {
        Propiedad si = casa("740001", 3_800_000, p -> p.descripcion = "Casa con alberca."), duda = casa("740002", 2_000_000, p -> { }), cara = casa("740003", 4_300_000, p -> p.descripcion = "Casa con alberca.");
        casa("740004", 3_500_000, p -> p.operacion = "RENTA"); casa("740005", 3_500_000, p -> p.moneda = "USD"); casa("740006", 3_500_000, p -> p.estado = "PENDIENTE"); casa("740007", 3_500_000, p -> p.titulo = "Casa VENDIDA"); casa("740008", 3_500_000, p -> p.zona = "Centro, Cuautla");
        Lead l = busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> x.necesidades = "casa de 3 recámaras con alberca");
        ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.porRevisar").value(2)).andExpect(jsonPath("$.vigencia").value("RECIENTE")).andExpect(jsonPath("$.preguntar").isEmpty())
            .andExpect(jsonPath("$.cumplen[0].propiedadId").value(si.id)).andExpect(jsonPath("$.cumplen[0].asesora").value("Ana Uno")).andExpect(jsonPath("$.cumplen[0].razones", org.hamcrest.Matchers.hasItems("dentro de su presupuesto", "cumple: alberca"))).andExpect(jsonPath("$.cumplen[0].faltan").isEmpty())
            .andExpect(jsonPath("$.cumplen[1].propiedadId").value(duda.id)).andExpect(jsonPath("$.cumplen[1].faltan[0]").value("alberca")).andExpect(jsonPath("$.casi[?(@.propiedadId == " + cara.id + ")].noCumple[0]").value("pasa de su presupuesto")).andExpect(jsonPath("$..clave", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItems("740004"))))
            .andExpect(jsonPath("$..clave", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.in(List.of("740001", "740002", "740003", "740008")))));
        ve("/propiedades/" + si.id + "/coincidencias", direccion()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.cumplen[0].leadId").value(l.id)).andExpect(jsonPath("$.cumplen[0].cliente").value("Cliente 1"));
    }
    @Test void loQueNoHaDichoSeSuponePorLaPropiedadQueLeIntereso() throws Exception {
        Propiedad vio = casa("741001", 3_000_000, p -> p.estado = "CERRADA"), otra = casa("741002", 3_200_000, p -> p.zona = "Lomas, Temixco"); casa("741003", 6_000_000, p -> { });
        Lead l = busca("SIN_TIPO", null, null, ana, x -> x.propiedadId = vio.id), nada = busca("SIN_TIPO", null, null, ana, x -> { });
        ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.cumplen[0].propiedadId").value(otra.id)).andExpect(jsonPath("$.cumplen[0].razones", org.hamcrest.Matchers.hasItem("precio parecido al de la propiedad por la que preguntó"))).andExpect(jsonPath("$.preguntar", org.hamcrest.Matchers.hasItems("su presupuesto", "la zona")));
        ve("/leads/" + nada.id + "/coincidencias", direccion()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.preguntar[0]").value("si busca comprar o rentar"));
    }
    @Test void quienVendeYLosCerradosNoCuentanYLoAntiguoSeAvisa() throws Exception {
        Propiedad p = casa("742001", 3_000_000, x -> { }); busca("VENDEDOR", "Burgos", 4_000_000L, ana, x -> { }); busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> x.etapa = "PERDIDO"); busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> x.colega = true);
        busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> x.llegoEn = reloj.t.minusSeconds(200L * 86_400)); ve("/propiedades/" + p.id + "/coincidencias", direccion()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.antiguas").value(1)).andExpect(jsonPath("$.porRevisar").value(0)).andExpect(jsonPath("$.cumplen[0].vigencia").value("ANTIGUA"));
        a("2026-12-16T11:00"); ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar").value(0));
    }
    @Test void loRevisadoNoSeRepiteHastaQueCambieElPrecioOLoQuePide() throws Exception {
        a("2026-12-16T12:00"); Propiedad p = casa("743001", 3_000_000, x -> { }); Lead l = busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> { });
        ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar").value(1)).andExpect(jsonPath("$.clientes").value(1)); revisa(l, p, "DESCARTADA", direccion()).andExpect(status().isOk()); ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar").value(0));
        ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(jsonPath("$.porRevisar").value(0)).andExpect(jsonPath("$.cumplen[0].estado").value("DESCARTADA")).andExpect(jsonPath("$.cumplen[0].quien").value("Persona de prueba"));
        p.precio = BigDecimal.valueOf(2_800_000); propiedades.save(p); ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(jsonPath("$.porRevisar").value(1)).andExpect(jsonPath("$.cumplen[0].estado").value("POR_REVISAR")).andExpect(jsonPath("$.cumplen[0].cambio").value(true));
        pasan(11); ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar").value(1)); revisa(l, p, "REVISADA", direccion()).andExpect(status().isOk()); Lead x = ver(l); x.presupuesto = BigDecimal.valueOf(3_500_000); leads.save(x);
        ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(jsonPath("$.porRevisar").value(1)); revisa(l, p, "OTRA", direccion()).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from salida", Long.class)).as("nunca le escribe a nadie").isZero(); assertThat(ver(l).asesorId).isEqualTo(ana.id);
    }
    @Test void cadaAsesoraVeSoloASusClientesYLaDemostracionNada() throws Exception {
        a("2026-12-16T13:00"); Propiedad p = casa("744001", 3_000_000, x -> { }); Lead suyo = busca("COMPRADOR", "Burgos", 4_000_000L, ana, x -> { }), ajeno = busca("COMPRADOR", "Burgos", 4_000_000L, beto, x -> { }); var a = como("ASESOR", ana.id, false);
        ve("/propiedades/" + p.id + "/coincidencias", a).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.cumplen[0].leadId").value(suyo.id)); ve("/leads/" + ajeno.id + "/coincidencias", a).andExpect(status().isForbidden()); revisa(ajeno, p, "REVISADA", a).andExpect(status().isForbidden());
        ve("/coincidencias/pendientes", a).andExpect(jsonPath("$.porRevisar").value(1)); ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar").value(2)); ve("/coincidencias/pendientes", como("ASESOR", null, false)).andExpect(jsonPath("$.porRevisar").value(0));
        ve("/coincidencias/pendientes", como("CONSULTA", null, false)).andExpect(status().isForbidden()); var demo = como("DIRECCION", null, true); ve("/coincidencias/pendientes", demo).andExpect(jsonPath("$.porRevisar").value(0)); ve("/propiedades/" + p.id + "/coincidencias", demo).andExpect(status().isBadRequest()); ve("/leads/" + suyo.id + "/coincidencias", demo).andExpect(status().isForbidden()); ve("/propiedades/" + p.id + "/detalle", demo).andExpect(status().isBadRequest());
    }
    @Test void loQueDijoAlPilotoTambienCuenta() throws Exception {
        casa("745001", 3_000_000, x -> x.recamaras = 2); casa("745002", 3_100_000, x -> x.recamaras = 4); Lead l = busca("SIN_TIPO", null, null, ana, x -> { }); String tel = clientes.findById(l.clienteId).orElseThrow().telefono;
        jdbc.update("insert into piloto_caso(conversacion_id, telefono, simulado, perfil, desde, creado_en) values ('c1', ?, false, '{\"operacion\":\"VENTA\",\"tipo_inmueble\":\"Casa\",\"zonas\":[\"Burgos\"],\"presupuesto\":4000000,\"recamaras\":3}'::jsonb, now(), ?)", "+521" + tel, java.sql.Timestamp.from(reloj.t));
        ve("/leads/" + l.id + "/coincidencias", direccion()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.cumplen[0].clave").value("745002")).andExpect(jsonPath("$.casi[0].noCumple[0]").value("tiene 2 recámaras"));
    }
    @Test void laListaDistingueTerrenoDeConstruccionYLoQueNoSeSabe() throws Exception {
        casa("746001", 3_000_000, p -> { p.caracteristicas = "Construcción: 180 m². Terreno: 250 m². Estacionamientos: 2."; p.superficieM2 = BigDecimal.valueOf(180); p.descripcion = "Casa con jardín, sin alberca."; }); casa("746002", 900_000, p -> { p.tipo = "Terreno"; p.superficieM2 = BigDecimal.valueOf(800); }); casa("746003", 3_000_000, p -> p.superficieM2 = BigDecimal.valueOf(200));
        ve("/propiedades", direccion()).andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$[0].clave").value("746001")).andExpect(jsonPath("$[0].construccion").value(180)).andExpect(jsonPath("$[0].terreno").value(250)).andExpect(jsonPath("$[0].estacionamientos").value(2)).andExpect(jsonPath("$[0].alberca").value(false)).andExpect(jsonPath("$[0].jardin").value(true))
            .andExpect(jsonPath("$[1].terreno").value(800)).andExpect(jsonPath("$[1].construccion").isEmpty()).andExpect(jsonPath("$[2].construccion").isEmpty()).andExpect(jsonPath("$[2].terreno").isEmpty()).andExpect(jsonPath("$[2].alberca").isEmpty());
    }
    @Test void elDetalleTraeLosCambiosDePrecioConocidosYLasParecidas() throws Exception {
        Propiedad p = casa("747001", 3_000_000, x -> { }); casa("747002", 3_200_000, x -> { }); casa("747003", 3_100_000, x -> x.estado = "PENDIENTE"); p.precio = BigDecimal.valueOf(2_900_000); propiedades.save(p);
        ve("/propiedades/" + p.id + "/detalle", como("CONSULTA", null, false)).andExpect(jsonPath("$.precios.length()").value(1)).andExpect(jsonPath("$.precios[0].antes").value(3_000_000)).andExpect(jsonPath("$.precios[0].despues").value(2_900_000)).andExpect(jsonPath("$.registroDesde").isNotEmpty()).andExpect(jsonPath("$.de21").value(false)).andExpect(jsonPath("$.leida").isEmpty())
            .andExpect(jsonPath("$.parecidas.length()").value(1)).andExpect(jsonPath("$.parecidas[0].clave").value("747002")).andExpect(jsonPath("$.parecidas[0].razones[0]").value("misma zona"));
    }
    /** 200 propiedades y 2,000 prospectos: el cruce completo solo corre cada diez minutos. */
    @Test void aguantaDoscientasPropiedadesYDosMilProspectos() throws Exception {
        a("2026-12-16T15:00"); String[] zonas = {"Burgos, Temixco", "Vista Hermosa, Cuernavaca", "Delicias, Cuernavaca", "Sumiya, Jiutepec"}; String texto = "Amplia propiedad con jardín, terraza y vigilancia las 24 horas, cerca de comercios y escuelas. ".repeat(12);
        for (int i = 0; i < 200; i++) { int k = i; casa("75" + String.format("%04d", i), 2_000_000 + i * 20_000L, p -> { p.zona = zonas[k % 4]; p.descripcion = texto + (k % 3 == 0 ? "Alberca propia." : ""); }); }
        for (int i = 0; i < 2000; i++) { int k = i; busca("COMPRADOR", zonas[k % 4].split(",")[0], 2_500_000L + k % 7 * 500_000L, k % 2 == 0 ? ana : beto, l -> l.necesidades = "casa de 3 recámaras con jardín" + (k % 5 == 0 ? " y alberca" : "")); }
        long t0 = System.nanoTime(); ve("/coincidencias/pendientes", direccion()).andExpect(jsonPath("$.porRevisar", org.hamcrest.Matchers.greaterThan(10_000))); long t1 = System.nanoTime(); ve("/coincidencias/pendientes", direccion()).andExpect(status().isOk()); long t2 = System.nanoTime();
        ve("/propiedades/" + propiedades.porClave("750041").orElseThrow().id + "/coincidencias", direccion()).andExpect(jsonPath("$.cumplen.length()").value(50)); long t3 = System.nanoTime(); ve("/leads/" + leads.findAll().getFirst().id + "/coincidencias", direccion()).andExpect(status().isOk()); long t4 = System.nanoTime(); ve("/propiedades", direccion()).andExpect(status().isOk()); long t5 = System.nanoTime();
        System.out.printf("COSTO cruce=%d ms, guardado=%d ms, propiedad=%d ms, cliente=%d ms, lista=%d ms%n", (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, (t4 - t3) / 1_000_000, (t5 - t4) / 1_000_000); assertThat((t1 - t0) / 1_000_000).isLessThan(20_000); assertThat((t3 - t2) / 1_000_000).isLessThan(5_000);
    }
}
