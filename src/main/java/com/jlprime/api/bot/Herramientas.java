package com.jlprime.api.bot;

import com.jlprime.api.c21.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Lo que la IA puede pedir. Todas actúan solo sobre el cliente de la conversación, y aquí se valida cada regla antes de ejecutar. */
@Component
public class Herramientas {
    private static final DateTimeFormatter F = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM yyyy, H:mm", Locale.of("es", "MX"));
    private static final List<String> TIPOS = List.of("COMPRADOR", "VENDEDOR", "ARRENDATARIO", "ARRENDADOR", "INVERSIONISTA");
    /** Pasado este tiempo sin actualizar, el inventario importado se ofrece «por confirmar». */
    private static final int VIEJO_H = 24;
    private final Repos.Clientes clientes; private final Repos.Propiedades propiedades; private final Repos.Asesores asesores; private final Repos.Guardias guardias; private final Repos.Mensajes mensajes;
    private final Repos.Citas citas; private final Repos.Seguimientos seguimientos; private final Repos.Salidas salidas; private final Motor motor; private final Coordinador bot; private final Datos d; private final com.jlprime.api.reparto.Citas agenda; private final Importador importador; private final Cloudinary fotos; private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public Herramientas(Repos.Clientes clientes, Repos.Propiedades propiedades, Repos.Asesores asesores, Repos.Guardias guardias, Repos.Mensajes mensajes, Repos.Citas citas,
                        Repos.Seguimientos seguimientos, Repos.Salidas salidas, Motor motor, Coordinador bot, Datos d, com.jlprime.api.reparto.Citas agenda, Importador importador, Cloudinary fotos, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.fotos = fotos; this.jdbc = jdbc;
        this.agenda = agenda; this.importador = importador;
        this.clientes = clientes; this.propiedades = propiedades; this.asesores = asesores; this.guardias = guardias; this.mensajes = mensajes; this.citas = citas;
        this.seguimientos = seguimientos; this.salidas = salidas; this.motor = motor; this.bot = bot; this.d = d;
    }

    // ---------- Definiciones para el modelo ----------
    public static Map<String, Object> texto(String que) { return Map.of("type", List.of("string", "null"), "description", que); }
    public static Map<String, Object> exige(String que) { return Map.of("type", "string", "description", que); }
    public static Map<String, Object> numero(String que) { return Map.of("type", List.of("number", "null"), "description", que); }
    public static Map<String, Object> una(String que, String... v) { return Map.of("type", "string", "enum", List.of(v), "description", que); }
    public static Map<String, Object> f(String nombre, String que, Object... campos) {
        Map<String, Object> p = new LinkedHashMap<>();
        for (int i = 0; i < campos.length; i += 2) p.put((String) campos[i], campos[i + 1]);
        return Map.of("type", "function", "name", nombre, "description", que, "strict", true, "parameters", Map.of("type", "object", "properties", p, "required", List.copyOf(p.keySet()), "additionalProperties", false));
    }
    static final List<Map<String, Object>> TODAS = List.of(
        f("consultar_cliente", "Datos registrados del cliente, su caso, citas y seguimientos."),
        f("consultar_historial", "Mensajes anteriores a los que ya ves, de este mismo cliente.", "buscar", texto("Palabra a buscar, o null para los más recientes")),
        f("actualizar_lead", "Registra en el CRM lo que el cliente dijo. Llámala en cuanto diga algo nuevo o corrija un dato. Manda null en lo que no dijo.",
            "nombre", texto("Nombre que el cliente dio de sí mismo"), "tipo", texto("COMPRADOR, VENDEDOR, ARRENDATARIO (busca renta), ARRENDADOR (da en renta) o INVERSIONISTA"), "zona", texto("Zona o colonia"),
            "presupuesto", numero("Pesos mexicanos, en unidades: 2 millones = 2000000"), "forma_pago", texto("Contado, crédito bancario, Infonavit…"), "plazo", texto("Para cuándo"),
            "necesidades", texto("Lista breve y completa de lo que busca o de lo que ofrece: recámaras, mascotas, etc. Reemplaza a la anterior"), "clave_propiedad", texto("Clave de la propiedad que le interesa"),
            "es_colega", Map.of("type", List.of("boolean", "null"), "description", "true si es asesor de otra inmobiliaria")),
        f("calificar_lead", "Califica el interés. Pasa el caso a Calificado solo si ya están los datos mínimos.", "temperatura", una("Qué tan cerca está de decidir", "CALIENTE", "TIBIO", "FRIO"), "motivo", exige("Por qué, en una frase")),
        f("buscar_propiedades", "Busca en el inventario autorizado. Es la única fuente de propiedades y precios.", "operacion", una("Qué busca el cliente", "VENTA", "RENTA"), "tipo", texto("Casa, Departamento, Terreno…"), "zona", texto("Zona o colonia"), "presupuesto", numero("Máximo en pesos")),
        f("consultar_propiedad", "Ficha vigente de una propiedad por su clave.", "clave", exige("Clave")),
        f("enviar_fotos", "Manda por WhatsApp hasta 3 fotos de una propiedad disponible. Úsala si el cliente pide fotos o acepta verlas.", "clave", exige("Clave")),
        f("consultar_asesores_disponibles", "Si la oficina está abierta y si hay asesores que puedan recibir al cliente ahora."),
        f("ejecutar_reparto", "Pide al motor de reparto que asigne al cliente según las reglas de la oficina. Úsala en cuanto sepas qué busca; no esperes a tener todos los datos. No elige asesor."),
        f("consultar_asignacion", "Si ya tiene asesor y en qué va la atención."),
        f("solicitar_reasignacion", "Cuando el cliente dice que nadie lo atendió o quiere otro asesor. El motor revisa los plazos y, si no toca cambiarlo, avisa a dirección.", "motivo", exige("Qué dijo el cliente")),
        f("registrar_seguimiento", "Agenda un recordatorio para el asesor, por ejemplo si el cliente pide que lo busquen después.", "fecha_hora", exige("Hora de Cuernavaca, AAAA-MM-DDTHH:MM"), "nota", exige("Qué hay que hacer")),
        f("consultar_horarios_visita", "Horas libres de su asesor en un día, para ofrecerlas como opciones. No aparta ninguna.", "fecha", exige("Día en Cuernavaca, AAAA-MM-DD")),
        f("solicitar_visita", "Pasa al asesor la solicitud de visita. No confirma nada: el asesor confirma día y hora.", "clave_propiedad", texto("Clave, si se sabe"), "preferencia", texto("Día y hora que prefiere el cliente, con sus palabras")),
        f("transferir_a_humano", "Pasa la conversación a una persona: si la pide, si hay queja, si pide a gerencia, asuntos legales o algo que no puedes resolver.", "motivo", una("Motivo", "PIDE_PERSONA", "QUEJA", "GERENCIA", "LEGAL", "NO_PUEDO_RESOLVER"), "detalle", exige("Qué necesita, en una frase")),
        f("notificar_direccion", "Avisa a dirección de una oportunidad comercial importante, un riesgo o una incidencia. No la uses para lo cotidiano.", "tipo", una("Tipo", "OPORTUNIDAD", "RIESGO", "INCIDENCIA"), "detalle", exige("Qué pasa, en una o dos frases")),
        f("generar_resumen", "Guarda el resumen que leerá el asesor antes de escribirle. Actualízalo cuando cambie lo importante.", "resumen", exige("Quién es, qué busca y qué ya se le dijo; hasta 500 caracteres"), "siguiente_paso", exige("Qué conviene que haga el asesor")),
        f("registrar_baja", "Solo si el cliente pide claramente que ya no le escriban."));

    // ---------- Ejecución (dentro de una transacción con el cerrojo del reparto) ----------
    public Object ejecutar(String nombre, JsonNode a, Lead l) {
        Cliente c = clientes.findById(l.clienteId).orElseThrow();
        if (l.cerrado()) throw new IllegalArgumentException("El caso ya está cerrado");
        return switch (nombre) {
            case "consultar_cliente" -> estado(l, c);
            case "consultar_historial" -> historial(l, s(a, "buscar", 80));
            case "actualizar_lead" -> actualizar(l, c, a);
            case "calificar_lead" -> calificar(l, c, a);
            case "buscar_propiedades" -> buscar(c, a);
            case "consultar_propiedad" -> propiedad(c, s(a, "clave", 40));
            case "enviar_fotos" -> mandarFotos(l, c, vigente(c, pide(a, "clave", 40)));
            case "consultar_asesores_disponibles" -> disponibles(c);
            case "ejecutar_reparto" -> repartir(l);
            case "consultar_asignacion" -> asignacion(l);
            case "solicitar_reasignacion" -> reasignar(l, c, pide(a, "motivo", 300));
            case "registrar_seguimiento" -> seguimiento(l, a);
            case "consultar_horarios_visita" -> horarios(l, pide(a, "fecha", 10));
            case "solicitar_visita" -> visita(l, c, a);
            case "transferir_a_humano" -> transferir(l, c, pide(a, "motivo", 30), pide(a, "detalle", 300));
            case "notificar_direccion" -> {
                String t = pide(a, "tipo", 20);
                if (!List.of("OPORTUNIDAD", "RIESGO", "INCIDENCIA").contains(t)) throw new IllegalArgumentException("Tipo desconocido");
                d.alerta(l, t, c.nombre + ": " + pide(a, "detalle", 300), !t.equals("OPORTUNIDAD"));
                yield Map.of("avisado", true);
            }
            case "generar_resumen" -> resumir(l, c, pide(a, "resumen", 700), pide(a, "siguiente_paso", 300));
            case "registrar_baja" -> { bot.baja(l, c); yield Map.of("baja", true, "nota", "Ya no se le escribirá."); }
            default -> throw new IllegalArgumentException("Esa herramienta no existe");
        };
    }

    public Map<String, Object> estado(Lead l, Cliente c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nombre", c.nombre.equals("Sin nombre") ? null : c.nombre.split(" ")[0]); m.put("tipo", l.tipo.equals("SIN_TIPO") ? null : l.tipo); m.put("zona", l.zona); m.put("presupuesto", l.presupuesto);
        m.put("forma_pago", l.formaPago); m.put("plazo", l.plazo); m.put("necesidades", l.necesidades); m.put("es_colega", l.colega); m.put("llego_por_anuncio_o_portal", l.origen);
        m.put("propiedad", l.propiedadId == null ? null : ficha(propiedades.findById(l.propiedadId).orElseThrow()));
        m.put("etapa", l.etapa); m.put("temperatura", l.temperatura); m.put("asignacion", asignacion(l));
        m.put("citas", citas.findByLeadIdOrderByInicioAsc(l.id).stream().map(x -> Map.of("cuando", F.format(x.inicio.atZone(Horario.ZONA)), "lugar", x.lugar, "estado", x.estado)).toList());
        m.put("seguimientos_pendientes", seguimientos.findByLeadIdOrderByParaElAsc(l.id).stream().filter(x -> x.estado.equals("PENDIENTE")).map(x -> Map.of("cuando", F.format(x.paraEl.atZone(Horario.ZONA)), "nota", x.nota)).toList());
        return m;
    }
    private Object historial(Lead l, String buscar) {
        List<Mensaje> ms = mensajes.findByClienteIdOrderByEnAscIdAsc(l.clienteId);
        ms = ms.subList(0, Math.max(0, ms.size() - Agente.MEMORIA));
        String q = buscar == null ? "" : Lectura.plano(buscar);
        List<Mensaje> ok = ms.stream().filter(m -> Lectura.plano(m.texto).contains(q)).toList();
        return Map.of("mensajes", ok.subList(Math.max(0, ok.size() - 25), ok.size()).stream().map(m -> Map.of("cuando", F.format(m.en.atZone(Horario.ZONA)), "quien", m.autor, "texto", m.texto.substring(0, Math.min(400, m.texto.length())))).toList());
    }
    private Object actualizar(Lead l, Cliente c, JsonNode a) {
        List<String> hecho = new ArrayList<>();
        String nombre = s(a, "nombre", 120), tipo = s(a, "tipo", 20), zona = s(a, "zona", 80), pago = s(a, "forma_pago", 80), plazo = s(a, "plazo", 80), nec = s(a, "necesidades", 600), clave = s(a, "clave_propiedad", 40);
        if (tipo != null && !TIPOS.contains(tipo)) throw new IllegalArgumentException("El tipo debe ser uno de " + TIPOS);
        BigDecimal n = a.path("presupuesto").isNumber() ? a.path("presupuesto").decimalValue() : null;
        if (n != null && (n.compareTo(BigDecimal.valueOf(1000)) < 0 || n.compareTo(BigDecimal.valueOf(1_000_000_000)) > 0)) throw new IllegalArgumentException("El presupuesto debe ir en pesos completos, entre 1,000 y 1,000,000,000");
        Propiedad p = clave == null ? null : vigente(c, clave);
        if (nombre != null && nombre.matches("[\\p{L} .'-]{2,120}")) { c.nombre = nombre; hecho.add("nombre"); }
        if (tipo != null) { l.tipo = tipo; hecho.add("tipo"); }
        if (zona != null) { l.zona = zona; hecho.add("zona"); }
        if (n != null) { l.presupuesto = n; hecho.add("presupuesto"); }
        if (pago != null) { l.formaPago = pago; hecho.add("forma_pago"); }
        if (plazo != null) { l.plazo = plazo; hecho.add("plazo"); }
        if (nec != null) { l.necesidades = nec; hecho.add("necesidades"); }
        if (a.path("es_colega").isBoolean()) { l.colega = a.path("es_colega").asBoolean(); hecho.add("es_colega"); }
        if (p != null) { bot.ligar(l, p); hecho.add("propiedad"); }
        if (hecho.isEmpty()) throw new IllegalArgumentException("No mandaste ningún dato");
        d.evento(l, "DATOS", "Registró: " + String.join(", ", hecho), "IA");
        return Map.of("registrado", hecho, "datos_minimos_que_faltan", falta(l));
    }
    private static List<String> falta(Lead l) { String x = Coordinador.falta(l); return x == null ? List.of() : List.of(x); }
    private Object calificar(Lead l, Cliente c, JsonNode a) {
        String t = pide(a, "temperatura", 10), motivo = pide(a, "motivo", 200);
        if (!List.of("CALIENTE", "TIBIO", "FRIO").contains(t)) throw new IllegalArgumentException("Temperatura desconocida");
        if (!t.equals(l.temperatura)) { l.temperatura = t; d.evento(l, "INTERES", t.toLowerCase() + ". " + motivo, "IA"); }
        boolean pasa = bot.calificar(l, c, "IA");
        return Map.of("temperatura", t, "etapa", l.etapa, "paso_a_calificado", pasa, "datos_minimos_que_faltan", falta(l));
    }
    private Map<String, Object> ficha(Propiedad p) { return ficha(p, 1800); }
    private Map<String, Object> ficha(Propiedad p, int largo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clave", p.clave); m.put("disponible", p.estado.equals("ACTIVA"));
        if (!p.estado.equals("ACTIVA")) return m;                // de lo no disponible no se da precio ni ficha
        m.put("titulo", p.titulo); m.put("operacion", p.operacion); m.put("tipo", p.tipo); m.put("zona", p.zona); if (p.precioOculto) m.put("precio", "El precio no se publica: di que su asesor se lo comparte."); else { m.put("precio", p.precio.stripTrailingZeros().toPlainString()); m.put("moneda", p.moneda); }
        m.put("caracteristicas", p.caracteristicas); if (!p.descripcion.isBlank()) m.put("descripcion", p.descripcion.substring(0, Math.min(largo, p.descripcion.length()))); m.put("enlace", p.fichaUrl); m.put("recamaras", p.recamaras); m.put("banos", p.banos); m.put("superficie_m2", p.superficieM2); m.put("tiene_fotos", !fotos.paraEnviar(p.id, 1).isEmpty());
        if (p.origenId != null) importador.ultima(null).map(u -> Duration.between(u.cuando(), d.reloj.ahora()).toHours()).filter(h -> h >= VIEJO_H).ifPresent(h -> m.put("nota", "Dato de hace " + h / 24 + " día(s): di que su asesor confirma si sigue disponible y el precio."));
        return m;
    }
    private Propiedad vigente(Cliente c, String clave) {
        return propiedades.porClave(clave).filter(p -> p.prueba == c.prueba && !p.estado.equals("BORRADOR")).orElseThrow(() -> new IllegalArgumentException("Esa clave no está en el inventario"));
    }
    private Object propiedad(Cliente c, String clave) { if (clave == null) throw new IllegalArgumentException("Falta la clave"); return ficha(vigente(c, clave)); }
    private Object mandarFotos(Lead l, Cliente c, Propiedad p) {
        if (!p.estado.equals("ACTIVA")) throw new IllegalArgumentException("Esa propiedad ya no está disponible");
        List<String> us = fotos.paraEnviar(p.id, 3); if (us.isEmpty()) return Map.of("enviadas", 0, "nota", "No hay fotos para enviar: comparte el enlace de la ficha si lo tiene, o di que su asesor se las manda.");
        if (jdbc.queryForObject("select count(*) from salida where lead_id = ? and tipo = 'IMAGEN' and extra->>'clave' = ? and creada_en > ?", Long.class, l.id, p.clave, java.sql.Timestamp.from(d.reloj.ahora().minus(Duration.ofHours(1)))) > 0) return Map.of("enviadas", 0, "nota", "Ya se le mandaron hace un momento; no las repitas.");
        Salida s = null; for (String u : us) { Salida x = d.alCliente(l, c, "IMAGEN", s == null ? p.titulo + " · " + p.clave : "", "BOT", Map.of("url", u, "clave", p.clave), true); if (s == null) s = x; }
        bot.guardar(l, "BOT", "📷 " + us.size() + " foto(s) de " + p.clave, s.canal, null, s.id); salidas.flush();
        return Map.of("enviadas", us.size(), "nota", "Le llegan antes que tu mensaje.");
    }
    private Object buscar(Cliente c, JsonNode a) {
        String op = pide(a, "operacion", 10), tipo = s(a, "tipo", 40), zona = s(a, "zona", 80);
        BigDecimal n = a.path("presupuesto").isNumber() ? a.path("presupuesto").decimalValue() : null;
        BigDecimal max = n == null ? BigDecimal.valueOf(1_000_000_000_000L) : n.multiply(new BigDecimal("1.1"));
        List<Propiedad> todas = propiedades.opciones(op, BigDecimal.ZERO, max, c.prueba, PageRequest.of(0, 300)).stream()
                .filter(p -> tipo == null || Lectura.plano(p.tipo).contains(Lectura.plano(tipo).replaceAll("s$", ""))).toList();
        List<Propiedad> enZona = todas.stream().filter(p -> zona == null || Lectura.plano(p.zona + " " + p.titulo).contains(Lectura.plano(zona))).toList();
        if (enZona.isEmpty()) enZona = todas.stream().filter(p -> Lectura.plano(p.descripcion).contains(Lectura.plano(zona))).toList();       // la colonia a veces solo viene en la descripción
        List<Propiedad> cerca = enZona.stream().filter(p -> n == null || p.precio.compareTo(n.multiply(new BigDecimal("0.9"))) >= 0).limit(3).toList();
        String nota = "Van con lo que busca (hasta 10 % arriba o abajo del presupuesto).";
        if (cerca.isEmpty() && !enZona.isEmpty()) { cerca = enZona.stream().sorted(Comparator.comparing((Propiedad p) -> p.precio).reversed()).limit(3).toList(); nota = "En esa zona solo hay opciones más económicas."; }
        else if (cerca.isEmpty() && !todas.isEmpty()) { cerca = todas.stream().sorted(Comparator.comparing((Propiedad p) -> p.precio).reversed()).limit(3).toList(); nota = "En esa zona no hay; estas están en otras zonas. Dilo con claridad."; }
        else if (cerca.isEmpty()) nota = "No hay nada compatible en el inventario. No inventes: ofrece que su asesor busque más opciones.";
        return Map.of("propiedades", cerca.stream().map(p -> ficha(p, 350)).toList(), "nota", nota);
    }
    private Object disponibles(Cliente c) {
        ZonedDateTime t = d.reloj.mx();
        long guardia = guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().filter(g -> !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)).map(g -> asesores.findById(g.asesorId).orElseThrow())
                .filter(x -> x.prueba == c.prueba && x.recibe && x.estado.equals("ACTIVO")).count();
        return Map.of("oficina_abierta", Horario.abierto(t), "asesores_de_guardia", guardia, "nota", Horario.abierto(t) ? "" : "La oficina abre el " + Horario.cuandoAbre(t) + "; el cliente queda en la lista y se asigna al abrir. Tú sigues atendiéndolo.");
    }
    private Object repartir(Lead l) {
        if (l.reparto.equals("PENDIENTE")) { motor.asignar(l); d.evento(l, "REPARTO_IA", "La IA pidió el reparto", "IA"); }
        return asignacion(l);
    }
    private Map<String, Object> asignacion(Lead l) {
        String e = l.nivel != null && l.nivel.equals("DIRECCION") ? "Lo atiende dirección" : switch (l.reparto) {
            case "AVISADO" -> "Se propuso a un asesor; falta que acepte";
            case "ACEPTADO" -> "Un asesor aceptó y está por escribirle";
            case "ATENDIDO" -> "Un asesor ya le escribió";
            case "MANUAL" -> "La oficina lo está asignando";
            default -> Horario.abierto(d.reloj.mx()) ? "En espera de asesor" : "Se asigna cuando abra la oficina, el " + Horario.cuandoAbre(d.reloj.mx());
        };
        return Map.of("estado", e, "tiene_asesor", l.asesorId != null);
    }
    private Object reasignar(Lead l, Cliente c, String motivo) {
        Long antes = l.asesorId;
        d.evento(l, "PIDE_CAMBIO", motivo, "IA");
        motor.revisarAhora(l);
        boolean cambio = !Objects.equals(antes, l.asesorId);
        if (!cambio) d.alerta(l, "CAMBIO_ASESOR", c.nombre + " pide que lo atienda alguien más: " + motivo, true);
        return Map.of("reasignado", cambio, "nota", cambio ? "Se propuso a otro asesor; falta que acepte. No lo des por hecho." : "Dirección lo revisa; no prometas un asesor nuevo.");
    }
    private Object seguimiento(Lead l, JsonNode a) {
        LocalDateTime t;
        try { t = LocalDateTime.parse(pide(a, "fecha_hora", 25)); } catch (DateTimeParseException e) { throw new IllegalArgumentException("La fecha va como AAAA-MM-DDTHH:MM"); }
        Instant i = t.atZone(Horario.ZONA).toInstant(), ahora = d.reloj.ahora();
        if (!i.isAfter(ahora) || i.isAfter(ahora.plus(Duration.ofDays(365)))) throw new IllegalArgumentException("La fecha debe ser futura y dentro de un año");
        String nota = pide(a, "nota", 300);
        if (seguimientos.findByLeadIdOrderByParaElAsc(l.id).stream().noneMatch(x -> x.estado.equals("PENDIENTE") && x.paraEl.equals(i))) {
            Seguimiento s = new Seguimiento(); s.leadId = l.id; s.paraEl = i; s.nota = nota; s.autor = "IA"; s.creadoEn = ahora;
            seguimientos.save(s); d.evento(l, "SEGUIMIENTO", "Para el " + F.format(i.atZone(Horario.ZONA)) + ": " + nota, "IA");
        }
        return Map.of("agendado", F.format(i.atZone(Horario.ZONA)));
    }
    private Object horarios(Lead l, String fecha) {
        LocalDate f; try { f = LocalDate.parse(fecha); } catch (DateTimeParseException e) { throw new IllegalArgumentException("La fecha va como AAAA-MM-DD"); }
        LocalDate hoy = d.reloj.mx().toLocalDate();
        if (f.isBefore(hoy) || f.isAfter(hoy.plusDays(60))) throw new IllegalArgumentException("La fecha debe estar dentro de los próximos 60 días");
        if (l.asesorId == null) return Map.of("horas", List.of(), "nota", "Todavía no tiene asesor. Pregunta qué día y hora prefiere y registra la solicitud.");
        List<String> h = agenda.libres(l.asesorId, f).stream().map(LocalTime::toString).toList();
        return Map.of("horas", h, "nota", h.isEmpty() ? "Ese día no hay horas; ofrece otro día." : "Son opciones, no están apartadas: el asesor confirma.");
    }
    private Object visita(Lead l, Cliente c, JsonNode a) {
        String clave = s(a, "clave_propiedad", 40), pref = s(a, "preferencia", 200);
        if (clave != null) { Propiedad p = vigente(c, clave); if (!p.estado.equals("ACTIVA")) throw new IllegalArgumentException("Esa propiedad ya no está disponible"); bot.ligar(l, p); }
        String que = "Quiere visitar" + (clave == null ? "" : " " + clave) + (pref == null ? "" : ". Prefiere: " + pref);
        d.evento(l, "PIDE_VISITA", que, "IA"); d.alerta(l, "PIDE_VISITA", c.nombre + ": " + que, false);
        if (l.asesorId != null) aviso(l, c, que);
        return Map.of("solicitud_registrada", true, "confirmada", false, "nota", "Su asesor confirma día y hora. No la des por confirmada.");
    }
    private Object transferir(Lead l, Cliente c, String motivo, String detalle) {
        if (!List.of("PIDE_PERSONA", "QUEJA", "GERENCIA", "LEGAL", "NO_PUEDO_RESOLVER").contains(motivo)) throw new IllegalArgumentException("Motivo desconocido");
        d.evento(l, "A_PERSONA", motivo + ": " + detalle, "IA");
        if (List.of("QUEJA", "GERENCIA", "LEGAL").contains(motivo)) {
            if (l.reparto.equals("ATENDIDO")) d.alerta(l, "QUEJA", c.nombre + ": " + detalle, true); else motor.direccion(l, "QUEJA", c.nombre + ": " + detalle);
        } else {
            if (l.reparto.equals("PENDIENTE")) motor.asignar(l);
            d.alerta(l, "PIDE_ASESOR", c.nombre + ": " + detalle, false);
            if (l.asesorId != null) aviso(l, c, detalle);
        }
        return Map.of("transferido", true, "asignacion", asignacion(l), "nota", "Dile que una persona le escribirá por este medio, sin prometer hora.");
    }
    private Object resumir(Lead l, Cliente c, String resumen, String paso) {
        String t = resumen + "\nSiguiente paso: " + paso;
        boolean nuevo = l.resumen == null;
        l.resumen = t; d.evento(l, "RESUMEN", t, "IA");
        if (nuevo && l.asesorId != null) aviso(l, c, t);
        return Map.of("guardado", true);
    }
    private void aviso(Lead l, Cliente c, String t) {
        d.alAsesor(l, asesores.findById(l.asesorId).orElseThrow(), "INFORMATIVO", "resumen_cliente", List.of(c.nombre, t.replaceAll("\\s+", " ")), c.nombre + ": " + t, Map.of());
    }
    private static String s(JsonNode a, String k, int max) {
        String t = a.path(k).isString() ? a.path(k).asString().strip() : "";
        return t.isEmpty() || t.equalsIgnoreCase("null") ? null : t.substring(0, Math.min(max, t.length()));
    }
    private static String pide(JsonNode a, String k, int max) { String t = s(a, k, max); if (t == null) throw new IllegalArgumentException("Falta " + k); return t; }
}
