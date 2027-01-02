package com.jlprime.api.asistente;

import static com.jlprime.api.asistente.Caja.mapa;

import com.jlprime.api.asistente.Caja.Resultado;
import com.jlprime.api.bot.*;
import com.jlprime.api.calidad.Calidad;
import com.jlprime.api.coincidencia.Coincidencias;
import com.jlprime.api.reparto.*;
import com.jlprime.api.web.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Los reportes del asistente interno: los mismos cálculos que Salvia ya muestra en sus pantallas. Solo lee; el permiso lo revisa Caja antes de llegar aquí. */
@Component
public class Oficina {
    private static final int DIAS = 14, QUIETO = 7, LISTA = 12;
    private final JdbcTemplate jdbc; private final Reloj reloj; private final Direccion direccion; private final Operacion operacion; private final Estado estado; private final Calidad calidad; private final Coincidencias coincidencias; private final Reportes reportes; private final Prioridades prioridades;
    public Oficina(JdbcTemplate jdbc, Reloj reloj, Direccion direccion, Operacion operacion, Estado estado, Calidad calidad, Coincidencias coincidencias, Reportes reportes, Prioridades prioridades) { this.jdbc = jdbc; this.reloj = reloj; this.direccion = direccion; this.operacion = operacion; this.estado = estado; this.calidad = calidad; this.coincidencias = coincidencias; this.reportes = reportes; this.prioridades = prioridades; }

    private static String lista(List<String> xs) { return xs.isEmpty() ? "Ninguno." : xs.stream().limit(LISTA).map(t -> "• " + t).collect(Collectors.joining("\n")) + (xs.size() > LISTA ? "\n…y " + (xs.size() - LISTA) + " más en Salvia." : ""); }
    private Instant leido() { Timestamp t = jdbc.queryForObject("select max(visto_en) from espejo21 where tipo = 'Lead'", Timestamp.class); return t == null ? null : t.toInstant(); }
    private String fuente() { return "21Online, leído el " + Formato.momento(leido()); }
    /** El identificador de 21Online de esa persona; sin él no se contesta nada, nunca «los de todos». */
    private String miembro(Long asesor) { return jdbc.queryForList("select externo_id from asesor where id = ? and externo_id is not null", String.class, asesor).stream().findFirst().orElseThrow(() -> new IllegalArgumentException(OrigenSalvia.SIN_LIGA)); }
    private static String hace(Instant t, Instant ya) { Duration x = Duration.between(t, ya); return x.toHours() < 1 ? Math.max(1, x.toMinutes()) + " min" : x.toHours() < 48 ? x.toHours() + " h" : x.toDays() + " días"; }

    /** asesor null: toda la oficina. */
    Resultado pendientes(Long asesor) {
        if (leido() == null) throw new IllegalArgumentException(OrigenSalvia.SIN_LECTURA); Instant ya = reloj.ahora(); String yo = asesor == null ? null : miembro(asesor);
        List<Reportes.SinRespuesta> sin = reportes.sinRespuesta(ya.minus(Duration.ofDays(DIAS)), ya, yo).stream().sorted(Comparator.comparing(Reportes.SinRespuesta::llego).reversed()).toList();
        record Quieto(String cliente, String etapa, String asesor, Instant desde) { }
        List<Quieto> quietos = jdbc.query("select coalesce(nullif(btrim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), ''), 'Sin nombre'), coalesce(nullif(e.datos->>'Stage', ''), 'Nuevo'), m.datos->>'MemberFullName', coalesce(nullif(e.datos->>'ModificationTimestamp', ''), e.datos->>'OriginalEntryTimestamp')::timestamptz t from espejo21 e left join espejo21 m on m.tipo = 'Member' and m.llave = e.datos->>'AssignedMemberKey' "
            + "where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'Stage', '') not like 'Cerrado%' and (cast(? as text) is null or e.datos->>'AssignedMemberKey' = ?) and coalesce(nullif(e.datos->>'ModificationTimestamp', ''), e.datos->>'OriginalEntryTimestamp')::timestamptz < ? order by t desc", (r, i) -> new Quieto(r.getString(1), r.getString(2), r.getString(3), r.getTimestamp(4).toInstant()), yo, yo, Timestamp.from(ya.minus(Duration.ofDays(QUIETO))));
        List<String> a = sin.stream().map(c -> c.cliente() + " · " + c.canal() + " · hace " + hace(c.llego(), ya) + (yo == null ? " · " + Objects.requireNonNullElse(c.asesor(), "sin responsable") : "")).toList(), b = quietos.stream().map(q -> q.cliente() + " · " + q.etapa() + " · " + hace(q.desde(), ya) + " sin cambios" + (yo == null ? " · " + Objects.requireNonNullElse(q.asesor(), "sin responsable") : "")).toList();
        Map<String, Long> quien = yo != null ? Map.of() : Stream.concat(sin.stream().map(c -> Objects.requireNonNullElse(c.asesor(), "Sin responsable")), quietos.stream().map(q -> Objects.requireNonNullElse(q.asesor(), "Sin responsable"))).collect(Collectors.groupingBy(x -> x, Collectors.counting()));
        List<String> c = quien.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).map(e -> e.getKey() + ": " + e.getValue()).toList();
        String ojo = "Solo se ven los chats de WhatsApp, Instagram y Messenger: una llamada o una visita no aparecen. Sirve para revisar, no prueba una falta.";
        return new Resultado(mapa("periodo_sin_respuesta", "últimos " + DIAS + " días", "sin_respuesta_visible", sin.size(), "ejemplos_sin_respuesta", a.stream().limit(LISTA).toList(), "abiertos_sin_cambios_en_" + QUIETO + "_dias", quietos.size(), "ejemplos_sin_cambios", b.stream().limit(LISTA).toList(), "por_persona", c.stream().limit(30).toList(), "fuente", fuente(), "limite", ojo),
            "⏳ *Sin respuesta visible* (" + DIAS + " días): " + sin.size() + "\n" + lista(a) + "\n\n🗂️ *Abiertos sin cambios en " + QUIETO + " días o más*: " + quietos.size() + "\n" + lista(b) + (c.isEmpty() ? "" : "\n\n*Por persona, las dos listas juntas*\n" + lista(c)) + "\n\nℹ️ " + ojo + "\nFuente: " + fuente() + ".");
    }

    Resultado sinAsesor() {
        if (leido() == null) throw new IllegalArgumentException(OrigenSalvia.SIN_LECTURA);
        List<String> xs = jdbc.query("select coalesce(nullif(btrim(concat_ws(' ', datos->>'FirstName', datos->>'LastName')), ''), 'Sin nombre'), coalesce(nullif(datos->>'ContactMedium', ''), 'sin canal'), (datos->>'OriginalEntryTimestamp')::timestamptz t from espejo21 where tipo = 'Lead' and retirado_en is null and nullif(datos->>'AssignedMemberKey', '') is null and coalesce(datos->>'Stage', '') not like 'Cerrado%' order by t desc nulls last", (r, i) -> r.getString(1) + " · " + r.getString(2) + (r.getTimestamp(3) == null ? "" : " · entró " + Formato.momento(r.getTimestamp(3).toInstant())));
        return new Resultado(mapa("abiertos_sin_asesor", xs.size(), "ejemplos", xs.stream().limit(LISTA).toList(), "fuente", fuente()), xs.isEmpty() ? "✅ Todos los prospectos abiertos tienen asesor.\nFuente: " + fuente() + "." : "🙋 *Abiertos sin asesor*: " + xs.size() + "\n" + lista(xs) + "\n\nSe asignan en 21Online.\nFuente: " + fuente() + ".");
    }
    private static final List<String> PERSONAS = List.of("CLIENTE", "SIN_ASESOR");
    private static String renglon(Prioridades.Pendiente p, Instant ya) { return (p.nivel() == Prioridades.Nivel.URGENTE ? "🔴 " : p.nivel() == Prioridades.Nivel.ALTA ? "🟠 " : "⚪ ") + p.que() + Stream.of(p.quien(), p.asesor() == null ? null : "lo tiene " + p.asesor(), p.desde() == null ? null : "desde hace " + hace(p.desde(), ya), p.cierra() == null ? null : "contestar antes del " + Formato.momento(p.cierra())).filter(Objects::nonNull).map(x -> " · " + x).collect(Collectors.joining()) + (p.dice() == null ? "" : "\n   «" + Formato.corta(p.dice(), 110) + "»") + "\n   → " + p.hacer(); }
    /** sobre: CLIENTES, GUARDIAS o null para todo. Sin permiso de ver clientes no se cuenta ni que los hay. */
    Resultado prioridades(String sobre, boolean clientes) {
        Instant ya = reloj.ahora(); var xs = prioridades.lista().stream().filter(p -> clientes || !PERSONAS.contains(p.sobre())).filter(p -> "CLIENTES".equals(sobre) ? PERSONAS.contains(p.sobre()) : !"GUARDIAS".equals(sobre) || p.sobre().equals("GUARDIA")).toList();
        long urge = xs.stream().filter(p -> p.nivel() == Prioridades.Nivel.URGENTE).count(); String ojo = (sobre == null || sobre.equals("CLIENTES") ? "La intención se lee de sus palabras: puede fallar. Una llamada o una visita no se ven aquí. " : "") + (sobre == null || sobre.equals("GUARDIAS") ? "Las guardias son las capturadas en Salvia, a 7 días." : "");
        return new Resultado(mapa("al", Formato.momento(ya), "total", xs.size(), "urgentes", urge, "pendientes", xs.stream().limit(LISTA).map(p -> renglon(p, ya)).toList(), "limite", ojo), xs.isEmpty() ? "✅ Nada pendiente registrado. " + ojo : "🎯 *Prioridades*: " + xs.size() + ", " + urge + (urge == 1 ? " urgente" : " urgentes") + "\n\n" + lista(xs.stream().map(p -> renglon(p, ya)).toList()).replace("• ", "") + "\n\nℹ️ " + ojo.strip());
    }
    Resultado atencion(long solicitudes, boolean clientes) {
        List<Map<String, Object>> xs = new ArrayList<>(); List<String> t = new ArrayList<>();
        for (Operacion.Asunto a : operacion.asuntos()) { var c = a.cuantos(); long pide = c.getOrDefault(Operacion.Va.REQUIERE, 0L), falla = c.getOrDefault(Operacion.Va.FALLIDA, 0L), nose = c.getOrDefault(Operacion.Va.DESCONOCIDO, 0L); xs.add(mapa("asunto", a.nombre(), "nota", a.nota(), "cuantos", c)); if (pide + falla > 0) t.add("*" + a.nombre() + "*: " + Stream.of(pide > 0 ? pide + " por atender" : null, falla > 0 ? falla + " con falla" : null, nose > 0 ? nose + " sin comprobar" : null).filter(Objects::nonNull).collect(Collectors.joining(", ")) + ". " + a.nota()); }
        List<String> avisos = !clientes ? List.of() : jdbc.queryForList("select a.texto from alerta a left join lead l on l.id = a.lead_id left join cliente k on k.id = l.cliente_id where not a.resuelta and a.urgente and not coalesce(k.prueba, false) order by a.en desc limit 8", String.class).stream().map(x -> Formato.corta(x, 220)).toList(); if (solicitudes > 0) t.add("*Solicitudes del equipo*: " + solicitudes + " por revisar en Salvia");
        String al = Formato.momento(reloj.ahora());
        Resultado p = prioridades(null, clientes); return new Resultado(mapa("al", al, "prioridades", p.datos(), "asuntos", xs, "avisos_urgentes_recientes", avisos, "solicitudes_por_revisar", solicitudes, "fuente", "Salvia y la copia de 21Online"), p.texto() + "\n\n" + (t.isEmpty() ? "✅ Lo demás, sin nada urgente registrado." : "🚨 *También requiere atención*\n" + t.stream().map(x -> "• " + x).collect(Collectors.joining("\n"))) + (avisos.isEmpty() ? "" : "\n\n*Avisos urgentes más recientes*\n" + lista(avisos)) + "\n\nAl " + al + ". Lo que no está registrado en Salvia o 21Online no aparece aquí.");
    }

    private static String contra(Direccion.Cuenta c) { return "*" + c.total() + "*" + contra(c.total(), c.anterior()); }
    private static String contra(long hoy, Long antes) { return antes == null ? "" : " (antes " + antes + (antes == 0 ? "" : ", " + (hoy >= antes ? "+" : "") + Math.round(100.0 * (hoy - antes) / antes) + " %") + ")"; }
    @SuppressWarnings("unchecked") Resultado resumen(String por, LocalDate desde, LocalDate hasta, boolean personas) {
        String p = desde != null ? "rango" : por == null ? "dia" : por; var m = direccion.panorama(new Direccion.Pide(p, desde, desde != null && hasta == null ? desde : hasta, null, null, null)); var cs = (List<Direccion.Canal>) m.get("canales"); var eq = ((List<Direccion.Persona>) m.get("equipo")).stream().filter(x -> x.recibidos() > 0).toList(); var casas = (List<Direccion.Casa>) m.get("interes"); var as = (Map<String, Object>) m.get("asignaciones"); var inv = (Map<String, Object>) m.get("inventario");
        Timestamp de = Timestamp.from(((LocalDate) m.get("desde")).atStartOfDay(Horario.ZONA).toInstant()), a = Timestamp.from((Instant) m.get("hasta")); long visitas = jdbc.queryForObject("select count(*) from piloto_caso where not simulado and cita is not null and coalesce(cita->>'estado', '') <> 'CANCELADA' and coalesce(desde, creado_en) >= ? and coalesce(desde, creado_en) < ?", Long.class, de, a), citas = jdbc.queryForObject("select count(*) from cita c join lead l on l.id = c.lead_id join cliente k on k.id = l.cliente_id where not k.prueba and c.estado <> 'CANCELADA' and c.inicio >= ? and c.inicio < ?", Long.class, de, a);
        String tramo = switch (p) { case "dia" -> "hoy"; case "ayer" -> "ayer"; case "semana" -> "esta semana"; case "mes" -> "este mes"; case "mes_anterior" -> "el mes anterior"; default -> "del " + m.get("desde") + " al " + Objects.requireNonNullElse(hasta, desde); }, limite = "«Antes» es el mismo tramo del periodo anterior. Las citas son solo las agendadas en Salvia. 21Online no dice si ya se atendió a alguien.";
        var d = mapa("periodo", tramo, "desde", m.get("desde").toString(), "hasta", Formato.momento((Instant) m.get("hasta")), "prospectos", m.get("prospectos"), "clientes_nuevos", m.get("clientesNuevos"), "ya_tenian_registro", m.get("yaTenianRegistro"), "abiertos_ahora", m.get("abiertos"), "abiertos_sin_responsable", m.get("sinResponsable"), "por_canal", cs, "propiedades_mas_pedidas", casas, "asignaciones", as, "pidieron_visita_con_centurionsito", visitas, "citas_en_salvia", citas, "inventario", inv, "registros_desde", String.valueOf(m.get("registrosDesde")), "fuente", fuente(), "limite", limite); if (personas) d.put("por_persona", eq.stream().map(x -> mapa("nombre", x.nombre(), "recibidos", x.recibidos(), "abiertos", x.abiertos())).toList());
        return new Resultado(d, "📊 *Oficina, " + tramo + "*\nProspectos: " + contra((Direccion.Cuenta) m.get("prospectos")) + "\nClientes nuevos: " + contra((Direccion.Cuenta) m.get("clientesNuevos")) + "\nAbiertos ahora: " + m.get("abiertos") + ", sin responsable: " + m.get("sinResponsable") + "\nPidieron visita con Centurionsito: " + visitas + " · Citas en Salvia: " + citas
            + "\n\n*Por canal*\n" + lista(cs.stream().map(c -> c.canal() + ": " + c.total() + contra(c.total(), c.anterior())).toList()) + (personas ? "\n\n*Quién recibió más*\n" + lista(eq.stream().map(x -> x.nombre() + ": " + x.recibidos()).toList()) : "") + "\n\n*Propiedades más pedidas*\n" + lista(casas.stream().limit(5).map(c -> Objects.requireNonNullElse(c.titulo(), "Sin ficha en Salvia") + " (" + c.clave() + "): " + c.prospectos()).toList())
            + "\n\n*Reparto en 21Online*\n" + as.get("correctas") + " bien, " + as.get("incorrectas") + " con otra persona, " + as.get("sin_determinar") + " sin poder comprobar" + "\n\nℹ️ " + limite + "\nFuente: " + fuente() + ".");
    }

    /** Por qué le tocaba a alguien y qué pasó de verdad. Sin nombre: las que quedaron con otra persona. */
    Resultado asignaciones(String cliente, int dias) {
        String q = cliente == null ? null : Lectura.plano(cliente).strip(); Timestamp de = Timestamp.from(reloj.ahora().minus(Duration.ofDays(dias)));
        record Una(String cliente, Instant entro, String regla, String motivo, String toca, String inicial, String actual, Boolean acerto, String estado, String porque) { }
        List<Una> xs = jdbc.query("select coalesce(nullif(btrim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), ''), 'Sin nombre'), a.entro_en, a.regla, a.motivo, t.nombre, i.datos->>'MemberFullName', m.datos->>'MemberFullName', a.acerto, a.estado, a.porque from asignacion a left join espejo21 e on e.tipo = 'Lead' and e.llave = a.lead_key left join asesor t on t.id = a.asesor_id left join espejo21 i on i.tipo = 'Member' and i.llave = a.inicial_key left join espejo21 m on m.tipo = 'Member' and m.llave = a.actual_key where a.entro_en >= ? and a.estado <> 'CANCELADO' and (? or a.acerto is false) order by a.entro_en desc",
            (r, n) -> new Una(r.getString(1), r.getTimestamp(2).toInstant(), r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7), r.getObject(8, Boolean.class), r.getString(9), r.getString(10)), de, q != null).stream().filter(x -> q == null || Lectura.plano(x.cliente).contains(q)).toList();
        var datos = xs.stream().limit(q == null ? LISTA : 3).map(x -> mapa("cliente", x.cliente, "entro", Formato.momento(x.entro), "regla_que_correspondia", x.regla, "salvia_calculo_que_le_tocaba_a", x.toca, "motivo", x.motivo, "21online_lo_dio_a", x.inicial, "lo_tiene_ahora", x.actual, "comprobacion", x.acerto == null ? "no se pudo comprobar" : x.acerto ? "quedó con quien le tocaba" : "quedó con otra persona", "explicacion", x.porque)).toList();
        String cola = "\n\nSalvia solo calcula y compara: el cambio se hace en 21Online."; if (xs.isEmpty()) return new Resultado(mapa("encontradas", 0, "dias", dias), (q == null ? "No hay asignaciones comprobadas con otra persona en los últimos " + dias + " días." : "No encontré a ese cliente entre los que entraron en los últimos " + dias + " días.") + cola);
        return new Resultado(mapa("encontradas", xs.size(), "dias", dias, "casos", datos, "fuente", fuente()), q == null ? "🔀 *Quedaron con otra persona* (" + dias + " días): " + xs.size() + "\n" + lista(xs.stream().map(x -> x.cliente + ", " + Formato.momento(x.entro) + ": le tocaba a " + Objects.requireNonNullElse(x.toca, "nadie identificado") + " y lo tiene " + Objects.requireNonNullElse(x.actual, "nadie")).toList()) + cola
            : xs.stream().limit(3).map(x -> "🔀 *" + x.cliente + "* · " + Formato.momento(x.entro) + "\nRegla: " + Objects.requireNonNullElse(x.regla, "sin determinar") + "\nSalvia calculó: " + Objects.requireNonNullElse(x.toca, "sin determinar") + (x.motivo == null ? "" : " (" + x.motivo + ")") + "\n21Online lo dio a: " + Objects.requireNonNullElse(x.inicial, "no consta") + "\nLo tiene ahora: " + Objects.requireNonNullElse(x.actual, "nadie") + "\n" + (x.acerto == null ? "No se pudo comprobar si es correcto." : x.acerto ? "Quedó con quien le tocaba." : "⚠️ Quedó con otra persona: conviene revisarlo.")).collect(Collectors.joining("\n\n")) + cola);
    }

    Resultado calidad(String sobre, List<Origen.Casa> activas, boolean personas) {
        String cat = switch (sobre == null ? "TODO" : sobre) { case "PROPIEDADES" -> "PROPIEDAD"; case "CLIENTES" -> "CLIENTE"; case "PROSPECTOS" -> "PROSPECTO"; default -> ""; }; Instant al = calidad.revisada(); if (al == null) return new Resultado(mapa("revisado", false), "Todavía no se ha hecho la revisión de datos en Salvia: no puedo decir si hay problemas.");
        LocalDate hoy = reloj.mx().toLocalDate(); var xs = calidad.abiertas(cat).stream().filter(x -> personas || x.categoria().equals("PROPIEDAD")).toList(); boolean casas = cat.isEmpty() || cat.equals("PROPIEDAD"); List<String> viejas = !casas ? List.of() : activas.stream().filter(c -> c.alta() != null).sorted(Comparator.comparing(Origen.Casa::alta)).limit(8).map(c -> c.p().titulo + " (" + c.p().clave + "): " + Duration.between(c.alta().atStartOfDay(), hoy.atStartOfDay()).toDays() + " días").toList();
        return new Resultado(mapa("revisado", Formato.momento(al), "por_revisar", xs, "mas_tiempo_publicadas", viejas, "nota", "Son avisos para revisar, no errores confirmados. Repetido quiere decir «posible»."),
            "🧹 *Datos por revisar*\n" + (xs.isEmpty() ? "Nada abierto." : xs.stream().limit(15).map(x -> "• " + x.que() + ": " + x.total() + (cat.isEmpty() || x.ejemplos().isEmpty() ? "" : "\n   " + Formato.corta(x.ejemplos().getFirst(), 160))).collect(Collectors.joining("\n"))) + (viejas.isEmpty() ? "" : "\n\n*Más tiempo publicadas*\n" + lista(viejas)) + "\n\nRevisado el " + Formato.momento(al) + ". Son avisos para revisar, no errores confirmados.");
    }

    /** suyos: los prospectos que 21Online tiene hoy a su nombre; null, toda la oficina. Lo que Salvia crea suyo y 21Online no, no sale. */
    Resultado coincidencias(Origen.Casa casa, Long asesor, Set<Long> suyos) {
        var r = coincidencias.deLaPropiedad(casa.p().id, false, asesor); var xs = r.cumplen().stream().filter(c -> suyos == null || suyos.contains(c.leadId())).toList(); boolean todos = suyos == null;
        return new Resultado(mapa("propiedad", casa.p().clave, "coinciden", xs.stream().map(c -> mapa("cliente", c.cliente(), "asesor", todos ? c.asesora() : null, "busca", c.busca(), "falta_preguntar", c.faltan(), "vigencia", c.vigencia())).toList(), "nota", "Es una comparación con lo que dijeron buscar; hay que confirmarlo con cada cliente."),
            (xs.isEmpty() ? "No encontré " + (todos ? "clientes" : "clientes tuyos") + " que busquen algo como la " + casa.p().clave + ". Solo se compara con lo que consta que buscan." : "🎯 *Podría interesarles la " + casa.p().clave + "*\n" + lista(xs.stream().map(c -> "*" + c.cliente() + "*: " + c.busca() + (todos && c.asesora() != null ? " · " + c.asesora() : "") + (c.vigencia().equals("ANTIGUA") ? " · búsqueda antigua" : "")).toList()) + "\n\nConfírmalo con cada cliente antes de ofrecerla."));
    }
    /** claves: las propiedades que esa persona puede ver. */
    Resultado coincidencias(Origen.Prospecto p, Set<String> claves, boolean precios) {
        var r = coincidencias.delCliente(p.id(), false); if (r.busca() == null) return new Resultado(mapa("cliente", p.cliente(), "busca", null), "No consta qué busca " + p.cliente() + ": pregúntale tipo, zona y presupuesto.");
        var hay = r.cumplen().stream().filter(c -> claves.contains(c.clave())).toList();
        return new Resultado(mapa("cliente", p.cliente(), "busca", r.busca(), "falta_preguntar", r.preguntar(), "coinciden", hay.stream().map(c -> mapa("clave", c.clave(), "titulo", c.titulo(), "zona", c.zona(), "precio", precios ? Formato.dinero(c.precio(), c.moneda()) : null)).toList()),
            "🎯 *" + p.cliente() + "* busca " + r.busca() + "\n" + (hay.isEmpty() ? "Ninguna publicada cumple todo." : lista(hay.stream().map(c -> c.titulo() + " (" + c.clave() + ")" + (precios ? ", " + Formato.dinero(c.precio(), c.moneda()) : "")).toList())) + (r.preguntar().isEmpty() ? "" : "\n\nFalta preguntarle: " + String.join(", ", r.preguntar())));
    }

    @SuppressWarnings("unchecked") Resultado estado() {
        var m = estado.leer(); var ps = (List<Estado.Pieza>) m.get("piezas"); var ia = (Estado.Ia) m.get("ia"); var api = (Estado.Consumo) m.get("consumo21"); Timestamp dia = Timestamp.from(reloj.ahora().minus(Duration.ofDays(1)));
        var bot = jdbc.queryForMap("select count(distinct m.caso_id) filter (where m.autor = 'CLIENTE') clientes_que_escribieron, count(*) filter (where m.autor = 'BOT') respuestas_de_centurionsito, count(*) filter (where m.autor = 'PERSONA') respuestas_de_personas from piloto_mensaje m join piloto_caso c on c.id = m.caso_id where not c.simulado and m.en >= ?", dia);
        List<String> mal = ps.stream().filter(p -> !List.of(Estado.Como.CONECTADO, Estado.Como.APAGADO).contains(p.estado())).map(p -> p.nombre() + ": " + p.estado().name().toLowerCase().replace('_', ' ') + (p.accion() == null ? "" : ". " + p.accion())).toList();
        return new Resultado(mapa("conexiones", ps.stream().map(p -> mapa("nombre", p.nombre(), "estado", p.estado(), "detalle", p.detalle(), "ultimo_exito", p.bien() == null ? null : Formato.momento(p.bien()))).toList(), "centurionsito_comercial_24h", bot, "ia_usd", ia, "api_21online_mes", mapa("van", api.van(), "tope", api.tope())),
            "🩺 *Estado de Salvia*\nConexiones bien: " + ps.stream().filter(p -> p.estado() == Estado.Como.CONECTADO).count() + " · apagadas a propósito: " + ps.stream().filter(p -> p.estado() == Estado.Como.APAGADO).count() + (mal.isEmpty() ? "\nNinguna pide atención." : "\n\n*Por revisar*\n" + lista(mal)) + "\n\n*Centurionsito comercial, 24 horas*\nClientes que escribieron: " + bot.get("clientes_que_escribieron") + "\nRespuestas suyas: " + bot.get("respuestas_de_centurionsito") + " · de personas: " + bot.get("respuestas_de_personas")
            + "\n\n*Gasto de IA*\nHoy $" + usd(ia.hoy()) + " de $" + usd(ia.topeDia()) + " USD · este mes $" + usd(ia.mes()) + " de $" + usd(ia.topeMes()) + " USD\n\n*API de 21Online*: " + api.van() + " de " + api.tope() + " consultas del mes");
    }
    private static String usd(BigDecimal x) { return x == null ? "0.00" : x.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(); }
}
