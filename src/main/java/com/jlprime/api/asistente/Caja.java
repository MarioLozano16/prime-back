package com.jlprime.api.asistente;

import static com.jlprime.api.bot.Herramientas.*;

import com.jlprime.api.asistente.Buscador.*;
import com.jlprime.api.asistente.Origen.*;
import com.jlprime.api.bot.Lectura;
import com.jlprime.api.reparto.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Las herramientas del asistente interno. Cada una revisa el permiso y solo devuelve lo que esa persona puede ver. Todas son consultas, salvo registrar o cancelar una solicitud propia. No hay ninguna que mande, asigne o modifique. */
@Component
public class Caja {
    /** La persona, sus permisos de este momento y lo que recuerda. */
    public record Contexto(String quien, String nombre, Long asesorId, Set<String> puede, Origen origen, Memoria memoria, int porMensaje, Set<String> apagadas) { }
    /** datos: lo que lee la IA. texto: el mismo resultado ya redactado, para contestar sin gastar IA. */
    public record Resultado(Object datos, String texto) { }
    public static class SinPermiso extends RuntimeException { SinPermiso(String que) { super("No tienes permiso para consultar " + que + ". Pídelo a Dirección si lo necesitas."); } }
    public record Herramienta(String nombre, String que, List<String> permisos, Object[] campos) {
        /** Basta uno. */
        boolean para(Set<String> puede) { return permisos.isEmpty() || permisos.stream().anyMatch(puede::contains); }
    }
    private static Herramienta h(String nombre, String que, List<String> permisos, Object... campos) { return new Herramienta(nombre, que, permisos, campos); }
    private static final Map<String, Object> CLAVE = exige("Clave o número de la propiedad"), SOLO = Map.of("type", "boolean", "description", "true si basta con mostrar el resultado tal cual; false si vas a usarlo para escribir otra cosa");
    private static final List<String> VE = List.of("inventario.publicadas", "inventario.no_publicadas", "inventario.retiradas"), TEXTOS = List.of("ia.textos", "ia.contenido"), DIRIGE = List.of("reportes.direccion", "reportes.oficina");
    public static final List<Herramienta> TODAS = List.of(
        h("buscar_propiedades", "Busca en el inventario. Manda la búsqueda completa cada vez, con lo que ya se había pedido y lo nuevo.", VE, "operacion", Map.of("type", List.of("string", "null"), "description", "VENTA o RENTA"), "tipo", texto("Casa, departamento, terreno, local…"), "zona", texto("Colonia, fraccionamiento o municipio"), "precio_minimo", numero("Pesos"), "precio_maximo", numero("Pesos: 4 millones = 4000000"), "moneda", texto("USD solo si habló de dólares; null son pesos"), "tope_flexible", Map.of("type", "boolean", "description", "true solo si dijo que el presupuesto es aproximado o puede subir"),
            "recamaras", numero("Mínimo"), "banos", numero("Mínimo"), "estacionamientos", numero("Mínimo"), "construccion_m2", numero("Mínimo"), "terreno_m2", numero("Mínimo"), "exclusiva", Map.of("type", List.of("boolean", "null"), "description", "null si no importa"), "caracteristicas", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Indispensables: alberca, jardín, un nivel, amueblada, mascotas…"), "preferencias", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Lo que le gustaría, pero no es indispensable"), "acepta_cercanas", Map.of("type", "boolean", "description", "true si pidió «cerca de» esa zona"),
            "texto", texto("Nombre, calle o frase que debe aparecer en la ficha"), "orden", texto("PRECIO_MENOR, PRECIO_MAYOR o RECIENTES"), "solo_mostrar", SOLO),
        h("obtener_propiedad", "Datos de una propiedad por su clave exacta.", VE, "clave", CLAVE, "solo_mostrar", SOLO),
        h("obtener_enlace_publico", "El enlace público de una propiedad.", List.of("inventario.enlaces"), "clave", CLAVE, "solo_mostrar", SOLO),
        h("obtener_fotografias", "Enlaces a sus fotografías.", List.of("inventario.fotos"), "clave", CLAVE, "solo_mostrar", SOLO),
        h("comparar_propiedades", "Compara de 2 a 5 propiedades.", List.of("ia.comparaciones"), "claves", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Claves"), "solo_mostrar", SOLO),
        h("buscar_propiedades_similares", "Otras parecidas en tipo, operación y precio.", VE, "clave", CLAVE, "mas_economicas", Map.of("type", "boolean", "description", "true si las quiere más baratas que esa"), "solo_mostrar", SOLO),
        h("consultar_captador", "Qué asesor captó una propiedad.", List.of("asesores.captadores"), "clave", CLAVE, "solo_mostrar", SOLO),
        h("consultar_asesor", "Busca a alguien en el directorio.", List.of("asesores.directorio"), "nombre", texto("Nombre, o null para todos"), "solo_mostrar", SOLO),
        h("consultar_guardias", "Quién está de guardia.", List.of("asesores.guardias"), "desde", texto("AAAA-MM-DD; null es hoy"), "hasta", texto("AAAA-MM-DD; null es el mismo día"), "solo_mostrar", SOLO),
        h("consultar_mis_guardias", "Las guardias de esta persona.", List.of("asesores.guardias_propias", "asesores.guardias"), "dias", numero("Días hacia adelante; null son 31"), "solo_mostrar", SOLO),
        h("consultar_mis_captaciones", "Las propiedades que captó esta persona.", List.of("asesores.captaciones_propias", "asesores.captadores"), "solo_mostrar", SOLO),
        h("consultar_clave_verificada", "La clave GI verificada, el enlace oficial y el enlace de WhatsApp para anunciar una propiedad.", List.of("inventario.claves"), "clave", CLAVE, "solo_mostrar", SOLO),
        h("consultar_pendientes", "A quién no consta que se le haya contestado y qué prospectos llevan días sin cambios. También los que no tienen asesor.", List.of("clientes.prospectos_propios", "clientes.propios", "clientes.oficina"), "de", una("PROPIOS si dice «mis» o «míos», TODOS si nombra a la oficina o al equipo, GENERAL si no dice de quién, SIN_ASESOR si pregunta por los que no tienen responsable", "PROPIOS", "TODOS", "GENERAL", "SIN_ASESOR"), "solo_mostrar", SOLO),
        h("consultar_coincidencias", "Qué clientes podrían querer una propiedad, qué propiedades le sirven a un cliente o, sin clave ni nombre, qué propiedades nuevas le sirven a alguien.", List.of("clientes.prospectos_propios", "clientes.propios", "clientes.oficina"), "de", una("PROPIOS, o TODOS si pide los de la oficina", "PROPIOS", "TODOS"), "clave", texto("Clave de la propiedad"), "nombre", texto("Nombre del cliente"), "solo_mostrar", SOLO),
        h("consultar_atencion_hoy", "Lo que requiere atención ahora, por prioridad: clientes que esperan o podrían perderse, prospectos sin asesor, huecos de guardia, reparto, conexiones y solicitudes.", DIRIGE, "sobre", una("CLIENTES si solo pregunta qué clientes urgen o podrían perderse; GUARDIAS si solo pregunta por problemas de guardia", "TODO", "CLIENTES", "GUARDIAS"), "solo_mostrar", SOLO),
        h("consultar_resumen_oficina", "Resumen de un periodo contra el anterior: prospectos, canales, quién recibió más, propiedades más pedidas, reparto y visitas.", DIRIGE, "periodo", una("Periodo; RANGO usa las fechas", "HOY", "AYER", "SEMANA", "MES", "MES_ANTERIOR", "RANGO"), "desde", texto("AAAA-MM-DD, solo en RANGO"), "hasta", texto("AAAA-MM-DD, solo en RANGO"), "solo_mostrar", SOLO),
        h("consultar_asignaciones", "Por qué le tocó un cliente a alguien y qué hizo 21Online, o cuáles quedaron con otra persona.", List.of("reportes.direccion"), "cliente", texto("Nombre del cliente; null para ver las que quedaron con otra persona"), "dias", numero("Días hacia atrás; null son 7"), "solo_mostrar", SOLO),
        h("consultar_calidad", "Datos por revisar: precios raros, sin captador, repetidos, sin fotos, y las que llevan más tiempo publicadas.", DIRIGE, "sobre", una("De qué", "TODO", "PROPIEDADES", "CLIENTES", "PROSPECTOS"), "solo_mostrar", SOLO),
        h("consultar_estado_salvia", "Conexiones, Centurionsito comercial, gasto de IA y consumo de la API de 21Online.", List.of("reportes.direccion"), "solo_mostrar", SOLO),
        h("registrar_solicitud", "Anota algo que la persona pide para sí: queda pendiente, no se aprueba ni cambia nada. OPERACION es cualquier cambio en 21Online (reasignar, guardia, cita, permiso): solo se registra para que Dirección lo revise.", List.of("acciones.solicitudes"), "tipo", una("De qué se trata", Solicitudes.TIPOS.keySet().toArray(String[]::new)), "detalle", exige("Qué pide, con sus palabras y los datos que dio"), "para_el", texto("AAAA-MM-DDTHH:MM, hora de México; indispensable en RECORDATORIO")),
        h("consultar_solicitudes", "Sus solicitudes y recordatorios, o las de todos si dirige.", List.of("acciones.solicitudes", "reportes.direccion"), "de", una("PROPIAS, o TODAS si pide las del equipo", "PROPIAS", "TODAS"), "solo_mostrar", SOLO),
        h("cancelar_solicitud", "Cancela una solicitud o recordatorio de la propia persona.", List.of("acciones.solicitudes"), "numero", Map.of("type", "integer", "description", "Número de la solicitud")),
        h("consultar_disponibilidad", "Si los asesores están activos o en pausa en Salvia.", List.of("asesores.disponibilidad"), "solo_mostrar", SOLO),
        h("consultar_documentacion", "Busca en los manuales y documentos aprobados. Cita siempre documento, sección y fecha.", List.of("documentos.generales", "documentos.comerciales", "documentos.reglamentos", "documentos.administrativos", "documentos.restringidos", "admin.conocimiento"), "pregunta", exige("Qué se busca")),
        h("consultar_procedimiento", "Busca un procedimiento interno aprobado, paso a paso.", List.of("documentos.generales", "documentos.comerciales", "documentos.reglamentos", "documentos.administrativos", "documentos.restringidos", "admin.conocimiento"), "pregunta", exige("Qué se busca")),
        h("consultar_mis_citas", "Citas próximas.", List.of("clientes.citas_propias", "clientes.citas_equipo"), "de", una("PROPIAS, o TODAS si pide las de la oficina", "PROPIAS", "TODAS"), "dias", numero("Días hacia adelante; null son 7"), "solo_mostrar", SOLO),
        h("consultar_mis_prospectos", "Prospectos abiertos.", List.of("clientes.propios", "clientes.prospectos_propios", "clientes.oficina"), "de", una("PROPIOS, o TODOS si pide los de la oficina", "PROPIOS", "TODOS"), "nombre", texto("Nombre del cliente, si pregunta por uno"), "solo_mostrar", SOLO),
        h("consultar_mis_indicadores", "Sus propias cifras del periodo.", List.of("asesores.productividad_propia", "reportes.personales"), "dias", numero("Días hacia atrás; null son 30"), "solo_mostrar", SOLO),
        h("consultar_inventario", "Cuántas propiedades hay por estado, operación, tipo, exclusividad y asesor.", VE, "solo_mostrar", SOLO),
        h("consultar_estadisticas", "Cifras de toda la oficina: prospectos, citas y cierres.", List.of("reportes.oficina", "reportes.direccion"), "periodo", una("Periodo", "HOY", "SEMANA", "MES"), "solo_mostrar", SOLO),
        h("consultar_cambios_de_precio", "Qué propiedades cambiaron de precio.", List.of("inventario.historial_precios"), "dias", numero("Días hacia atrás; null son 7"), "solo_mostrar", SOLO),
        h("consultar_nuevas_propiedades", "Propiedades nuevas y, si tiene permiso, las que se retiraron.", VE, "dias", numero("Días hacia atrás; null son 7"), "solo_mostrar", SOLO),
        h("preparar_ficha_comercial", "Ficha lista para reenviar a un cliente, sin datos internos. No la modifiques.", TEXTOS, "clave", CLAVE, "solo_mostrar", SOLO),
        h("redactar_mensaje", "Datos públicos de una propiedad para escribir un mensaje a un cliente. El mensaje lo manda la persona, no tú.", TEXTOS, "clave", CLAVE),
        h("generar_descripcion", "Datos públicos de una propiedad para escribir un anuncio o descripción.", List.of("ia.contenido"), "clave", CLAVE),
        h("consultar_estado_sincronizacion", "Cuándo se leyó 21Online por última vez.", VE, "solo_mostrar", SOLO),
        h("consultar_ayuda", "Qué puede hacer esta persona con el asistente.", List.of(), "solo_mostrar", SOLO));

    private final Conocimiento conocimiento; private final Reloj reloj; private final Oficina oficina; private final Solicitudes solicitudes;
    public Caja(Conocimiento conocimiento, Reloj reloj, Oficina oficina, Solicitudes solicitudes) { this.conocimiento = conocimiento; this.reloj = reloj; this.oficina = oficina; this.solicitudes = solicitudes; }
    public static List<Herramienta> suyas(Contexto x) { return TODAS.stream().filter(h -> !x.apagadas().contains(h.nombre()) && h.para(x.puede())).toList(); }

    public Resultado usar(String nombre, JsonNode a, Contexto x) {
        Herramienta h = TODAS.stream().filter(y -> y.nombre().equals(nombre)).findFirst().orElseThrow(() -> new IllegalArgumentException("Esa herramienta no existe"));
        if (x.apagadas().contains(nombre)) throw new IllegalArgumentException("Esa consulta está apagada por el administrador"); if (!h.para(x.puede())) throw new SinPermiso("eso");
        return switch (nombre) {
            case "buscar_propiedades" -> buscar(filtros(a), x);
            case "obtener_propiedad" -> { Casa c = pedida(a, x); yield new Resultado(datos(c, x.puede()), Formato.detalle(c, x.puede())); }
            case "obtener_enlace_publico" -> { Casa c = pedida(a, x); String u = c.p().fichaUrl; yield new Resultado(mapa("clave", c.p().clave, "enlace", u, "estado", Formato.ESTADOS.get(c.p().estado)), u == null ? "La propiedad " + c.p().clave + " no tiene enlace público registrado." : "🔗 *" + c.p().titulo + "* (" + c.p().clave + ")\n" + u + (c.p().estado.equals("ACTIVA") ? "" : "\n⚠️ Ya no está publicada: está " + Formato.ESTADOS.get(c.p().estado) + ".")); }
            case "obtener_fotografias" -> { Casa c = pedida(a, x); List<String> us = x.origen().fotos(c, 5); yield new Resultado(mapa("clave", c.p().clave, "fotos", us), us.isEmpty() ? "La propiedad " + c.p().clave + " no tiene fotografías guardadas en Salvia." : "📷 *" + c.p().titulo + "* (" + c.p().clave + ")\n" + String.join("\n", us)); }
            case "comparar_propiedades" -> { List<Casa> cs = new ArrayList<>(); a.path("claves").forEach(k -> { Casa c = casa(k.asString(""), x); if (cs.stream().noneMatch(y -> y.p().id.equals(c.p().id))) cs.add(c); }); if (cs.size() < 2 || cs.size() > 5) throw new IllegalArgumentException("Dime de 2 a 5 propiedades distintas para comparar"); yield new Resultado(cs.stream().map(c -> datos(c, x.puede())).toList(), Formato.comparar(cs, x.puede())); }
            case "buscar_propiedades_similares" -> { Casa c = pedida(a, x); boolean menos = a.path("mas_economicas").asBoolean(false); List<Hallazgo> hs = Buscador.similares(visibles(x), c, menos); x.memoria().filtros = null; if (!x.puede().contains("inventario.precios")) hs = hs.stream().map(y -> new Hallazgo(y.casa(), y.porConfirmar(), y.difiere(), y.razones().subList(0, 1), 0)).toList(); yield lista(hs, "Parecidas a la " + c.p().clave + (menos ? ", más económicas" : ""), "No encontré otra parecida en tipo, operación y precio" + (menos ? " que cueste menos." : "."), x); }
            case "consultar_captador" -> { Casa c = pedida(a, x); Persona p = c.p().captadorId == null ? null : x.origen().asesores().stream().filter(y -> y.id().equals(c.p().captadorId)).findFirst().orElse(null); yield new Resultado(mapa("clave", c.p().clave, "captador", c.captador(), "contacto", p == null ? null : persona(p, x)), c.captador() == null ? "No consta quién captó la " + c.p().clave + ": en 21Online no está ligada a alguien del equipo." : "La " + c.p().clave + " la captó *" + c.captador() + "*." + contacto(p, x)); }
            case "consultar_asesor" -> asesor(s(a, "nombre"), x);
            case "consultar_guardias" -> guardias(a, x);
            case "consultar_mis_guardias" -> misGuardias(a, x);
            case "consultar_mis_captaciones" -> misCaptaciones(x);
            case "consultar_clave_verificada" -> clave(a, x);
            case "consultar_pendientes" -> { Long de = deQuien(a, x); yield x.origen().ficticio() ? SIN_EJEMPLO : "SIN_ASESOR".equals(s(a, "de")) ? oficina.sinAsesor() : oficina.pendientes(de); }
            case "consultar_coincidencias" -> coincidencias(a, x);
            case "consultar_atencion_hoy" -> { String de = s(a, "sobre"); boolean ve = x.puede().contains("clientes.oficina"); if (x.origen().ficticio()) yield SIN_EJEMPLO; if ("CLIENTES".equals(de)) requiere(x, "clientes.oficina", "clientes de la oficina");
                yield de == null || de.equals("TODO") ? oficina.atencion(solicitudes.porRevisar(), ve) : oficina.prioridades(de, ve); }
            case "consultar_resumen_oficina" -> resumen(a, x);
            case "consultar_asignaciones" -> x.origen().ficticio() ? SIN_EJEMPLO : oficina.asignaciones(s(a, "cliente"), dias(a, 7));
            case "consultar_calidad" -> x.origen().ficticio() ? SIN_EJEMPLO : oficina.calidad(s(a, "sobre"), visibles(x).stream().filter(c -> c.p().estado.equals("ACTIVA")).toList(), x.puede().contains("clientes.oficina"));
            case "consultar_estado_salvia" -> x.origen().ficticio() ? SIN_EJEMPLO : oficina.estado();
            case "registrar_solicitud" -> registrar(a, x);
            case "consultar_solicitudes" -> verSolicitudes(a, x);
            case "cancelar_solicitud" -> { Long yo = persona(x); long n = a.path("numero").asLong(0); String t = solicitudes.cancelar(yo, n) ? "Cancelé la n.º " + n + "." : "No encontré una solicitud tuya pendiente con el número " + n + "."; yield new Resultado(mapa("resultado", t), t); }
            case "consultar_disponibilidad" -> { List<Persona> ps = x.origen().asesores(); yield new Resultado(ps.stream().map(p -> mapa("nombre", p.nombre(), "estado", p.estado(), "recibe", p.recibe())).toList(), ps.isEmpty() ? "No hay asesores registrados." : "👥 *Disponibilidad en Salvia*\n" + ps.stream().map(p -> "• " + p.nombre() + ": " + (p.estado().equals("ACTIVO") && p.recibe() ? "activo" : p.estado().equals("PAUSA") ? "en pausa" : "sin recibir en Salvia")).collect(Collectors.joining("\n")) + "\n\nEs su estado en Salvia; en 21Online puede ser otro."); }
            case "consultar_documentacion", "consultar_procedimiento" -> documento(s(a, "pregunta"), nombre.endsWith("procedimiento"), x);
            case "consultar_mis_citas" -> citas(a, x);
            case "consultar_mis_prospectos" -> prospectos(a, x);
            case "consultar_mis_indicadores" -> { int dias = dias(a, 30); yield cifras("📈 *Tus cifras, últimos " + dias + " días*", x.origen().cifras(propio(x), reloj.ahora().minus(Duration.ofDays(dias))), x); }
            case "consultar_inventario" -> inventario(x);
            case "consultar_estadisticas" -> estadisticas(s(a, "periodo"), x);
            case "consultar_cambios_de_precio" -> { requiere(x, "inventario.precios", "precios"); yield movimientos("PRECIO", dias(a, 7), x); }
            case "consultar_nuevas_propiedades" -> nuevas(dias(a, 7), x);
            case "preparar_ficha_comercial" -> { Casa c = publica(a, x); String f = Formato.ficha(c, x.puede().contains("inventario.fotos") ? x.origen().fotos(c, 3) : List.of()); yield new Resultado(mapa("ficha", f), f); }
            case "redactar_mensaje", "generar_descripcion" -> { Casa c = publica(a, x); yield new Resultado(mapa("datos_publicos", Formato.ficha(c, List.of()), "nota", "Usa solo estos datos. Aclara a la persona que ella debe enviarlo."), null); }
            case "consultar_estado_sincronizacion" -> { Instant t = x.origen().actualizado(); yield new Resultado(mapa("ultima_lectura", t == null ? null : Formato.momento(t)), t == null ? "No consta cuándo se leyó 21Online por última vez." : "🔄 21Online se leyó por última vez el " + Formato.momento(t) + (Duration.between(t, reloj.ahora()).toHours() >= 2 ? ". ⚠️ Lleva más de lo normal: el inventario puede estar atrasado." : ". Se revisa cada 15 minutos.")); }
            case "consultar_ayuda" -> new Resultado(suyas(x).stream().map(Herramienta::que).toList(), ayuda(x));
            default -> throw new IllegalArgumentException("Esa herramienta no existe");
        };
    }

    // ---- Inventario
    /** Lo que esta persona puede ver. Lo demás no llega ni a la búsqueda ni a la IA. */
    List<Casa> visibles(Contexto x) { return x.origen().casas().stream().filter(c -> ve(c, x.puede())).toList(); }
    static boolean ve(Casa c, Set<String> puede) {
        return puede.contains(switch (c.p().estado) { case "ACTIVA" -> "inventario.publicadas"; case "BORRADOR" -> "inventario.no_publicadas"; default -> "inventario.retiradas"; }) && (c.exclusiva() == null || puede.contains(c.exclusiva() ? "inventario.exclusivas" : "inventario.opciones"));
    }
    Casa casa(String clave, Contexto x) {
        if (clave == null || clave.isBlank()) throw new IllegalArgumentException("Dime la clave de la propiedad");
        List<Casa> hay = x.origen().casas(); String k = clave.strip(); boolean gi = k.matches("(?i)gi-?\\s?\\d{5,9}"); String g = gi ? "GI-" + k.replaceAll("\\D", "") : null;
        Casa c = (gi ? hay.stream().filter(y -> g.equals(x.origen().gi(y))).findFirst() : k.startsWith("http") ? hay.stream().filter(y -> y.p().fichaUrl != null && y.p().fichaUrl.replaceAll("[/?#]+$", "").equalsIgnoreCase(k.replaceAll("[/?#]+$", ""))).findFirst() : Optional.<Casa>empty()).or(() -> Buscador.clave(hay, k)).orElseThrow(() -> new IllegalArgumentException("No encontré ninguna propiedad con la clave " + Formato.corta(clave, 30) + (gi ? " entre las GI verificadas. Prueba con su número de propiedad." : ". Revísala, por favor.")));
        if (!ve(c, x.puede())) throw new IllegalArgumentException(c.p().estado.equals("ACTIVA") || c.p().estado.equals("BORRADOR") ? "No tienes permiso para consultar esa propiedad." : "La propiedad " + c.p().clave + " ya no está disponible.");
        x.memoria().seleccion = c.p().clave; return c;
    }
    private Casa pedida(JsonNode a, Contexto x) { return casa(s(a, "clave"), x); }
    private Casa publica(JsonNode a, Contexto x) { Casa c = pedida(a, x); requiere(x, "inventario.precios", "precios"); if (!c.p().estado.equals("ACTIVA")) throw new IllegalArgumentException("La " + c.p().clave + " no está publicada (" + Formato.ESTADOS.get(c.p().estado) + "): no conviene ofrecerla a un cliente."); return c; }
    private static Map<String, Object> datos(Casa c, Set<String> puede) {
        var p = c.p(); Map<String, Object> m = mapa("clave", p.clave, "titulo", p.titulo, "operacion", p.operacion, "tipo", p.tipo, "zona", p.zona, "estado", Formato.ESTADOS.getOrDefault(p.estado, p.estado), "recamaras", p.recamaras, "banos", p.banos, "construccion_m2", c.construccion(), "terreno_m2", c.terreno(), "estacionamientos", c.cajones(), "alberca", Buscador.rasgo(c, "alberca"), "exclusiva", c.exclusiva(), "descripcion", Formato.corta(p.descripcion, 900));
        if (puede.contains("inventario.precios")) { m.put("precio", Formato.dinero(p.precio, p.moneda)); m.put("precio_oculto_al_publico", p.precioOculto); } if (puede.contains("inventario.enlaces")) m.put("enlace", p.fichaUrl); if (puede.contains("inventario.direccion")) m.put("direccion", c.direccion()); if (puede.contains("asesores.captadores")) m.put("captador", c.captador()); if (puede.contains("inventario.captacion")) m.put("alta", c.alta() == null ? null : c.alta().toString());
        if (puede.contains("inventario.comisiones")) m.put("comision", "21Online no entrega este dato"); if (puede.contains("inventario.propietarios")) m.put("propietario", "21Online no entrega este dato"); return m;
    }
    private static Filtros filtros(JsonNode a) {
        Filtros f = new Filtros(); f.operacion = s(a, "operacion"); if (f.operacion != null) { f.operacion = f.operacion.toUpperCase(); if (!List.of("VENTA", "RENTA").contains(f.operacion)) throw new IllegalArgumentException("La operación es VENTA o RENTA"); }
        f.tipo = s(a, "tipo"); f.zona = s(a, "zona"); f.texto = s(a, "texto"); f.orden = s(a, "orden"); f.min = num(a, "precio_minimo"); f.max = num(a, "precio_maximo"); f.construccion = num(a, "construccion_m2"); f.terreno = num(a, "terreno_m2"); f.recamaras = ent(a, "recamaras"); f.banos = ent(a, "banos"); f.cajones = ent(a, "estacionamientos"); if (a.path("exclusiva").isBoolean()) f.exclusiva = a.path("exclusiva").asBoolean(); a.path("caracteristicas").forEach(c -> { String t = c.asString("").strip(); if (!t.isEmpty() && f.caracteristicas.size() < 8) f.caracteristicas.add(Formato.corta(t, 60)); }); a.path("preferencias").forEach(c -> { String t = c.asString("").strip(); if (!t.isEmpty() && f.deseables.size() < 8) f.deseables.add(Formato.corta(t, 60)); }); f.flexible = a.path("tope_flexible").asBoolean(false); f.cerca = a.path("acepta_cercanas").asBoolean(false); f.moneda = "USD".equalsIgnoreCase(s(a, "moneda")) ? "USD" : null; return f;
    }
    Resultado buscar(Filtros f, Contexto x) {
        boolean precios = x.puede().contains("inventario.precios"), pidio = f.min != null || f.max != null; if (!precios) { f.min = f.max = null; f.orden = "RECIENTES"; }
        List<Casa> hay = visibles(x).stream().filter(c -> c.p().estado.equals("ACTIVA") || f.texto != null).toList();       // solo lo que se puede ofrecer; por su nombre se encuentra también lo retirado, y se dice
        var r = Buscador.buscar(hay, f); String nota = pidio && !precios ? "\n\nNo tienes permiso para ver precios: no se filtró por presupuesto." : "";
        if (f.operacion == null && f.texto == null) {       // venta y renta no van juntas en una lista
            var xs = r.exactas().isEmpty() ? r.alternativas() : r.exactas(); long renta = xs.stream().filter(h -> h.casa().p().operacion.equals("RENTA")).count(), venta = xs.size() - renta;
            if (renta > 0 && venta > 0) { f.operacion = renta > venta ? "RENTA" : "VENTA"; r = Buscador.buscar(hay, f); nota += renta > venta ? "\n\nSon en renta. También hay " + venta + " en venta: escribe «en venta»." : "\n\nSon en venta. También hay " + renta + " en renta: escribe «en renta»."; }
        }
        x.memoria().filtros = f; if (f.max != null || f.min != null) { long otras = hay.stream().filter(c -> !c.p().moneda.equals(Buscador.moneda(f)) && (f.operacion == null || f.operacion.equals(c.p().operacion)) && (f.tipo == null || com.jlprime.api.bot.Busqueda.tipo(f.tipo, c.p()))).count(); if (otras > 0) nota += "\n\nHay " + otras + " con precio en otra moneda: no se compararon."; }
        if (f.inversion) nota += "\n\nSalvia no tiene datos de rendimiento ni de rentas de la zona: confírmalos antes de presentarla como inversión.";
        if (!r.exactas().isEmpty()) { Resultado z = lista(r.exactas(), "Encontré " + r.exactas().size() + (r.exactas().size() == 1 ? " propiedad" : " propiedades"), "", x); return new Resultado(z.datos(), z.texto() + nota); }
        List<Hallazgo> casi = r.alternativas().stream().filter(h -> f.max == null || f.flexible || h.casa().p().precio.compareTo(f.max) <= 0).toList(); int caras = r.alternativas().size() - casi.size();       // no se pasa del presupuesto sin que lo autorice
        String impide = Buscador.estorba(hay, f).stream().limit(3).map(e -> "sin " + e.getKey() + " habría " + e.getValue()).collect(Collectors.joining(", ")); String nada = "No hay ninguna que cumpla todo" + (f.vacios() ? "" : ": " + Formato.filtros(f)) + "." + (impide.isEmpty() ? "" : " Lo que lo impide: " + impide + ".") + (caras > 0 ? " Hay " + caras + (caras == 1 ? " que se acerca pero pasa" : " que se acercan pero pasan") + " de tu presupuesto: si puedes subir un poco, dímelo." : "");
        if (casi.isEmpty()) { x.memoria().mostrar(List.of(), x.porMensaje()); return new Resultado(mapa("exactas", 0, "alternativas", 0, "nota", nada), "🔎 " + nada + " Tampoco encontré alternativas cercanas. ¿Quieres que cambie la zona o el presupuesto?" + nota); }
        List<Hallazgo> alt = casi.subList(0, Math.min(10, casi.size())); Resultado z = lista(alt, nada + " *Alternativas* que se acercan", "", x); return new Resultado(mapa("exactas", 0, "aviso", "Son alternativas, no cumplen todo. Dilo.", "por_que_no_hay", nada, "alternativas", z.datos()), z.texto() + nota);
    }
    private Resultado lista(List<Hallazgo> hs, String titulo, String nada, Contexto x) {
        x.memoria().mostrar(hs.stream().map(h -> h.casa().p().clave).toList(), x.porMensaje()); if (hs.isEmpty()) return new Resultado(List.of(), nada); int n = Math.min(x.porMensaje(), hs.size());
        String t = "🔎 " + titulo + (hs.size() > n ? ". Estas son las primeras " + n : "") + ":\n\n" + IntStream.range(0, n).mapToObj(i -> Formato.renglon(i + 1, hs.get(i), x.puede())).collect(Collectors.joining("\n\n")) + (hs.size() > n ? "\n\nEscribe *más* para ver otras." : "");
        return new Resultado(mapa("encontradas", hs.size(), "se_muestran", hs.subList(0, n).stream().map(h -> { var m = datos(h.casa(), x.puede()); m.remove("descripcion"); m.put("por_confirmar", h.porConfirmar()); m.put("no_cumple", h.difiere()); m.put("por_que", h.razones()); return m; }).toList()), t);
    }
    /** La página siguiente de lo último que se buscó, con los datos y permisos de este momento. */
    String mas(Contexto x) {
        Memoria m = x.memoria(); if (m.resultados.isEmpty()) return "No tengo una búsqueda reciente. Dime qué buscas."; if (m.pagina + m.porPagina >= m.resultados.size()) return "Ya te mostré todas. ¿Cambiamos la zona, el presupuesto o las características?";
        m.pagina += m.porPagina; List<Casa> ve = visibles(x); StringBuilder s = new StringBuilder("🔎 Más resultados:"); int n = 0; for (String k : m.aLaVista()) { n++; var c = Buscador.clave(ve, k); s.append("\n\n").append(c.isEmpty() ? "*" + n + ".* La " + k + " ya no está disponible" : Formato.renglon(n, evaluada(c.get(), m.filtros), x.puede())); } return s.append(m.pagina + m.porPagina < m.resultados.size() ? "\n\nEscribe *más* para ver otras." : "").toString();
    }
    private static Hallazgo evaluada(Casa c, Filtros f) { if (f == null) return new Hallazgo(c, List.of(), List.of()); var r = Buscador.buscar(List.of(c), f); return Stream.concat(r.exactas().stream(), r.alternativas().stream()).findFirst().orElse(new Hallazgo(c, List.of(), List.of())); }
    private Resultado inventario(Contexto x) {
        List<Casa> cs = visibles(x), act = cs.stream().filter(c -> c.p().estado.equals("ACTIVA")).toList(); Map<String, Object> m = new LinkedHashMap<>(); m.put("publicadas", act.size()); m.put("por_estado", cuenta(cs, c -> Formato.ESTADOS.get(c.p().estado))); m.put("publicadas_por_operacion", cuenta(act, c -> c.p().operacion.toLowerCase())); m.put("publicadas_por_tipo", cuenta(act, c -> c.p().tipo));
        long si = act.stream().filter(c -> Boolean.TRUE.equals(c.exclusiva())).count(), no = act.stream().filter(c -> Boolean.FALSE.equals(c.exclusiva())).count(), nose = act.size() - si - no; m.put("exclusivas", si + no == 0 ? "no consta" : si); m.put("sin_dato_de_exclusividad", nose); if (x.puede().contains("asesores.captadores")) m.put("publicadas_por_asesor", cuenta(act, c -> c.captador() == null ? "Sin captador registrado" : c.captador())); m.put("actualizado", Formato.momento(x.origen().actualizado()));
        StringBuilder s = new StringBuilder("🏘️ *Inventario*\nPublicadas: *" + act.size() + "*\n" + renglones(m.get("publicadas_por_operacion")) + "\nExclusivas: " + (si + no == 0 ? "21Online no lo informa" : si + (nose > 0 ? " (" + nose + " sin ese dato)" : "")) + "\n\n*Por tipo*\n" + renglones(m.get("publicadas_por_tipo"))); if (m.containsKey("publicadas_por_asesor")) s.append("\n\n*Por asesor*\n").append(renglones(m.get("publicadas_por_asesor")));
        return new Resultado(m, s + "\n\nActualizado: " + m.get("actualizado"));
    }
    private static Map<String, Long> cuenta(List<Casa> cs, java.util.function.Function<Casa, String> de) { return cs.stream().collect(Collectors.groupingBy(de, Collectors.counting())).entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new)); }
    private static String renglones(Object m) { return ((Map<?, ?>) m).entrySet().stream().limit(15).map(e -> "• " + Formato.mayuscula(String.valueOf(e.getKey())) + ": " + e.getValue()).collect(Collectors.joining("\n")); }
    private Resultado movimientos(String que, int dias, Contexto x) {
        Instant desde = reloj.ahora().minus(Duration.ofDays(dias)), hay = x.origen().movimientosDesde(); Map<String, Casa> ve = new HashMap<>(); visibles(x).forEach(c -> ve.put(c.p().clave, c)); List<Movimiento> ms = x.origen().movimientos(que, desde).stream().filter(m -> ve.containsKey(m.clave())).toList(); String corto = corto(desde, hay);
        return new Resultado(mapa("cambios", ms.stream().map(m -> mapa("clave", m.clave(), "titulo", ve.get(m.clave()).p().titulo, "antes", "$" + Formato.n(new BigDecimal(m.antes())), "ahora", "$" + Formato.n(new BigDecimal(m.despues())), "cuando", Formato.momento(m.en()))).toList(), "aviso", corto),
            (ms.isEmpty() ? "No hay cambios de precio registrados en los últimos " + dias + " días." : "💱 *Cambios de precio, últimos " + dias + " días*\n" + ms.stream().limit(15).map(m -> { BigDecimal a = new BigDecimal(m.antes()), b = new BigDecimal(m.despues()); return (b.compareTo(a) < 0 ? "⬇️ " : "⬆️ ") + ve.get(m.clave()).p().titulo + " (" + m.clave() + ")\n$" + Formato.n(a) + " → *$" + Formato.n(b) + "* · " + Formato.momento(m.en()); }).collect(Collectors.joining("\n\n"))) + corto);
    }
    private static String corto(Instant desde, Instant hay) { return hay == null ? "\n\nSalvia todavía no registra movimientos: no se sabe si hubo cambios." : hay.isAfter(desde) ? "\n\nSalvia registra movimientos desde el " + Formato.momento(hay) + "; de antes no hay dato." : ""; }
    private Resultado nuevas(int dias, Contexto x) {
        Instant desde = reloj.ahora().minus(Duration.ofDays(dias)); LocalDate dia = desde.atZone(Horario.ZONA).toLocalDate(); List<Casa> cs = visibles(x); Set<String> alta = x.origen().movimientos("ALTA", desde).stream().map(Movimiento::clave).collect(Collectors.toSet());
        List<Hallazgo> n = cs.stream().filter(c -> c.p().estado.equals("ACTIVA") && (c.alta() == null ? alta.contains(c.p().clave) : !c.alta().isBefore(dia))).sorted(Comparator.comparing(Casa::alta, Comparator.nullsLast(Comparator.reverseOrder()))).map(c -> new Hallazgo(c, List.of(), List.of())).toList();
        x.memoria().filtros = null; Resultado r = lista(n, "Propiedades nuevas en los últimos " + dias + " días: " + n.size(), "No hay propiedades nuevas registradas en los últimos " + dias + " días.", x); if (!x.puede().contains("inventario.retiradas")) return r;
        List<String> fuera = x.origen().movimientos("ESTADO", desde).stream().filter(m -> !List.of("ACTIVA", "BORRADOR").contains(m.despues()) && cs.stream().anyMatch(c -> c.p().clave.equals(m.clave()))).map(m -> m.clave() + ": " + Formato.ESTADOS.getOrDefault(m.despues(), m.despues()) + ", " + Formato.momento(m.en())).toList(); String corto = corto(desde, x.origen().movimientosDesde());
        return new Resultado(mapa("nuevas", r.datos(), "retiradas", fuera, "aviso", corto), r.texto() + "\n\n*Retiradas o apartadas*\n" + (fuera.isEmpty() ? "Ninguna registrada." : fuera.stream().limit(15).map(t -> "• " + t).collect(Collectors.joining("\n"))) + corto);
    }

    // ---- Equipo, clientes y cifras
    private static Map<String, Object> persona(Persona p, Contexto x) { Map<String, Object> m = mapa("nombre", p.nombre(), "puesto", p.puesto()); if (x.puede().contains("asesores.telefono")) { m.put("telefono", p.telefono()); m.put("correo", p.correo()); } return m; }
    private static String contacto(Persona p, Contexto x) { return p == null || !x.puede().contains("asesores.telefono") ? "" : (p.telefono() == null ? "" : "\n📞 " + p.telefono()) + (p.correo() == null ? "" : "\n✉️ " + p.correo()); }
    private Resultado asesor(String nombre, Contexto x) {
        String q = nombre == null ? "" : Lectura.plano(nombre).strip(); List<Persona> ps = x.origen().asesores().stream().filter(p -> Arrays.stream(q.split("\\s+")).allMatch(w -> Lectura.plano(p.nombre()).contains(w))).toList();
        return new Resultado(ps.stream().map(p -> persona(p, x)).toList(), ps.isEmpty() ? "No encontré a esa persona en el directorio." : "👤 " + ps.stream().limit(40).map(p -> "*" + p.nombre() + "*" + (p.puesto() == null ? "" : " · " + p.puesto()) + (ps.size() > 5 ? "" : contacto(p, x))).collect(Collectors.joining("\n")));
    }
    private Resultado guardias(JsonNode a, Contexto x) {
        LocalDate desde = fecha(s(a, "desde"), reloj.mx().toLocalDate()), hasta = fecha(s(a, "hasta"), desde); if (hasta.isBefore(desde) || hasta.isAfter(desde.plusDays(31))) throw new IllegalArgumentException("Pide hasta un mes de guardias"); List<Turno> ts = x.origen().guardias(desde, hasta);
        return new Resultado(ts.stream().map(t -> mapa("asesor", t.asesor(), "fecha", t.fecha().toString(), "horario", t.inicio() + " a " + t.fin())).toList(), ts.isEmpty() ? "No hay guardias registradas en Salvia para " + (desde.equals(hasta) ? "el " + Formato.dia(desde) : "esos días") + ". Eso no quiere decir que no haya: confírmalo en 21Online." : "🛎️ *Guardias en Salvia*\n" + ts.stream().map(t -> "• " + Formato.mayuscula(Formato.dia(t.fecha())) + ": " + t.asesor() + ", " + t.inicio() + " a " + t.fin()).collect(Collectors.joining("\n")));
    }
    private static final Resultado SIN_EJEMPLO = new Resultado(mapa("nota", "Este reporte no tiene datos de ejemplo"), "Este reporte solo existe con datos reales. En el simulador, enciende «datos reales».");
    /** null: toda la oficina, y solo con ese permiso. */
    private static Long deQuien(JsonNode a, Contexto x) { String de = s(a, "de"); if ("TODOS".equals(de) || "SIN_ASESOR".equals(de) || "GENERAL".equals(de) && x.puede().contains("clientes.oficina")) { requiere(x, "clientes.oficina", "prospectos de otras personas"); return null; } if (!x.puede().contains("clientes.prospectos_propios")) requiere(x, "clientes.propios", "prospectos"); return propio(x); }
    private Resultado misGuardias(JsonNode a, Contexto x) {
        LocalDate hoy = reloj.mx().toLocalDate(); int dias = dias(a, 31); List<Turno> ts = x.origen().guardiasDe(propio(x), hoy, hoy.plusDays(dias));
        return new Resultado(mapa("guardias", ts.stream().map(t -> mapa("fecha", t.fecha().toString(), "dia", Formato.dia(t.fecha()), "horario", t.inicio() + " a " + t.fin())).toList(), "fuente", "Calendario de Salvia"), ts.isEmpty() ? "No tienes guardias registradas en Salvia en los próximos " + dias + " días. Confírmalo en el calendario de la oficina." : "🛎️ *Tus guardias*\n" + ts.stream().limit(20).map(t -> "• " + Formato.mayuscula(Formato.dia(t.fecha())) + ", " + t.inicio() + " a " + t.fin()).collect(Collectors.joining("\n")));
    }
    /** Las suyas se ven en cualquier estado: son suyas. */
    private Resultado misCaptaciones(Contexto x) {
        Long yo = propio(x); List<Casa> cs = x.origen().casas().stream().filter(c -> yo.equals(c.p().captadorId)).sorted(Comparator.comparing((Casa c) -> !c.p().estado.equals("ACTIVA")).thenComparing(c -> c.p().clave)).toList(); long act = cs.stream().filter(c -> c.p().estado.equals("ACTIVA")).count();
        return new Resultado(mapa("publicadas", act, "propiedades", cs.stream().limit(40).map(c -> mapa("clave", c.p().clave, "titulo", c.p().titulo, "estado", Formato.ESTADOS.get(c.p().estado), "alta", c.alta() == null ? null : c.alta().toString())).toList()), cs.isEmpty() ? "No hay propiedades ligadas a ti como captador en Salvia. Si captaste alguna, avisa a Dirección para revisarla." : "🏘️ *Tus captaciones*: " + act + " publicadas\n" + cs.stream().limit(25).map(c -> "• " + c.p().titulo + " (" + c.p().clave + ")" + (c.p().estado.equals("ACTIVA") ? "" : ", " + Formato.ESTADOS.get(c.p().estado))).collect(Collectors.joining("\n")) + (cs.size() > 25 ? "\n…y " + (cs.size() - 25) + " más." : ""));
    }
    /** Sin una GI verificada no se hace el enlace: 21Online no ligaría el mensaje con la propiedad. */
    private Resultado clave(JsonNode a, Contexto x) {
        Casa c = pedida(a, x); if (!c.p().estado.equals("ACTIVA")) throw new IllegalArgumentException("La " + c.p().clave + " ya no está publicada: no conviene anunciarla."); String gi = x.origen().gi(c), tel = x.origen().whatsapp(), ficha = x.puede().contains("inventario.enlaces") ? c.p().fichaUrl : null;
        if (gi == null) return new Resultado(mapa("clave", c.p().clave, "gi_verificada", null, "enlace_oficial", ficha), "La " + c.p().clave + " no tiene una clave GI verificada. No te doy una sin comprobar: 21Online podría no ligar al cliente. Dirección puede verificarla en Salvia." + (ficha == null ? "" : "\n🔗 " + ficha));
        String liga = tel == null ? null : "https://wa.me/" + tel + "?text=" + java.net.URLEncoder.encode("Hola, me interesa la propiedad " + gi + ". ¿Me podrían proporcionar más información?" + (ficha == null ? "" : "\n" + ficha), java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return new Resultado(mapa("clave", c.p().clave, "gi_verificada", gi, "enlace_oficial", ficha, "enlace_whatsapp", liga, "qr", "Se descarga en Salvia, en la ficha de la propiedad"), "🔑 *" + c.p().titulo + "* (" + c.p().clave + ")\nClave GI verificada: *" + gi + "*" + (ficha == null ? "" : "\n🔗 " + ficha) + (liga == null ? "\nFalta poner en Salvia el WhatsApp de la oficina para armar el enlace." : "\n💬 " + liga) + "\n\nEl código QR se descarga en Salvia, en la ficha de la propiedad.");
    }
    private Resultado coincidencias(JsonNode a, Contexto x) {
        Long de = deQuien(a, x); String k = s(a, "clave"), q = s(a, "nombre"); Casa pide = k == null ? null : casa(k, x); if (x.origen().ficticio()) return SIN_EJEMPLO;
        if (q != null) { List<Prospecto> ps = x.origen().prospectos(de, null, 5000).stream().filter(p -> p.id() != null && Lectura.plano(p.cliente()).contains(Lectura.plano(q).strip())).limit(4).toList(); if (ps.size() != 1) throw new IllegalArgumentException(ps.isEmpty() ? "No encontré ese cliente" + (de == null ? "." : " entre los tuyos.") : "Hay varios clientes con ese nombre: dime el nombre completo."); return oficina.coincidencias(ps.getFirst(), visibles(x).stream().map(c -> c.p().clave).collect(Collectors.toSet()), x.puede().contains("inventario.precios")); }
        Set<Long> suyos = de == null ? null : x.origen().prospectos(de, null, 5000).stream().map(Prospecto::id).filter(Objects::nonNull).collect(Collectors.toSet()); if (pide != null) return oficina.coincidencias(pide, de, suyos);
        LocalDate dia = reloj.mx().toLocalDate().minusDays(7); List<Casa> cs = visibles(x).stream().filter(c -> c.p().estado.equals("ACTIVA") && c.alta() != null && !c.alta().isBefore(dia)).sorted(Comparator.comparing(Casa::alta).reversed()).limit(3).toList();       // shortcut: las 3 más nuevas, cada una cruza a todos los clientes; subirlo si el servidor crece
        if (cs.isEmpty()) return new Resultado(mapa("nuevas", 0), "No hay propiedades nuevas en los últimos 7 días. Si me das una clave, busco a quién podría interesarle."); List<Resultado> rs = cs.stream().map(c -> oficina.coincidencias(c, de, suyos)).toList(); return new Resultado(rs.stream().map(Resultado::datos).toList(), rs.stream().map(Resultado::texto).collect(Collectors.joining("\n\n")));
    }
    private Resultado resumen(JsonNode a, Contexto x) {
        String p = Objects.requireNonNullElse(s(a, "periodo"), "HOY"); LocalDate hoy = reloj.mx().toLocalDate(), desde = p.equals("RANGO") ? fecha(s(a, "desde"), null) : null, hasta = p.equals("RANGO") ? fecha(s(a, "hasta"), hoy) : null; if (p.equals("RANGO") && desde == null) throw new IllegalArgumentException("Dime desde qué fecha"); if (x.origen().ficticio()) return SIN_EJEMPLO;
        return oficina.resumen(switch (p) { case "AYER" -> "ayer"; case "SEMANA" -> "semana"; case "MES" -> "mes"; case "MES_ANTERIOR" -> "mes_anterior"; default -> "dia"; }, desde, hasta, x.puede().contains("reportes.direccion") || x.puede().contains("asesores.productividad_general"));
    }
    /** El acceso de quien escribe por WhatsApp. En el simulador no hay persona: no se registra nada. */
    private static Long persona(Contexto x) { if (!x.quien().startsWith("a:")) throw new IllegalArgumentException("En el simulador no se registran ni se cambian solicitudes."); return Long.valueOf(x.quien().substring(2)); }
    private Resultado registrar(JsonNode a, Contexto x) {
        String tipo = Objects.requireNonNullElse(s(a, "tipo"), "OTRA"), para = s(a, "para_el"); Instant t; try { t = para == null ? null : LocalDateTime.parse(para.replace(' ', 'T')).atZone(Horario.ZONA).toInstant(); } catch (java.time.format.DateTimeParseException e) { throw new IllegalArgumentException("Dime el día y la hora exactos"); }
        var s = solicitudes.registrar(persona(x), tipo, s(a, "detalle"), t); String sigue = switch (tipo) {
            case "RECORDATORIO" -> "Te lo recuerdo el " + Formato.momento(s.paraEl()) + ". WhatsApp solo me deja escribirte si me escribiste en las últimas 24 horas; si no, te lo doy en cuanto me escribas."; case "TAREA" -> "Quedó en tu lista."; case "OPERACION" -> "*No se hizo ningún cambio en 21Online.* Dirección la revisa en Salvia; si nadie lo hace en 24 horas, vence.";
            case "SALIDA", "AUSENCIA", "HORARIO" -> "Queda *pendiente*: todavía no está autorizada ni cambió tu guardia o el reparto. Dirección la ve en Salvia; avísale también directamente si es para hoy."; case "NO_PUEDO_ATENDER" -> "Queda *pendiente*: el prospecto sigue a tu nombre hasta que Dirección lo cambie en 21Online. Si te llegó su ficha, usa también su botón «No disponible»."; default -> "Queda *pendiente*. Dirección la ve en Salvia; si es urgente, avísale también directamente."; };
        return new Resultado(mapa("numero", s.id(), "tipo", tipo, "estado", "pendiente", "aclaracion", sigue), "📝 Registré tu solicitud n.º " + s.id() + " (" + Solicitudes.TIPOS.get(tipo).toLowerCase() + "): " + s.detalle() + "\n" + sigue + "\n\nPara quitarla: «cancela la solicitud " + s.id() + "».");
    }
    private Resultado verSolicitudes(JsonNode a, Contexto x) {
        boolean todas = "TODAS".equals(s(a, "de")); if (todas) requiere(x, "reportes.direccion", "solicitudes de otras personas"); var xs = solicitudes.ver(todas ? null : persona(x), 15); if (todas) xs = xs.stream().filter(s -> !Solicitudes.SUYAS.contains(s.tipo())).toList();
        return new Resultado(xs, xs.isEmpty() ? "No hay solicitudes registradas." : "📝 *Solicitudes*\n" + xs.stream().map(s -> "• n.º " + s.id() + " · " + Solicitudes.TIPOS.get(s.tipo()) + (todas ? " · " + s.persona() : "") + ": " + Formato.corta(s.detalle(), 120) + (s.paraEl() == null ? "" : " · " + Formato.momento(s.paraEl())) + " · *" + s.estado().toLowerCase().replace('_', ' ') + "*" + (s.nota() == null ? "" : " (" + s.nota() + ")")).collect(Collectors.joining("\n")));
    }
    private static Long propio(Contexto x) { if (x.asesorId() == null) throw new IllegalArgumentException("Tu acceso no está ligado a un asesor de Salvia: pide a Dirección que lo ligue para ver tus datos."); return x.asesorId(); }
    private Resultado citas(JsonNode a, Contexto x) {
        boolean todas = "TODAS".equals(s(a, "de")); requiere(x, todas ? "clientes.citas_equipo" : "clientes.citas_propias", todas ? "las citas de otras personas" : "citas"); int dias = dias(a, 7); Instant ya = reloj.ahora(); List<Visita> cs = x.origen().citas(todas ? null : propio(x), ya.minusSeconds(3600), ya.plus(Duration.ofDays(dias)));
        return new Resultado(cs, cs.isEmpty() ? "No hay citas registradas en Salvia en los próximos " + dias + " días. Si agendaste alguna solo en 21Online, puede no aparecer aquí." : "📅 *Próximas citas*\n" + cs.stream().map(c -> "• " + Formato.momento(c.inicio()) + ": " + c.cliente() + (c.propiedad() == null ? "" : ", " + c.propiedad()) + " (" + c.estado().toLowerCase() + ")" + (todas && c.asesor() != null ? " · " + c.asesor() : "")).collect(Collectors.joining("\n")));
    }
    /** Lo del historial que no dice por qué otros asesores pasó el cliente. */
    private static final Set<String> DEL_CLIENTE = Set.of("NOTA", "ETAPA", "CITA", "VISITA", "LLEGO", "ATENDIDO", "INTERES", "CALIFICADO", "SEGUIMIENTO");
    private Resultado prospectos(JsonNode a, Contexto x) {
        boolean todos = "TODOS".equals(s(a, "de")); if (todos) requiere(x, "clientes.oficina", "prospectos de otras personas"); else if (!x.puede().contains("clientes.prospectos_propios")) requiere(x, "clientes.propios", "prospectos");
        String q = s(a, "nombre"); List<Prospecto> ps = x.origen().prospectos(todos ? null : propio(x), null, q == null ? 15 : 3000).stream().filter(p -> q == null || Lectura.plano(p.cliente()).contains(Lectura.plano(q).strip())).limit(15).toList();
        List<Paso> pasos = q != null && ps.size() == 1 && ps.getFirst().id() != null && x.puede().contains("clientes.historial") ? x.origen().historial(ps.getFirst().id()) : List.of();
        if (!x.puede().contains("asesores.captadores")) pasos = pasos.stream().filter(p -> DEL_CLIENTE.contains(p.que().split(":")[0])).map(p -> new Paso(p.que(), p.en(), null)).toList();
        return new Resultado(mapa("prospectos", ps, "historial", pasos, "nota", ps.size() == 15 ? "Son los 15 más recientes; para el total usa los indicadores" : null, "fuente", "21Online, leído el " + Formato.momento(x.origen().prospectosAl())), ps.isEmpty() ? q == null ? (todos ? "No hay" : "No tienes") + " prospectos abiertos en 21Online, leído el " + Formato.momento(x.origen().prospectosAl()) + "." : todos ? "No encontré ese prospecto." : "No encontré ese prospecto entre los tuyos." : (todos ? "🙋 *Prospectos abiertos*" : "🙋 *Tus prospectos abiertos*") + (ps.size() == 15 && q == null ? " (los 15 más recientes)" : "") + "\n" + ps.stream().map(p -> "• *" + p.cliente() + "* · " + p.etapa().toLowerCase() + (p.zona() == null ? "" : " · " + p.zona()) + (p.presupuesto() == null ? "" : " · $" + Formato.n(p.presupuesto())) + (todos ? " · " + (p.asesor() == null ? "sin asesor" : p.asesor()) : "")).collect(Collectors.joining("\n")) + (pasos.isEmpty() ? "" : "\n\n*Historial*\n" + pasos.stream().map(p -> "• " + Formato.momento(p.en()) + ": " + Formato.corta(p.que(), 160)).collect(Collectors.joining("\n"))));
    }
    private Resultado estadisticas(String periodo, Contexto x) {
        LocalDate hoy = reloj.mx().toLocalDate(), desde = switch (periodo == null ? "HOY" : periodo) { case "SEMANA" -> hoy.minusDays(hoy.getDayOfWeek().getValue() - 1); case "MES" -> hoy.withDayOfMonth(1); default -> hoy; };
        return cifras("📊 *Oficina, " + switch (periodo == null ? "HOY" : periodo) { case "SEMANA" -> "esta semana"; case "MES" -> "este mes"; default -> "hoy"; } + "*", x.origen().cifras(null, desde.atStartOfDay(Horario.ZONA).toInstant()), x);
    }
    private Resultado cifras(String titulo, Map<String, Object> m, Contexto x) { Map<String, Object> r = new LinkedHashMap<>(m); r.put("actualizado", Formato.momento(x.origen().prospectosAl())); return new Resultado(r, titulo + "\n" + m.entrySet().stream().map(e -> "• " + Formato.mayuscula(e.getKey().replace('_', ' ')) + ": " + e.getValue()).collect(Collectors.joining("\n")) + "\n\nÚltima lectura de 21Online: " + r.get("actualizado")); }

    private Resultado documento(String q, boolean procedimientos, Contexto x) {
        if (q == null) throw new IllegalArgumentException("Dime qué quieres consultar"); var ps = x.origen().ficticio() ? List.of(new Conocimiento.Pasaje(0L, "Manual de ejemplo", "Citas", "PROCEDIMIENTO", 1, reloj.mx().toLocalDate(), "Documento inventado para el simulador: las citas se confirman un día antes.")) : conocimiento.buscar(q, x.puede(), procedimientos);
        return new Resultado(ps.isEmpty() ? mapa("encontrado", false, "nota", "No hay un documento aprobado sobre eso que esta persona pueda ver. Dilo así; no inventes el procedimiento.") : mapa("encontrado", true, "pasajes", ps),
            ps.isEmpty() ? "No encontré un documento aprobado sobre eso. Confírmalo con Dirección." : "📘 " + ps.getFirst().texto() + "\n\n_Fuente: " + ps.getFirst().documento() + (ps.getFirst().seccion().isEmpty() ? "" : ", sección «" + ps.getFirst().seccion() + "»") + ", versión " + ps.getFirst().version() + " del " + ps.getFirst().fecha() + "_");
    }
    static String ayuda(Contexto x) {
        Set<String> p = x.puede(); List<String> r = new ArrayList<>(); if (VE.stream().anyMatch(p::contains)) r.add("Buscar propiedades: «casa en Burgos de hasta 4 millones con alberca»"); if (p.contains("inventario.enlaces")) r.add("Darte un enlace: «el enlace de la 631049»"); if (p.contains("ia.comparaciones")) r.add("Comparar: «compara la primera y la segunda»"); if (p.contains("asesores.captadores")) r.add("Decirte quién captó una propiedad");
        if (p.contains("asesores.guardias")) r.add("Decirte quién está de guardia"); if (TEXTOS.stream().anyMatch(p::contains)) r.add("Preparar una ficha o un mensaje para tu cliente"); if (p.contains("clientes.citas_propias")) r.add("Tus citas, prospectos y pendientes: «a quién no le he contestado»"); if (p.contains("asesores.guardias_propias")) r.add("Tus guardias: «cuándo me toca guardia»"); if (p.contains("inventario.claves")) r.add("Clave GI verificada y enlace de WhatsApp de una propiedad"); if (p.contains("acciones.solicitudes")) r.add("Recordatorios y solicitudes: «recuérdame mañana a las 10 llamar a…», «necesito salir a comer»"); if (p.stream().anyMatch(k -> k.startsWith("documentos."))) r.add("Consultar manuales y procedimientos aprobados"); if (p.contains("reportes.oficina") || p.contains("reportes.direccion")) r.add("La oficina: «qué requiere mi atención hoy», «resumen de la semana», «cuánto gastamos en IA»"); if (p.contains("ia.generales")) r.add("Resolver dudas generales");
        return "👋 Soy Centurionsito, el asistente interno de CENTURY 21 JL PRIME." + (r.isEmpty() ? " Todavía no tienes consultas permitidas: pídelas a Dirección." : " Puedo:\n" + r.stream().map(t -> "• " + t).collect(Collectors.joining("\n")) + "\n\nEscribe *reiniciar* para empezar de nuevo.");
    }

    // ---- Lectura de argumentos
    private static void requiere(Contexto x, String permiso, String que) { if (!x.puede().contains(permiso)) throw new SinPermiso(que); }
    private static String s(JsonNode a, String k) { String t = a.path(k).asString("").strip(); return t.isEmpty() || t.equals("null") ? null : Formato.corta(t, 300); }
    private static BigDecimal num(JsonNode a, String k) { JsonNode n = a.path(k); return n.isNumber() && n.decimalValue().signum() > 0 ? n.decimalValue() : null; }
    private static Integer ent(JsonNode a, String k) { BigDecimal n = num(a, k); return n == null ? null : Math.min(1000, n.intValue()); }
    private static int dias(JsonNode a, int si) { Integer n = ent(a, "dias"); return n == null ? si : Math.max(1, Math.min(365, n)); }
    private static LocalDate fecha(String t, LocalDate si) { try { return t == null ? si : LocalDate.parse(t); } catch (java.time.format.DateTimeParseException e) { throw new IllegalArgumentException("La fecha va como AAAA-MM-DD"); } }
    static Map<String, Object> mapa(Object... xs) { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 0; i < xs.length; i += 2) m.put((String) xs[i], xs[i + 1]); return m; }
}
