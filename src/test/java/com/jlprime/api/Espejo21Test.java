package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.c21.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** La API Externa de 21Online con un servidor inventado y personas ficticias. */
class Espejo21Test extends Base {
    @Autowired TransactionTemplate tx; @Autowired Cupo21 cupo; HttpServer s; Lat21 lat; Espejo21 espejo; final List<String> pedidos = Collections.synchronizedList(new ArrayList<>()); final Map<String, String> da = new HashMap<>(); final Map<String, Integer> codigo = new HashMap<>(); String espera, cuerpo;
    @BeforeEach void abre() throws Exception {
        jdbc.execute("truncate espejo21"); s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", x -> {
            String u = x.getRequestURI().toString(), tipo = x.getRequestURI().getPath().replaceAll(".*/", ""); byte[] b; int c = 200;
            if (u.equals("/oauth2/token")) b = "{\"access_token\":\"pase\",\"expires_in\":3600}".getBytes();
            else { pedidos.add(x.getRequestMethod() + " " + u + " " + x.getRequestHeaders().getFirst("Authorization")); c = codigo.getOrDefault(tipo, 200); b = da.getOrDefault(u.contains("cursor=") ? tipo + "2" : tipo, "{\"value\":[],\"nextLink\":null}").getBytes(); }
            if (c != 200 && cuerpo != null) b = cuerpo.getBytes(); if (espera != null) x.getResponseHeaders().add("Retry-After", espera); x.sendResponseHeaders(c, b.length); x.getResponseBody().write(b); x.close(); }); s.start();
        lat = new Lat21("http://127.0.0.1:" + s.getAddress().getPort(), "yo", "clave-falsa"); org.springframework.test.util.ReflectionTestUtils.setField(lat, "pausaMs", 5L); espejo = new Espejo21(lat, jdbc, tx, reloj, cupo);
    }
    @AfterEach void cierra() { s.stop(0); }
    static String lista(String siguiente, String... xs) { return "{\"value\":[" + String.join(",", xs) + "],\"nextLink\":" + (siguiente == null ? "null" : "\"" + siguiente + "\"") + "}"; }
    static String x(String tipo, String k) { return "{\"" + tipo + "Key\":\"" + k + "\",\"FirstName\":\"Persona Ficticia\",\"ModificationTimestamp\":\"2026-12-16T15:00:00+00:00\"}"; }
    int vivos(String tipo) { return jdbc.queryForObject("select count(*) from espejo21 where tipo = ? and retirado_en is null", Integer.class, tipo); }

    @Test void copiaTodasLasPaginasSoloLeyendoYSinSalirDelServidor() {
        da.put("Client", lista("https://otro.example/api/v1/external/Client?cursor=abc", x("Client", "a"), x("Client", "b"))); da.put("Client2", lista(null, x("Client", "c")));
        espejo.copiar(lat); pasan(15); espejo.copiar(lat);
        assertThat(vivos("Client")).isEqualTo(3); assertThat(pedidos).allMatch(p -> p.startsWith("GET /api/v1/external/") && p.endsWith("Bearer pase"));
        assertThat(pedidos).anyMatch(p -> p.contains("Client?cursor=abc")).anyMatch(p -> p.contains("Client?top=200&ModificationTimestamp.gt=2026-12-16T14%3A50%3A00Z"));
    }
    @Test void loQueSaleSeRetiraSinGuardarDatosPersonales() {
        da.put("Client", lista(null, x("Client", "a"), x("Client", "b"))); da.put("Property", lista(null, x("Listing", "p"), x("Listing", "q"))); espejo.copiar(lat);
        da.put("Client", lista(null, x("Client", "a"))); da.put("Property", lista(null, x("Listing", "p"))); pasan(12 * 60 + 1); espejo.copiar(lat);
        assertThat(vivos("Client")).isEqualTo(1); assertThat(vivos("Property")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select datos::text from espejo21 where llave = 'b'", String.class)).isEqualTo("{}"); assertThat(jdbc.queryForObject("select datos->>'ListingKey' from espejo21 where llave = 'q'", String.class)).isEqualTo("q");
    }
    @Test void siLlegaIncompletoNoRetiraNiGuarda() {
        da.put("Member", lista(null, x("Member", "a"), x("Member", "b"), x("Member", "c"))); espejo.copiar(lat); da.put("Member", lista(null, x("Member", "z"))); pasan(30); espejo.copiar(lat);
        assertThat(vivos("Member")).isEqualTo(3); assertThat(espejo.estado().get(1).get("falla").toString()).contains("no se retira nada");
        da.put("Member", lista("/api/v1/external/Member?cursor=x", x("Member", "a"))); da.put("Member2", lista("/api/v1/external/Member?cursor=x", x("Member", "b"))); pasan(30); espejo.copiar(lat);
        assertThat(espejo.estado().get(1).get("falla")).isEqualTo("La paginación no avanza"); assertThat(vivos("Member")).isEqualTo(3);
    }
    @Test void siNoCambioNadaNoSeVuelveAAplicarTodo() {
        java.util.function.Supplier<Boolean> toca = () -> jdbc.queryForObject("select aplicada_en is null or aplicada_en < bien_en from espejo21_estado where tipo = 'Lead'", Boolean.class);
        da.put("Lead", muchos("Lead", 0, 5)); espejo.copiar(lat); assertThat(toca.get()).isTrue(); espejo.aplicada("Lead"); pasan(15); da.put("Lead", lista(null)); espejo.copiar(lat); assertThat(toca.get()).as("leyó y no había nada nuevo").isFalse();
        pasan(15); da.put("Lead", muchos("Lead", 5, 6)); espejo.copiar(lat); assertThat(toca.get()).as("llegó uno").isTrue();
    }
    @Test void sinPermisoDeProspectosLoDemasSigue() {
        codigo.put("Lead", 403); da.put("Office", lista(null, x("Office", "o"))); espejo.copiar(lat);
        assertThat(vivos("Office")).isEqualTo(1); assertThat(espejo.estado().getLast()).containsEntry("tipo", "Lead").containsEntry("falla", "Falta el permiso en 21Online");
    }
    @Test void unEnlaceQueNoEsDeLaApiNoSeSigue() { assertThatThrownBy(() -> lat.leer("https://otro.example/robar")).hasMessageContaining("no es de su API"); assertThatThrownBy(() -> lat.leer("/api/v1/external/../../otra")).hasMessageContaining("no es de su API"); assertThat(pedidos).isEmpty(); }

    static String muchos(String tipo, int desde, int hasta) { return lista(null, java.util.stream.IntStream.range(desde, hasta).mapToObj(i -> x(tipo, "k" + i)).toArray(String[]::new)); }
    Map<String, Object> de(String tipo) { return espejo.estado().stream().filter(e -> e.get("tipo").equals(tipo)).findFirst().orElseThrow(); }
    @Test void siFaltanMuchosNadaSeRetiraHastaUnaSegundaLectura() {
        da.put("Lead", muchos("Lead", 0, 40)); espejo.copiar(lat); da.put("Lead", muchos("Lead", 0, 25)); pasan(721); espejo.copiar(lat);
        assertThat(vivos("Lead")).as("faltan 15 de 40 y siguen vigentes").isEqualTo(40); assertThat(de("Lead")).containsEntry("sospecha", 15).containsEntry("falla", null);
        pasan(3); espejo.copiar(lat); assertThat(vivos("Lead")).as("tres minutos después no es otra lectura").isEqualTo(40);
        pasan(15); espejo.copiar(lat); assertThat(vivos("Lead")).isEqualTo(25); assertThat(de("Lead").get("sospecha")).isNull();
        assertThat(jdbc.queryForList("select que from espejo21_suceso where tipo = 'Lead' order by id", String.class)).containsExactly("SOSPECHA", "BAJAS");
    }
    @Test void siLaSegundaLecturaLosTraeNoPasoNada() {
        da.put("Property", muchos("Listing", 0, 40)); espejo.copiar(lat); da.put("Property", muchos("Listing", 0, 34)); pasan(15); espejo.copiar(lat); da.put("Property", muchos("Listing", 0, 40)); pasan(15); espejo.copiar(lat);
        assertThat(vivos("Property")).isEqualTo(40); assertThat(jdbc.queryForList("select que from espejo21_suceso where tipo = 'Property' order by id", String.class)).containsExactly("SOSPECHA", "DESCARTADA");
        da.put("Property", muchos("Listing", 6, 40)); pasan(15); espejo.copiar(lat); da.put("Property", muchos("Listing", 0, 33)); pasan(15); espejo.copiar(lat); assertThat(vivos("Property")).as("faltan otros: tampoco es la misma baja").isEqualTo(40);
    }
    @Test void lasBajasOficialesSeCreenALaPrimera() {
        da.put("Client", muchos("Client", 0, 40)); espejo.copiar(lat); da.put("Client", muchos("Client", 0, 30)); da.put("removed", muchos("Client", 30, 40)); pasan(721); espejo.copiar(lat);
        assertThat(vivos("Client")).isEqualTo(30); assertThat(pedidos).anyMatch(p -> p.contains("Client/removed?since=2026-12-16T15%3A50%3A00Z"));
    }
    @Test void cadaFechaDiceLoSuyoYSobreviveAlReinicio() {
        da.put("Lead", lista(null, x("Lead", "a"))); espejo.copiar(lat); var completa = de("Lead").get("completa"); pasan(15); espejo.copiar(lat); assertThat(de("Lead").get("completa")).isEqualTo(completa); assertThat(de("Lead").get("parcial")).isEqualTo(reloj.ahora());
        codigo.put("Lead", 403); pasan(15); espejo.copiar(lat); assertThat(de("Lead")).containsEntry("fallasSeguidas", 1).containsEntry("completa", completa); assertThat(de("Lead").get("intento")).isEqualTo(reloj.ahora()); assertThat(de("Lead").get("bien")).isNotEqualTo(reloj.ahora());
        codigo.clear(); pasan(15); espejo.copiar(lat); int van = pedidos.size(); espejo = new Espejo21(lat, jdbc, tx, reloj, cupo); espejo.copiar(lat); assertThat(pedidos).as("reiniciar no repite lecturas").hasSize(van); assertThat(espejo.listo("Lead")).as("lo leído antes sigue valiendo").isTrue(); assertThat(de("Lead").get("completa")).isEqualTo(completa);
    }
    @Test void cadaPeticionSeCuentaYSinCupoNoSeLee() {
        espejo.copiar(lat); assertThat(jdbc.queryForObject("select sum(lecturas) from c21_consumo", Integer.class)).isEqualTo(pedidos.size()); int tope = Integer.parseInt(jdbc.queryForObject("select valor from asignacion_control where clave = 'api_mes'", String.class));
        jdbc.update("update c21_consumo set lecturas = ?", tope * 92 / 100); int van = pedidos.size(); pasan(60); espejo.copiar(lat); assertThat(pedidos.subList(van, pedidos.size())).hasSize(2).allMatch(p -> p.contains("/Property") || p.contains("/Lead"));
        jdbc.update("update c21_consumo set lecturas = ?", tope); van = pedidos.size(); pasan(60); espejo.copiar(lat); assertThat(pedidos).hasSize(van); assertThat(de("Lead").get("falla").toString()).contains("cupo");
    }

    // ---- Lo que se lee, cuándo y cuánto cuesta
    int lecturas(String recurso) { return jdbc.queryForObject("select coalesce(sum(lecturas), 0) from c21_consumo_detalle where recurso = ?", Integer.class, recurso); }
    void van(int porciento, int dia) { a("2026-12-" + (dia < 10 ? "0" : "") + dia + "T10:00"); jdbc.update("delete from c21_consumo"); jdbc.update("insert into c21_consumo values (?, ?)", java.sql.Date.valueOf("2026-12-01"), porciento * 1000); }
    @Test void cadaCosaASuRitmoYLoRecienLeidoSeReutiliza() {
        espejo.copiar(lat); pasan(5); int van = pedidos.size(); espejo.copiar(lat); assertThat(pedidos).as("a los cinco minutos no toca nada").hasSize(van);
        pasan(10); espejo.copiar(lat); assertThat(pedidos.subList(van, pedidos.size())).hasSize(3).noneMatch(p -> p.contains("/Office") || p.contains("/Member")); pasan(15); van = pedidos.size(); espejo.copiar(lat); assertThat(pedidos.subList(van, pedidos.size())).anyMatch(p -> p.contains("/Member")).noneMatch(p -> p.contains("/Office"));
        pasan(24 * 60); van = pedidos.size(); espejo.copiar(lat); assertThat(pedidos.subList(van, pedidos.size())).anyMatch(p -> p.contains("/Office"));
    }
    @Test void elCarrilRapidoYLaVueltaGeneralNoPreguntanDosVeces() {
        espejo.vuelta(); espejo.vuelta(); pasan(15); int van = pedidos.size(); espejo.prospectos(); assertThat(pedidos).hasSize(van + 1); espejo.vuelta(); assertThat(pedidos.subList(van + 1, pedidos.size())).as("la general usa los prospectos recién leídos").noneMatch(p -> p.contains("/Lead")); espejo.prospectos(); assertThat(pedidos.subList(van + 1, pedidos.size())).noneMatch(p -> p.contains("/Lead"));
        pasan(2); van = pedidos.size(); espejo.prospectos(); assertThat(pedidos).as("dos minutos después sí").hasSize(van + 1);
    }
    @Test void dosCopiasDeSalviaNoLeenLoMismo() throws Exception {
        var otro = new Espejo21(new Lat21("http://127.0.0.1:" + s.getAddress().getPort(), "yo", "clave-falsa"), jdbc, tx, reloj, cupo); try (var x = java.util.concurrent.Executors.newFixedThreadPool(2)) { for (var f : x.invokeAll(List.of(() -> { espejo.copiar(lat); return 0; }, () -> { otro.vuelta(); return 0; }))) f.get(); }
        for (String t : List.of("Office", "Member", "Property")) assertThat(pedidos.stream().filter(p -> p.contains("/" + t + "?"))).as(t).hasSize(1);
        jdbc.update("update espejo21_estado set ocupado_hasta = ? where tipo = 'Lead'", java.sql.Timestamp.from(reloj.t.plusSeconds(17 * 60))); pasan(15); int van = pedidos.size(); espejo.prospectos(); assertThat(pedidos).as("otra copia lo tiene").hasSize(van); pasan(3); espejo.prospectos(); assertThat(pedidos).as("si se cayó, se libera solo").hasSize(van + 1);
    }
    @Test void diceCuantosCambiaronYCuantosSiguenIgual() {
        da.put("Property", muchos("Listing", 0, 20)); espejo.copiar(lat); assertThat(de("Property")).containsEntry("recibidos", 20).containsEntry("nuevos", 20).containsEntry("iguales", 0); assertThat(espejo.pendiente()).isTrue(); jdbc.update("update espejo21_estado set aplicada_en = ?", java.sql.Timestamp.from(reloj.t.plusSeconds(1))); assertThat(espejo.pendiente()).isFalse();
        da.put("Property", muchos("Listing", 1, 21).replaceFirst("Persona Ficticia", "Otra")); pasan(15); espejo.copiar(lat); assertThat(de("Property")).containsEntry("recibidos", 20).containsEntry("nuevos", 1).containsEntry("cambiados", 1).containsEntry("iguales", 18).containsEntry("retirados", 1); assertThat(espejo.pendiente()).isTrue();
    }
    @Test void siCaeSeQuedaLoUltimoSeInsisteMenosYSeDiceQueEsViejo() {
        da.put("Property", muchos("Listing", 0, 20)); espejo.copiar(lat); assertThat(espejo.frescura()).noneMatch(Espejo21.Frescura::vieja); codigo.put("Property", 403); pasan(15); espejo.copiar(lat); int van = lecturas("Property"); pasan(5); espejo.copiar(lat); assertThat(lecturas("Property")).as("no insiste cada cinco minutos").isEqualTo(van);
        pasan(10); espejo.copiar(lat); assertThat(lecturas("Property")).isEqualTo(van + 1); pasan(15); espejo.copiar(lat); assertThat(lecturas("Property")).as("la segunda vez espera el doble").isEqualTo(van + 1); assertThat(vivos("Property")).isEqualTo(20); assertThat(espejo.listo("Property")).isFalse();
        pasan(150); assertThat(espejo.frescura().stream().filter(f -> f.tipo().equals("Property"))).allMatch(Espejo21.Frescura::vieja); codigo.clear(); da.put("Property", lista(null)); espejo.copiar(lat); assertThat(vivos("Property")).as("vacío no es una baja").isEqualTo(20);
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(ints = {401, 403, 404, 429, 500, 502, 503, 200}) void ningunaFallaBorraElInventarioYAlVolverSeRecupera(int cual) {
        da.put("Property", muchos("Listing", 0, 20)); espejo.copiar(lat); if (cual == 200) da.put("Property", "{\"value\": [{\"ListingKey\":"); else codigo.put("Property", cual); pasan(15); espejo.copiar(lat);
        assertThat(vivos("Property")).isEqualTo(20); assertThat(de("Property").get("falla")).as("se dice que falló").isNotNull();
        codigo.clear(); da.put("Property", muchos("Listing", 0, 20)); pasan(180); espejo.copiar(lat); assertThat(de("Property").get("falla")).isNull(); assertThat(vivos("Property")).isEqualTo(20);
    }
    @Test void laTelevisionEncendidaNoCongelaLaLecturaTrasUnaFalla() {
        da.put("Lead", muchos("Lead", 0, 20)); espejo.copiar(lat); codigo.put("Lead", 403); pasan(15); espejo.copiar(lat); codigo.clear(); int van = lecturas("Lead");
        for (int i = 0; i < 20; i++) { pasan(1); jdbc.update("update espejo21_estado set intento_en = ? where tipo = 'Lead'", java.sql.Timestamp.from(reloj.t)); pasan(1); espejo.copiar(lat); } assertThat(lecturas("Lead")).as("la pantalla aparta su turno en intento_en").isGreaterThan(van); assertThat(de("Lead")).containsEntry("falla", null);
    }
    @Test void quitarAUnaPersonaDelEquipoPideOtraLectura() {
        da.put("Member", muchos("Member", 0, 20)); espejo.copiar(lat); da.put("Member", muchos("Member", 0, 19)); pasan(721); espejo.copiar(lat); assertThat(vivos("Member")).isEqualTo(20); for (int i = 0; i < 80; i++) { pasan(15); espejo.copiar(lat); } assertThat(vivos("Member")).isEqualTo(19);
    }
    @Test void unaLecturaQueSeCortaNoGuardaLaMitad() { da.put("Client", lista("/api/v1/external/Client?cursor=b", x("Client", "a"))); da.put("Client2", "<html>"); espejo.copiar(lat); assertThat(vivos("Client")).isZero(); assertThat(de("Client").get("completa")).isNull(); assertThat(espejo.listo("Client")).isFalse(); }

    // ---- El cupo
    @Test void cadaRecursoSeCuentaAparteYLaCredencialNoSuma() {
        codigo.put("Lead", 403); espejo.copiar(lat); var u = cupo.uso(); assertThat(u.van()).isEqualTo(5); assertThat(lecturas("PASE")).isEqualTo(1); assertThat(cupo.recursos()).anySatisfy(r -> { assertThat(r.recurso()).isEqualTo("Lead"); assertThat(r.fallidas()).isEqualTo(1); assertThat(r.reintentos()).isZero(); }).anySatisfy(r -> { assertThat(r.recurso()).isEqualTo("Office"); assertThat(r.fallidas()).isZero(); });
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> { lat.leer("/api/v1/external/Office?top=1"); throw new IllegalStateException(); })).isInstanceOf(IllegalStateException.class); assertThat(cupo.uso().van()).as("lo gastado se cuenta aunque se deshaga lo demás").isEqualTo(6);
    }
    @Test void siPideEsperarNadieInsisteNiTrasReiniciar() {
        codigo.put("Office", 429); espera = "120"; espejo.copiar(lat); assertThat(pedidos).as("después del 429 no sale ninguna otra").hasSize(1); espejo = new Espejo21(lat, jdbc, tx, reloj, cupo); espejo.copiar(lat); assertThat(pedidos).hasSize(1); assertThat(cupo.uso().pausa()).isNotNull();
        codigo.clear(); espera = null; pasan(16); espejo.copiar(lat); assertThat(pedidos.size()).isGreaterThan(1); assertThat(cupo.uso().pausa()).isNull();
    }
    @Test void cuandoEl21OnlineDiceQueSeAcaboElMesSeDetieneSeisHoras() { codigo.put("Office", 429); cuerpo = "{\"error\":{\"code\":\"quota_exceeded\"}}"; espejo.copiar(lat); assertThat(pedidos).hasSize(1); assertThat(de("Office").get("falla").toString()).contains("cupo del mes"); assertThat(cupo.uso().pausa()).isEqualTo(reloj.t.plusSeconds(6 * 3600)); }
    @Test void alApretarSeCuidanProspectosYPropiedades() {
        for (var n : Cupo21.Nivel.values()) if (n != Cupo21.Nivel.SUSPENDIDO) { assertThat(cada(n, "Lead")).as(n.name()).isLessThanOrEqualTo(cada(n, "Client")); assertThat(cada(n, "Property")).isLessThanOrEqualTo(cada(n, "Client")); }
        van(20, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.NORMAL); van(65, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.REVISAR); van(78, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.REDUCIR); van(87, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.PRIORIZAR); van(92, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.RESERVA); van(96, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.ESENCIAL); van(100, 16); assertThat(cupo.uso().nivel()).isEqualTo(Cupo21.Nivel.SUSPENDIDO);
    }
    long cada(Cupo21.Nivel n, String tipo) { return org.springframework.test.util.ReflectionTestUtils.<java.time.Duration>invokeMethod(espejo, "cada", tipo, n).toMinutes(); }
    @Test void cuentaCuantoFaltaDelMesYElMesNuevoEmpiezaEnCero() {
        a("2026-12-30T10:00"); jdbc.update("insert into c21_consumo select d, 2700 from generate_series(date '2026-12-01', date '2026-12-29', interval '1 day') d"); assertThat(cupo.uso()).satisfies(u -> { assertThat(u.porciento()).isEqualTo(78); assertThat(u.alCierre()).isEqualTo(83_700); assertThat(u.nivel()).as("el día 30 alcanza de sobra").isEqualTo(Cupo21.Nivel.REVISAR); });
        a("2026-12-05T10:00"); jdbc.update("delete from c21_consumo"); jdbc.update("insert into c21_consumo select d, 8000 from generate_series(date '2026-12-01', date '2026-12-04', interval '1 day') d"); assertThat(cupo.uso().nivel()).as("32 % el día 5 no alcanza").isEqualTo(Cupo21.Nivel.REDUCIR);
        a("2027-02-01T08:00"); jdbc.update("insert into c21_consumo values ('2027-01-31', 1000)"); assertThat(cupo.uso()).satisfies(u -> { assertThat(u.van()).isZero(); assertThat(u.alCierre()).as("febrero tiene 28 días").isEqualTo(28_000); assertThat(u.nivel()).isEqualTo(Cupo21.Nivel.NORMAL); });
    }
    @Test void elMinutoNoSePasaAunqueLoPidanVariosALaVez() throws Exception {
        var m = Cupo21.class.getDeclaredMethod("reserva", String.class, boolean.class); m.setAccessible(true); List<Long> r = new ArrayList<>(); try (var x = java.util.concurrent.Executors.newFixedThreadPool(8)) { for (var f : x.invokeAll(Collections.nCopies(75, (java.util.concurrent.Callable<Long>) () -> (Long) m.invoke(cupo, "Lead", false)))) r.add(f.get()); }
        assertThat(r.stream().filter(n -> n == 0)).hasSize(60); assertThat(r.stream().filter(n -> n > 0)).as("las demás esperan al minuto siguiente").hasSize(15).allMatch(n -> n <= 60_000); assertThat(cupo.uso().van()).isEqualTo(60); pasan(1); assertThat((Long) m.invoke(cupo, "Lead", false)).isZero();
    }
}
