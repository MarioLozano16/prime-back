package com.jlprime.api.asistente;

import static org.assertj.core.api.Assertions.*;

import com.jlprime.api.reparto.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.*;

/** Lo que se decide sin base ni IA: búsqueda, permisos, formato y lo que se entiende de una frase. Datos inventados. */
class ReglasAsistenteTest {
    static final Reloj RELOJ = new Reloj() { @Override public Instant ahora() { return LocalDateTime.parse("2026-12-16T10:00").atZone(Horario.ZONA).toInstant(); } };
    final ObjectMapper json = new ObjectMapper(); final Caja caja = new Caja(null, RELOJ, null, null); final Memoria memoria = new Memoria();
    static final Set<String> ASESOR = Set.of("inventario.publicadas", "inventario.exclusivas", "inventario.opciones", "inventario.precios", "inventario.fotos", "inventario.enlaces", "asesores.directorio", "asesores.captadores", "asesores.guardias", "clientes.propios", "clientes.prospectos_propios", "clientes.citas_propias", "ia.textos", "ia.comparaciones", "ia.contenido");
    Caja.Contexto x(Set<String> puede) { return new Caja.Contexto("s:1", "Persona", 1L, puede, new OrigenEjemplo(RELOJ), memoria, 5, Set.of()); }
    static Set<String> con(String... mas) { var r = new HashSet<>(ASESOR); r.addAll(List.of(mas)); return r; }
    static Set<String> sin(String... no) { var r = new HashSet<>(ASESOR); r.removeAll(List.of(no)); return r; }
    String usa(Set<String> puede, String h, Object... a) { return caja.usar(h, json.valueToTree(Caja.mapa(a)), x(puede)).texto(); }
    /** Lo que se contesta sin IA a una frase. */
    String dice(Set<String> puede, String t) {
        var o = Interprete.leer(t, memoria); if (o == null) { var f = Interprete.busqueda(t, memoria); assertThat(f).as(t).isNotNull(); return caja.buscar(f, x(puede)).texto(); }
        return switch (o.que()) { case "MAS" -> caja.mas(x(puede)); case "DICE" -> (String) o.dato().get("texto"); case "SALUDO", "REINICIAR" -> o.que(); default -> caja.usar(o.que(), json.valueToTree(o.dato()), x(puede)).texto(); };
    }

    @Test void buscaPorPresupuestoZonaYCaracteristicas() {
        String r = dice(ASESOR, "busco casa en venta en Burgos de hasta 4 millones con alberca"); assertThat(r).contains("900101", "$3,800,000 MXN", "https://ejemplo.invalid/propiedades/900101").doesNotContain("900102", "900106", "900108");
        assertThat(dice(ASESOR, "departamento en renta en Cuernavaca de hasta 15 mil")).contains("900104").doesNotContain("900107");
    }
    @Test void laClaveEsExactaYNuncaUnaParecida() {
        assertThat(dice(ASESOR, "dame el enlace de la 900101")).contains("https://ejemplo.invalid/propiedades/900101"); assertThat(dice(ASESOR, "900101")).contains("Clave 900101");
        assertThatThrownBy(() -> dice(ASESOR, "dame el enlace de la 900109")).hasMessageContaining("No encontré ninguna propiedad con la clave 900109");
        assertThatThrownBy(() -> dice(ASESOR, "dame el enlace de la 90010")).hasMessageContaining("No encontré");
    }
    @Test void sinEnlaceLoDiceYNoInventaUno() { assertThat(dice(ASESOR, "enlace de la 900105")).isEqualTo("La propiedad 900105 no tiene enlace público registrado."); }
    @Test void laRetiradaNoSeOfreceYSoloLaVeQuienPuede() {
        assertThatThrownBy(() -> dice(ASESOR, "900106")).hasMessage("La propiedad 900106 ya no está disponible."); assertThat(dice(con("inventario.retiradas"), "900106")).contains("apartada o en pausa");
        assertThatThrownBy(() -> dice(ASESOR, "900108")).hasMessageContaining("No tienes permiso"); assertThat(dice(con("inventario.no_publicadas"), "900108")).contains("sin publicar");
        assertThatThrownBy(() -> usa(con("inventario.retiradas"), "preparar_ficha_comercial", "clave", "900106")).hasMessageContaining("no conviene ofrecerla");
    }
    @Test void loQueLaFichaNoDiceQuedaPorConfirmar() {
        assertThat(dice(ASESOR, "casa en venta en Sumiya con alberca")).contains("900103", "Por confirmar: alberca"); assertThat(dice(ASESOR, "900103")).contains("Alberca: no especificada"); assertThat(dice(ASESOR, "900102")).contains("Alberca: no\n");
    }
    @Test void sinCoincidenciasSenalaLasAlternativas() {
        String r = dice(ASESOR, "casa en venta en Burgos de hasta 3500000 con alberca"); assertThat(r).contains("No hay ninguna que cumpla todo", "Lo que lo impide: sin el presupuesto habría 1", "de tu presupuesto: si puedes subir un poco").doesNotContain("$3,800,000");
        assertThat(dice(ASESOR, "casa en venta en Burgos de hasta 6 millones con alberca y 5 recámaras")).contains("sin las recámaras habría", "Alternativas", "900101");
        assertThat(dice(ASESOR, "bodega en venta en Huitzilac de hasta 500000")).contains("Tampoco encontré alternativas");
    }
    @Test void lasAlternativasVanDeLaMasParecidaNoDeLaMasBarata() {
        List<Origen.Casa> hay = List.of(suelta(1, "Centro, Ayala", 1_000_000), suelta(2, "Centro, Jiutepec", 3_900_000), suelta(3, "Lomas, Temixco", 2_000_000), suelta(4, "Lomas, Temixco", 3_800_000), suelta(5, "Burgos, Temixco", 4_300_000), suelta(6, "Burgos, Temixco", 9_000_000));
        var f = new Buscador.Filtros(); f.operacion = "VENTA"; f.zona = "Burgos"; f.max = new java.math.BigDecimal(4_000_000); var r = Buscador.buscar(hay, f);
        assertThat(r.exactas()).isEmpty(); assertThat(r.alternativas()).extracting(h -> h.casa().p().id).containsExactly(5L, 4L, 3L, 2L, 1L);
    }
    private static Origen.Casa suelta(long id, String zona, long precio) { var p = new com.jlprime.api.modelo.Propiedad(); p.id = id; p.clave = "8" + id; p.tipo = "Casa"; p.operacion = "VENTA"; p.estado = "ACTIVA"; p.zona = zona; p.precio = java.math.BigDecimal.valueOf(precio); return new Origen.Casa(p, null, null, null, null, null, null, null, null); }
    @Test void laSegundaElMasYLosCambiosDeFiltro() {
        assertThat(dice(ASESOR, "casas en venta")).contains("1. ", "2. "); String segunda = memoria.aLaVista().get(1); assertThat(dice(ASESOR, "la segunda")).contains("Clave " + segunda); assertThat(memoria.seleccion).isEqualTo(segunda);
        assertThat(dice(ASESOR, "y quién la captó?")).contains("La " + segunda + " la captó"); assertThat(dice(ASESOR, "la quinta")).contains("Solo te mostré");
        dice(ASESOR, "casa en venta en Burgos de hasta 4 millones"); assertThat(memoria.filtros.max).isEqualByComparingTo("4000000"); dice(ASESOR, "mejor de hasta 5 millones"); assertThat(memoria.filtros.max).isEqualByComparingTo("5000000"); assertThat(memoria.filtros.zona).isEqualTo("Burgos");
        dice(ASESOR, "ahora en renta"); assertThat(memoria.filtros.operacion).isEqualTo("RENTA"); assertThat(memoria.filtros.max).as("el presupuesto de compra no sirve para rentar").isNull(); assertThat(memoria.aLaVista()).containsExactly("900107");
        dice(ASESOR, "mejor en Cuernavaca"); assertThat(memoria.filtros.zona).isEqualTo("Cuernavaca");
    }
    @Test void paginaDeCincoEnCinco() {
        memoria.mostrar(List.of("900101", "900102", "900103", "900104", "900105", "900107"), 5); assertThat(dice(ASESOR, "más")).contains("900107", "*1. "); assertThat(memoria.aLaVista()).containsExactly("900107"); assertThat(dice(ASESOR, "más")).contains("Ya te mostré todas");
    }
    @Test void compara() { assertThat(dice(ASESOR, "compara la 900101 y la 900102")).contains("Comparación", "cuesta $400,000 MXN menos"); dice(ASESOR, "casas en venta"); assertThat(dice(ASESOR, "compara la primera y la segunda")).contains("*1. ", "*2. "); }
    @Test void elCaptadorSoloSiConstaYSiPuede() {
        assertThat(dice(ASESOR, "quién captó la 900101")).contains("Ana Ejemplo").doesNotContain("5500000001"); assertThat(dice(con("asesores.telefono"), "quién captó la 900101")).contains("5500000001");
        assertThat(dice(ASESOR, "quién captó la 900105")).contains("No consta"); assertThatThrownBy(() -> dice(sin("asesores.captadores"), "quién captó la 900101")).isInstanceOf(Caja.SinPermiso.class); assertThat(dice(sin("asesores.captadores"), "900101")).doesNotContain("Ana Ejemplo");
    }
    @Test void sinPermisoDePreciosNoSalenEnNingunLado() {
        var p = sin("inventario.precios"); assertThat(dice(p, "casa en venta en Burgos de hasta 4 millones")).contains("900101", "900102", "No tienes permiso para ver precios").doesNotContain("$"); assertThat(dice(p, "900101")).doesNotContain("3,800,000");
        assertThat(json.writeValueAsString(caja.usar("obtener_propiedad", json.valueToTree(Map.of("clave", "900101")), x(p)).datos())).doesNotContain("3,800,000", "3800000"); assertThatThrownBy(() -> usa(p, "consultar_cambios_de_precio")).isInstanceOf(Caja.SinPermiso.class);
    }
    @Test void laFichaParaClienteNoLlevaNadaInterno() {
        String f = usa(con("inventario.direccion", "inventario.captacion", "asesores.telefono"), "preparar_ficha_comercial", "clave", "900101"); assertThat(f).contains("Casa en venta en Burgos", "$3,800,000", "CENTURY 21 JL Prime").doesNotContain("Ana Ejemplo", "Calle Ejemplo", "Exclusiva", "5500000001", "Captó");
        assertThat(Formato.limpia("Casa amplia. Comparto comisión 50%. Llamar al propietario 777 123 4567. Con jardín.")).isEqualTo("Casa amplia. Con jardín.");
    }
    @Test void clientesSoloLosSuyosSalvoPermiso() {
        assertThat(usa(ASESOR, "consultar_mis_prospectos", "de", "PROPIOS")).contains("Cliente Ejemplo Uno").doesNotContain("Cliente Ejemplo Dos"); assertThatThrownBy(() -> usa(ASESOR, "consultar_mis_prospectos", "de", "TODOS")).isInstanceOf(Caja.SinPermiso.class);
        assertThat(usa(ASESOR, "consultar_mis_prospectos", "de", "PROPIOS", "nombre", "Ejemplo Dos")).contains("No encontré ese prospecto entre los tuyos"); assertThat(usa(con("clientes.oficina"), "consultar_mis_prospectos", "de", "TODOS")).contains("Cliente Ejemplo Dos");
        assertThatThrownBy(() -> usa(ASESOR, "consultar_mis_citas", "de", "TODAS")).isInstanceOf(Caja.SinPermiso.class);
        assertThatThrownBy(() -> caja.usar("consultar_mis_citas", json.valueToTree(Map.of("de", "PROPIAS")), new Caja.Contexto("s:1", "P", null, ASESOR, new OrigenEjemplo(RELOJ), memoria, 5, Set.of()))).hasMessageContaining("no está ligado a un asesor");
    }
    @Test void cadaHerramientaExigeSuPermiso() {
        for (var h : Caja.TODAS) { assertThat(h.permisos()).allMatch(Permisos.TODOS::containsKey); if (!h.permisos().isEmpty()) assertThatThrownBy(() -> caja.usar(h.nombre(), json.createObjectNode(), x(Set.of()))).as(h.nombre()).isInstanceOf(Caja.SinPermiso.class); }
        assertThat(Caja.suyas(x(Set.of()))).extracting(Caja.Herramienta::nombre).containsExactly("consultar_ayuda"); assertThat(Caja.TODAS).hasSize(37);
    }
    @Test void negarGanaSiempre() {
        assertThat(Permisos.efectivos(List.of("inventario.precios", "ia.textos"), Map.of("inventario.precios", false, "clientes.oficina", true))).containsExactlyInAnyOrder("ia.textos", "clientes.oficina");
        assertThat(Permisos.efectivos(List.of("*"), Map.of("inventario.comisiones", false))).hasSize(Permisos.TODOS.size() - 1); assertThat(Permisos.efectivos(List.of(), Map.of("algo.raro", true))).isEmpty();
    }
    @Test void loPropioNoAbreLoDeLosDemas() {
        Set<String> propio = Set.of("inventario.publicadas", "inventario.exclusivas", "inventario.opciones", "asesores.guardias_propias", "asesores.captaciones_propias", "clientes.prospectos_propios"); assertThat(dice(propio, "¿cuándo me toca guardia?")).contains("Tus guardias", "9:00"); assertThat(dice(propio, "mis captaciones")).contains("900101", "900106").doesNotContain("900102");
        for (String t : List.of("quién está de guardia", "quién captó la 900101", "quién no ha contestado", "qué requiere mi atención hoy")) assertThatThrownBy(() -> dice(propio, t)).as(t).isInstanceOf(Caja.SinPermiso.class);
        assertThatThrownBy(() -> caja.usar("consultar_mis_guardias", json.createObjectNode(), new Caja.Contexto("s:1", "P", null, propio, new OrigenEjemplo(RELOJ), memoria, 5, Set.of()))).hasMessageContaining("no está ligado a un asesor");
    }
    @Test void soloSaleUnaGiVerificada() {
        var p = con("inventario.claves"); assertThat(dice(p, "dame la clave GI de la 900101")).contains("GI-9000001", "https://wa.me/525500000000?text=Hola%2C%20me%20interesa%20la%20propiedad%20GI-9000001"); assertThat(dice(p, "enlace de whatsapp de la 900102")).contains("no tiene una clave GI verificada").doesNotContain("wa.me");
        assertThat(dice(ASESOR, "GI-9000001")).contains("Clave 900101"); assertThatThrownBy(() -> dice(ASESOR, "GI-9000002")).hasMessageContaining("entre las GI verificadas"); assertThat(dice(ASESOR, "https://ejemplo.invalid/propiedades/900101")).contains("Clave 900101");
        assertThat(Asistente.falla("Usa la GI-1234567", "clave 900101", false, "x")).contains("clave GI");
    }
    @Test void loAmbiguoSobreUnaFichaSoloSeAclara() {
        for (String t : List.of("acepto", "No disponible", "sí acepto")) assertThat(dice(ASESOR, t)).as(t).contains("botones de esa ficha", "no se registró nada"); assertThat(dice(ASESOR, "no puedo atender este prospecto")).contains("nombre del cliente");
        assertThat(Interprete.leer("Necesito salir a comer", memoria)).isEqualTo(new Interprete.Orden("registrar_solicitud", Caja.mapa("tipo", "SALIDA", "detalle", "Necesito salir a comer"))); assertThat(Interprete.leer("Estaré ausente durante una hora", memoria).dato()).containsEntry("tipo", "AUSENCIA"); assertThat(Interprete.leer("cancela la solicitud 12", memoria).dato()).containsEntry("numero", 12L);
        assertThatThrownBy(() -> usa(con("acciones.solicitudes"), "registrar_solicitud", "tipo", "TAREA", "detalle", "Llamar")).hasMessageContaining("simulador");
    }
    @Test void leeDocumentosDeTexto() throws Exception {
        var b = new java.io.ByteArrayOutputStream(); try (var z = new java.util.zip.ZipOutputStream(b)) { z.putNextEntry(new java.util.zip.ZipEntry("word/document.xml")); z.write("<w:document xmlns:w=\"x\"><w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>Citas</w:t></w:r></w:p><w:p><w:r><w:t>Se confirman un día antes.</w:t></w:r></w:p></w:document>".getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        assertThat(Conocimiento.leer("Manual.docx", b.toByteArray())).isEqualTo("# Citas\nSe confirman un día antes."); assertThat(Conocimiento.leer("a.md", "# A\r\nhola".getBytes())).isEqualTo("# A\nhola");
        try (var pdf = new org.apache.pdfbox.pdmodel.PDDocument(); var s = new java.io.ByteArrayOutputStream()) {
            var hoja = new org.apache.pdfbox.pdmodel.PDPage(); pdf.addPage(hoja); try (var c = new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf, hoja)) { c.beginText(); c.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12); c.showText("Manual corto"); c.endText(); } pdf.save(s); assertThat(Conocimiento.leer("m.pdf", s.toByteArray())).isEqualTo("Manual corto");
        }
        var g = new java.io.ByteArrayOutputStream(); try (var z = new java.util.zip.ZipOutputStream(g)) { z.putNextEntry(new java.util.zip.ZipEntry("word/document.xml")); z.write(("<w:document xmlns:w=\"x\"><w:p><w:t>" + "a".repeat(2_000_000) + "</w:t></w:p></w:document>").getBytes()); } assertThatThrownBy(() -> Conocimiento.leer("g.docx", g.toByteArray())).hasMessageContaining("demasiado texto");
        for (String n : List.of("a.exe", "a.pdf", "a.docx", "a.txt")) assertThatThrownBy(() -> Conocimiento.leer(n, n.equals("a.txt") ? new byte[0] : "no es".getBytes())).as(n).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void noMandaNadaATerceros() { for (String t : List.of("mándale esto a mi cliente", "envía la ficha de la 900101 al cliente", "escríbele que ya está lista", "manda esto al 7771234567")) assertThat(dice(ASESOR, t)).as(t).startsWith("No puedo enviar mensajes a otras personas"); assertThat(Interprete.leer("mándame el enlace de la 900101", memoria).que()).isEqualTo("obtener_enlace_publico"); }
    @Test void loQueNoEsClaroSeDejaALaIa() { for (String t : List.of("redacta un mensaje para la 900101", "¿cómo se calcula el ISR?", "la primera cita de hoy", "explícame qué es un fideicomiso")) assertThat(Interprete.leer(t, memoria)).as(t).isNull(); }
    @Test void elTelefonoSeComparaCompleto() {
        for (String t : List.of("7771110001", "527771110001", "5217771110001", "+52 777 111 0001")) assertThat(Accesos.e164(t)).isEqualTo("+527771110001"); assertThat(Accesos.e164("13055550100")).isEqualTo("+13055550100"); assertThat(Accesos.e164("1110001")).isNull();
    }
    @Test void unaRespuestaConDatosAjenosNoPasa() {
        String sabe = "clave 900101 $3,800,000 MXN https://ejemplo.invalid/propiedades/900101"; assertThat(Asistente.falla("La 900101 cuesta $3,800,000: https://ejemplo.invalid/propiedades/900101", sabe, true, "dame datos")).isNull();
        assertThat(Asistente.falla("Aquí: https://ejemplo.invalid/propiedades/900999", sabe, true, "x")).contains("enlace"); assertThat(Asistente.falla("Cuesta $3,900,000", sabe, true, "x")).contains("cantidad"); assertThat(Asistente.falla("Mira la clave 900555", sabe, false, "x")).contains("clave"); assertThat(Asistente.falla("El enganche del 20 % son $760,000", sabe, true, "calcula el enganche")).isNull();
    }
    /** El asistente no puede tocar la operación: ni por SQL ni llamando a quien reparte, manda o avisa. */
    @Test void elCodigoEstaAisladoDeLaOperacion() throws Exception {
        Pattern escribe = Pattern.compile("(?i)\\b(insert into|delete from|(?<!for )update)\\s+([a-z0-9_]+)"); int n = 0;
        try (var fs = Files.walk(Path.of("src/main/java/com/jlprime/api/asistente"))) { for (Path f : fs.filter(p -> p.toString().endsWith(".java")).toList()) { n++;
            String s = Files.readString(f); for (Matcher m = escribe.matcher(s); m.find(); ) if (!m.group(2).equals("set") && !m.group(2).equals("skip")) assertThat(m.group(2)).as(f + ": " + m.group()).startsWith("asistente_");
            assertThat(s).as(f.toString()).doesNotContain("Motor", "Buzon", "Recepcion", "Destino21", "Lat21", "Zernio", "alCliente", "alAsesor", "Repos.Leads", "Repos.Clientes", "Repos.Salidas", ".alerta(", ".aviso(", ".save(", "Coordinador bot"); } }
        assertThat(n).isGreaterThan(12); String w = Files.readString(Path.of("src/main/java/com/jlprime/api/canal/Webhook.java")); assertThat(w.indexOf("interno.esSuyo")).isPositive().isLessThan(w.indexOf("\"MENSAJE\""));
    }

    // ---- Lo que no se mezcla ni se ofrece
    private static Origen.Casa ficha(long id, String tipo, String op, String zona, long precio, String moneda, String estado, Integer rec, Integer cajones, String texto) { Origen.Casa c = suelta(id, zona, precio); var p = c.p(); p.tipo = tipo; p.operacion = op; p.moneda = moneda; p.estado = estado; p.recamaras = rec; p.descripcion = texto; p.titulo = tipo + " en " + zona; return new Origen.Casa(p, null, null, null, cajones, null, null, null, null); }
    Caja.Contexto con(Set<String> puede, List<Origen.Casa> hay) { Origen ej = new OrigenEjemplo(RELOJ); return new Caja.Contexto("s:1", "Persona", 1L, puede, (Origen) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Origen.class}, (p, m, a) -> m.getName().equals("casas") ? hay : m.invoke(ej, a)), memoria, 5, Set.of()); }
    @Test void losPesosNoSeComparanConDolares() {
        var hay = List.of(ficha(1, "Casa", "VENTA", "Burgos, Temixco", 3_000_000, "MXN", "ACTIVA", 3, 2, ""), ficha(2, "Casa", "VENTA", "Burgos, Temixco", 250_000, "USD", "ACTIVA", 3, 2, ""), ficha(3, "Casa", "VENTA", "Burgos, Temixco", 3_100_000, "USD", "ACTIVA", 3, 2, ""));
        var f = new Buscador.Filtros(); f.operacion = "VENTA"; f.max = new java.math.BigDecimal(4_000_000); var r = Buscador.buscar(hay, f); assertThat(r.exactas()).extracting(h -> h.casa().p().id).containsExactly(1L); assertThat(r.alternativas()).isEmpty();
        assertThat(caja.usar("buscar_propiedades_similares", json.valueToTree(Map.of("clave", "81")), con(ASESOR, hay)).texto()).contains("No encontré otra parecida").doesNotContain("Clave 83");
    }
    @Test void aDireccionTampocoSeLeProponenRetiradas() {
        var hay = List.of(ficha(1, "Casa", "VENTA", "Burgos, Temixco", 3_000_000, "MXN", "ACTIVA", 3, 2, ""), ficha(2, "Casa", "VENTA", "Burgos, Temixco", 3_100_000, "MXN", "PENDIENTE", 3, 2, ""), ficha(3, "Casa", "VENTA", "Burgos, Temixco", 2_900_000, "MXN", "BORRADOR", 3, 2, ""), ficha(4, "Bodega", "RENTA", "Centro, Ayala", 20_000, "MXN", "CERRADA", null, null, ""));
        var todo = con("inventario.retiradas", "inventario.no_publicadas"); assertThat(caja.usar("buscar_propiedades_similares", json.valueToTree(Map.of("clave", "81")), con(todo, hay)).texto()).contains("No encontré otra parecida");
        var solo = List.of(hay.get(3)); assertThat(caja.usar("buscar_propiedades", json.valueToTree(Map.of("tipo", "bodega", "operacion", "RENTA")), con(todo, solo)).texto()).doesNotContain("84");
    }
    @Test void laVentaYLaRentaNoVanEnLaMismaLista() { String r = dice(ASESOR, "casas en Burgos"); assertThat(r).contains("900101", "También hay 1 en renta").doesNotContain("900107"); }
    @Test void unaPlantaAltaNoEsUnaSolaPlanta() {
        String t = "Casa con una planta alta amplia y roof garden."; assertThat(Buscador.rasgo(ficha(1, "Casa", "VENTA", "Burgos, Temixco", 3_000_000, "MXN", "ACTIVA", 3, 2, t), "un nivel")).isEqualTo(Buscador.Dato.NO);
        assertThat(Buscador.rasgo(ficha(1, "Casa", "VENTA", "Burgos, Temixco", 3_000_000, "MXN", "ACTIVA", 3, 2, "Casa de una planta."), "un nivel")).isEqualTo(Buscador.Dato.SI); assertThat(Buscador.rasgo(ficha(1, "Casa", "VENTA", "Burgos, Temixco", 3_000_000, "MXN", "ACTIVA", 3, 2, ""), "un nivel")).isEqualTo(Buscador.Dato.SIN_DATO);
    }
}
