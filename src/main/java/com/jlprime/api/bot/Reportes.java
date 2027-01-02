package com.jlprime.api.bot;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** Los reportes a dirección de las 9:00 (la noche) y las 20:30 (las 24 horas), con el texto del sistema anterior. Las cifras salen de la base, con o sin IA; el pedido a mano sí lo puede redactar la IA. */
@Component
public class Reportes {
    private static final LocalTime MANANA = LocalTime.of(9, 0), NOCHE = LocalTime.of(20, 30);
    private static final DateTimeFormatter CORTE = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final Map<String, String> CANALES = Map.of("WHATSAPP", "WhatsApp", "FACEBOOK", "Facebook", "INSTAGRAM", "Instagram", "FORMULARIO", "Formulario de Meta", "LLAMADA", "Llamada", "PORTAL", "Portal", "OFICINA", "Oficina", "OTRO", "Otro");
    private static final String FIRMA = "\n\nCENTURY 21 JL Prime · reporte automático";
    /** Un cliente de la jornada. atendido = primer mensaje de su asesor antes del corte; medible: se ve su conversación, así que «sin mensaje» es cierto. */
    private record Caso(long id, String cliente, String canal, boolean cerrado, String asesor, Instant llego, Instant atendido, long asesores, boolean de21, boolean medible, String miembro) { }
    private record Jornada(List<Caso> casos, long faltas) {
        List<Caso> atendidos() { return casos.stream().filter(c -> c.atendido != null).toList(); }
        long medibles() { return casos.stream().filter(Caso::medible).count(); }
        String porcentaje() { return medibles() == 0 ? "—" : Math.round(100.0 * atendidos().size() / medibles()) + " %"; }
        String canales() { return texto(casos.stream().collect(Collectors.groupingBy(c -> CANALES.getOrDefault(c.canal, c.canal), TreeMap::new, Collectors.counting())), "", ""); }
    }
    /** El mismo contenido para guardar y para la plantilla de WhatsApp. */
    private record Escrito(String plantilla, List<String> datos, String texto, Map<String, Object> cifras, List<Long> casos) { }

    private final Repos.Reportes reportes; private final Repos.Salidas salidas; private final OpenAi ia; private final Datos d; private final JdbcTemplate jdbc; private final ObjectMapper json; private final TransactionTemplate tx; private final Config.Whatsapp wa; private final com.jlprime.api.piloto.Permiso permiso;
    public Reportes(Repos.Reportes reportes, Repos.Salidas salidas, OpenAi ia, Datos d, JdbcTemplate jdbc, ObjectMapper json, TransactionTemplate tx, Config cfg, com.jlprime.api.piloto.Permiso permiso) {
        this.permiso = permiso;
        this.reportes = reportes; this.salidas = salidas; this.ia = ia; this.d = d; this.jdbc = jdbc; this.json = json; this.tx = tx; this.wa = cfg.whatsapp();
    }

    /** Si la app estaba dormida a la hora, lo hace al despertar. El de las 9:00 espera hasta las 9:10 a que termine el reparto. */
    public void vuelta() {
        ZonedDateTime t = d.reloj.mx(); LocalDate hoy = t.toLocalDate();
        LocalDateTime ayer = hoy.minusDays(1).atTime(NOCHE);
        if (!t.toLocalTime().isBefore(MANANA) && !reportes.existsByTipoAndDia("MANANA", hoy) && (Horario.cerrado(hoy) || !t.toLocalTime().isBefore(Horario.RELOJ_NOCHE) || !faltaRepartir(ayer, hoy.atTime(MANANA)))) corte("MANANA", hoy, ayer, hoy.atTime(MANANA));
        if (!t.toLocalTime().isBefore(NOCHE) && !reportes.existsByTipoAndDia("NOCHE", hoy)) corte("NOCHE", hoy, ayer, hoy.atTime(NOCHE));
    }
    private void corte(String tipo, LocalDate hoy, LocalDateTime de, LocalDateTime a) {
        try { tx.executeWithoutResult(s -> {
            Escrito e = tipo.equals("MANANA") ? noche(hoy, de, a) : dia(de, a);
            e = agrega(agrega(e, "WhatsApp de la oficina (asistente comercial)", institucional(ts(de), ts(a))), "De la visita al cierre", cierre(ts(de), ts(a)));
            Reporte r = nuevo(tipo, de, a); r.texto = e.texto; r.cifras = e.cifras; r.casos = e.casos;
            long perdidos = n("select count(*) from entrada where clase = 'MENSAJE' and estado <> 'HECHA' and recibida_en >= ? and recibida_en < ?", ts(de), ts(a));
            boolean piloto = !wa.solo().isEmpty();
            r.cobertura = (piloto ? "Piloto: solo cuenta lo que llega del número de prueba; los canales de la oficina todavía no están conectados aquí." : "Cuenta lo que entró a 21Online y a este sistema. La atención se mide solo donde se ve la conversación.")
                    + (wa.listo() ? "" : " WhatsApp está desconectado: faltan datos.") + (perdidos > 0 ? " Hay " + perdidos + " mensaje(s) sin procesar: faltan datos." : "");
            boolean tarde = d.reloj.mx().toLocalDateTime().isAfter(a.plusHours(2));
            r.nota = Horario.cerrado(hoy) && tipo.equals("MANANA") ? "No se envió: día cerrado" : tarde ? "No se envió: se generó más de dos horas después del corte" : null;
            reportes.saveAndFlush(r);
            if (r.nota == null) enviar(r, e, piloto ? " · piloto" : perdidos > 0 ? " · datos incompletos" : "");
        }); } catch (DataIntegrityViolationException e) { }          // otra copia de la app ya lo hizo
    }
    private static Escrito agrega(Escrito e, String titulo, Map<String, Object> mas) {
        if (mas.isEmpty()) return e;
        String t = "\n\n" + titulo + "\n" + llano(mas); var m = new LinkedHashMap<>(e.cifras); m.putAll(mas);
        return new Escrito(e.plantilla, e.datos, e.texto.endsWith(FIRMA) ? e.texto.substring(0, e.texto.length() - FIRMA.length()) + t + FIRMA : e.texto + t, m, e.casos);
    }
    /** Casos que pasaron el tiempo máximo de su etapa (hoy) y lo que se firmó en el periodo. Vacío si no hay nada. */
    private Map<String, Object> cierre(Timestamp x, Timestamp y) {
        String real = "select count(*) from lead l join cliente c on c.id = l.cliente_id and not c.prueba where "; var m = new LinkedHashMap<String, Object>();
        for (String[] k : new String[][]{{"VISITA", "dias_visita", "Visita"}, {"PROPUESTA", "dias_propuesta", "Propuesta"}, {"NEGOCIACION", "dias_negociacion", "Negociación"}})
            m.put("Detenidos en " + k[2] + " (más de " + d.numero(k[1]) + " días)", n(real + "l.etapa = ? and l.etapa_en < ?", k[0], Timestamp.from(d.reloj.ahora().minus(Duration.ofDays(d.numero(k[1]))))));
        m.put("Cerrados ganados", n(real + "l.etapa = 'GANADO' and l.tipo not in ('VENDEDOR','ARRENDADOR') and l.etapa_en >= ? and l.etapa_en < ?", x, y)); m.put("Captaciones firmadas", n(real + "l.etapa = 'GANADO' and l.tipo in ('VENDEDOR','ARRENDADOR') and l.etapa_en >= ? and l.etapa_en < ?", x, y));
        m.values().removeIf(v -> v.equals(0L)); return m;
    }
    /** Una salida por reporte y teléfono. Dentro de las 24 horas va como texto; fuera, con la plantilla aprobada. */
    private void enviar(Reporte r, Escrito e, String marca) {
        Collection<String> van = destinos(false);
        if (van.isEmpty()) { r.nota = "No se envió: falta el WhatsApp de Dirección en Ajustes"; return; }
        List<String> datos = new ArrayList<>(e.datos); datos.set(0, datos.getFirst() + marca);
        String cuerpo = e.texto.replaceFirst(Pattern.quote(e.datos.getFirst()), Matcher.quoteReplacement(datos.getFirst()));
        for (String tel : van) aDireccion(tel, "REPORTE", r.id, e.plantilla, datos, cuerpo);
    }
    /** Fallas que dejan sin servicio a los clientes. No esperan a que abra la oficina. */
    private static final Set<String> TECNICAS = Set.of("ASISTENTE_DETENIDO", "IA_POR_TOPAR", "MENSAJE_SIN_PROCESAR", "RED_SIN_PROCESAR", "REDES_SIN_LLAVE", "ROBOT_DETENIDO", "ROBOT_EN_PAUSA", "ROBOT_SIN_CONEXION", "ROBOT_SIN_SESION", "WHATSAPP_SIN_LLAVE");
    private Collection<String> destinos(boolean tecnica) { return tecnica && !d.ajuste("alertas_tecnicas_telefonos").equals("-") ? destinos("alertas_tecnicas_telefonos") : destinos("reportes_telefonos"); }
    private Collection<String> destinos(String ajuste) { return !wa.solo().isEmpty() ? wa.solo() : new LinkedHashSet<>(Arrays.stream(d.ajuste(ajuste).split("[,\\s]+")).filter(x -> x.matches("\\d{10}")).toList()); }
    /** Cada minuto: las alertas urgentes nuevas, juntas en un solo mensaje y como mucho uno cada cinco minutos. Siguen en el CRM hasta que alguien las resuelva. */
    public void alertas() {
        tx.executeWithoutResult(s -> {
            d.cerrojo(); if (ia.ahorro()) d.alertaDelDia("IA_POR_TOPAR", "OpenAI ya lleva 80 % de su gasto autorizado (hoy " + ia.gastoHoy().setScale(2, java.math.RoundingMode.HALF_UP) + " de " + ia.topeDia() + " USD; en el mes " + ia.gastoMes().setScale(2, java.math.RoundingMode.HALF_UP) + " de " + ia.topeMes() + "). Al llegar al tope el asistente deja de contestar y pasa a una persona.");
            boolean abierto = Horario.abierto(d.reloj.mx()), ya = d.ajuste("alertas_tecnicas").equals("si"); if (!abierto && !ya) return;        // de noche solo salen las técnicas; las demás esperan en el CRM y a las 9:00 van juntas las que sigan abiertas
            Timestamp ahora = Timestamp.from(d.reloj.ahora());
            List<Map<String, Object>> nuevas = jdbc.queryForList("select a.id, a.tipo, a.texto, c.nombre from alerta a left join lead l on l.id = a.lead_id left join cliente c on c.id = l.cliente_id where a.urgente and not a.resuelta and a.avisada_en is null and a.tipo <> 'ALERTA_NO_SALIO' and not coalesce(c.prueba, false) order by a.id");
            if (!abierto) nuevas = nuevas.stream().filter(x -> TECNICAS.contains(x.get("tipo"))).toList();
            if (nuevas.isEmpty()) return;
            if (!(destinos(false).isEmpty() && destinos(true).isEmpty())) if (n("select count(*) from salida where uso = 'ALERTA' and creada_en > ?", Timestamp.from(d.reloj.ahora().minus(Duration.ofMinutes(5)))) > 0) return;
            var lotes = destinos(false).equals(destinos(true)) ? List.of(nuevas) : nuevas.stream().collect(Collectors.partitioningBy(x -> TECNICAS.contains(x.get("tipo")))).values();
            for (var lote : lotes) if (!lote.isEmpty()) avisar(lote);
            for (Map<String, Object> x : nuevas) jdbc.update("update alerta set avisada_en = ? where id = ?", ahora, x.get("id"));
        });
    }
    private void avisar(List<Map<String, Object>> nuevas) {
                String lista = nuevas.stream().limit(6).map(x -> { String t = String.valueOf(x.get("texto")).replaceAll("\\s+", " "), quien = (String) x.get("nombre"); t = quien == null || t.contains(quien) ? t : quien + ": " + t; return t.length() > 140 ? t.substring(0, 139) + "…" : t; }).collect(Collectors.joining(" · ")) + (nuevas.size() > 6 ? " · y " + (nuevas.size() - 6) + " más" : "");
                for (String tel : destinos(TECNICAS.contains(nuevas.getFirst().get("tipo")))) aDireccion(tel, "ALERTA", null, "alerta_direccion", List.of(String.valueOf(nuevas.size()), lista), "⚠️ Incidencias por atender: " + nuevas.size() + "\n\n" + lista + "\n\nRevísalas en Alertas, dentro del CRM.\n\nCENTURY 21 JL Prime");
    }
    private void aDireccion(String tel, String uso, Long reporte, String plantilla, List<String> datos, String cuerpo) {
            boolean abierta = n("select count(*) from cliente where telefono = ? and ultimo_entrante_en > ?", tel, Timestamp.from(d.reloj.ahora().minus(Duration.ofHours(24)))) > 0;
            Salida s = new Salida(); s.para = "DIRECCION"; s.telefono = tel; s.uso = uso; s.reporteId = reporte; s.automatica = true; s.tipo = abierta ? "TEXTO" : "PLANTILLA";
            s.cuerpo = cuerpo; s.extra = Map.of("plantilla", plantilla, "parametros", datos);
            s.creadaEn = s.noAntes = d.reloj.ahora(); s.venceEn = s.creadaEn.plus(Duration.ofHours(2)); salidas.save(s);
    }

    // ---------- Los dos formatos originales ----------
    private Escrito dia(LocalDateTime de, LocalDateTime a) {
        Jornada j = jornada(de, a), ayer = jornada(de.minusDays(1), a.minusDays(1));
        Map<String, List<Double>> por = new TreeMap<>();
        for (Caso c : j.atendidos()) por.computeIfAbsent(c.asesor == null ? "?" : corto(c.asesor), k -> new ArrayList<>()).add(minutos(c));
        OptionalDouble medio = por.values().stream().flatMap(List::stream).mapToDouble(x -> x).average();
        String rapida = por.entrySet().stream().map(x -> Map.entry(x.getKey(), x.getValue().stream().mapToDouble(y -> y).average().orElseThrow())).min(Map.Entry.comparingByValue()).map(x -> x.getKey() + " (" + Math.round(x.getValue()) + " min)").orElse("—");
        List<Caso> sin = j.casos.stream().filter(c -> c.medible && c.atendido == null && !c.cerrado).toList();
        String faltan = sin.isEmpty() ? "ninguno" : sin.stream().limit(3).map(c -> (c.cliente.length() > 20 ? c.cliente.substring(0, 20) : c.cliente) + " (" + (c.asesor == null ? "en reparto" : c.asesor.split(" ")[0]) + ")").collect(Collectors.joining(", ")) + (sin.size() > 3 ? " y " + (sin.size() - 3) + " más" : "");
        long relevos = j.casos.stream().mapToLong(c -> Math.max(0, c.asesores - 1)).sum();
        List<String> x = List.of(periodo(de, a), j.casos.size() + (j.casos.isEmpty() ? "" : " (" + j.canales() + ")"), j.atendidos().size() + (j.medibles() < j.casos.size() ? " de " + j.medibles() + " que se pueden comprobar" : "") + " (" + j.porcentaje() + ")", ayer.porcentaje(),
                medio.isEmpty() ? "—" : Math.round(medio.getAsDouble()) + " min en promedio", "" + relevos, "" + j.faltas, faltan, rapida);
        String t = "📊 Reporte del día · " + x.get(0) + "\n\nClientes recibidos: " + x.get(1) + "\nAtendidos por la Bandeja: " + x.get(2) + " · ayer " + x.get(3) + "\nPrimer mensaje al cliente: " + x.get(4)
                + "\nRelevos: " + x.get(5) + " · Faltas: " + x.get(6) + "\nSin mensaje todavía: " + x.get(7) + "\nRespuesta más rápida: " + x.get(8) + FIRMA;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Clientes recibidos", (long) j.casos.size()); m.put("Atendidos", (long) j.atendidos().size()); m.put("Atención", j.porcentaje()); m.put("Atención de ayer", ayer.porcentaje()); m.put("Sin mensaje todavía", (long) sin.size()); m.put("Relevos", relevos); m.put("Faltas", j.faltas);
        return new Escrito("reporte_dia_v2", x, t, m, ids(j));
    }
    private Escrito noche(LocalDate hoy, LocalDateTime de, LocalDateTime a) {
        Jornada j = jornada(de, a); Map<String, Map<String, Long>> van = new HashMap<>(); long repartidos = 0;
        for (Caso c : j.casos) {        // con quién quedó primero: después puede haber relevos
            if (c.de21) { if (c.asesor != null) { repartidos++; van.computeIfAbsent("21ONLINE", k -> new TreeMap<>()).merge(corto(c.asesor), 1L, Long::sum); } continue; }
            List<String[]> e = jdbc.query("select e.detalle, s.nombre from lead_evento e join asesor s on s.id = e.asesor_id where e.lead_id = ? and e.tipo = 'ASIGNADO' order by e.id limit 1", (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, c.id);
            if (e.isEmpty()) continue;
            String nivel = e.getFirst()[0].split(" ")[0]; repartidos++;
            van.computeIfAbsent(nivel.equals("GUARDIA") || nivel.equals("MENOS_CLIENTES") ? nivel : "SUYO", k -> new TreeMap<>()).merge(corto(e.getFirst()[1]), 1L, Long::sum);
        }
        List<String> turno = jdbc.queryForList("select s.nombre from guardia g join asesor s on s.id = g.asesor_id and not s.prueba where g.fecha = ? order by g.inicio, g.id", String.class, hoy).stream().map(Reportes::corto).distinct().toList();
        String g = van.containsKey("GUARDIA") ? texto(van.get("GUARDIA"), "(", ")") : !turno.isEmpty() ? "ninguno por Salvia (en turno: " + String.join(", ", turno) + ")" : d.calendarioCargado(false) ? "sin guardia en el calendario" : "Calendario no disponible";
        if (van.containsKey("MENOS_CLIENTES")) g += " · a quien tiene menos clientes: " + texto(van.get("MENOS_CLIENTES"), "(", ")");
        if (van.containsKey("SUYO")) g += " · a su asesor o captador: " + texto(van.get("SUYO"), "(", ")");
        if (van.containsKey("21ONLINE")) g += " · 21Online los dio a: " + texto(van.get("21ONLINE"), "(", ")");
        long faltan = j.casos.size() - repartidos;
        if (faltan > 0) { g += " · por asignar: " + faltan; d.alertaDelDia("NOCHE_SIN_ASIGNAR", "Clientes de anoche todavía sin asesor: " + faltan + ". Asígnenlos a mano."); }
        List<String> x = List.of(periodo(de, a), "" + j.casos.size(), j.casos.isEmpty() ? "sin canales" : j.canales(), g);
        String t = "🌙 Reporte de la noche · " + x.get(0) + "\n\nLlegaron " + x.get(1) + " clientes (" + x.get(2) + ").\nA las 9:00 se repartieron entre las guardias del día: " + g + ".\nCada guardia tiene 10 minutos por cliente a partir de las 9:10." + FIRMA;
        Map<String, Object> m = new LinkedHashMap<>(); m.put("Clientes de la noche", (long) j.casos.size()); m.put("Repartidos", repartidos); m.put("Por asignar", faltan);
        return new Escrito("reporte_noche_v3", x, t, m, ids(j));
    }
    private Jornada jornada(LocalDateTime de, LocalDateTime a) {
        List<Caso> cs = jdbc.query("""
                select l.id, c.nombre, l.canal, l.etapa in ('GANADO','PERDIDO') cerrado, s.nombre asesor, l.llego_en, (select min(e.en) from lead_evento e where e.lead_id = l.id and e.tipo = 'ATENDIDO' and e.en >= l.llego_en and e.en < ?) atendido,
                  (select count(distinct e.asesor_id) from lead_evento e where e.lead_id = l.id and e.tipo = 'ASIGNADO' and e.en < ?) asesores
                from lead l join cliente c on c.id = l.cliente_id and not c.prueba left join asesor s on s.id = l.asesor_id where l.llego_en >= ? and l.llego_en < ? and l.externo_id is null and l.etapa <> 'OTRO' order by l.llego_en, l.id""",
                (rs, i) -> new Caso(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(), rs.getLong(8), false, true, null), ts(a), ts(a), ts(de), ts(a));
        cs = new ArrayList<>(cs); cs.addAll(de21(ts(de), ts(a), null));
        return new Jornada(cs, n("select count(*) from falta f join asesor s on s.id = f.asesor_id and not s.prueba where f.cuenta and not f.quitada and f.en >= ? and f.en < ?", ts(de), ts(a)));
    }
    /** Los que entraron a 21Online. En Instagram hay mensajes que no se sabe si los mandó una persona: con esos no se afirma que nadie contestó. */
    private List<Caso> de21(Timestamp x, Timestamp y, String miembro) {
        return jdbc.query("""
                select coalesce((select l.id from lead l where l.externo_id = e.llave), 0) id, coalesce(nullif(btrim(concat_ws(' ', e.datos->>'FirstName', e.datos->>'LastName')), ''), 'Sin nombre') cliente, coalesce(nullif(e.datos->>'ContactMedium', ''), 'Sin dato') canal, coalesce(e.datos->>'Stage', '') like 'Cerrado%' cerrado,
                  (select m.datos->>'MemberFullName' from espejo21 m where m.tipo = 'Member' and m.llave = e.datos->>'AssignedMemberKey') asesor, z.llego, least(w.persona, r.persona) atendido, 1 + (select count(*) from espejo21_cambio k where k.tipo = 'Lead' and k.llave = e.llave and k.campo = 'RESPONSABLE' and nullif(k.antes, '') is not null and k.visto_en < ?) asesores,
                  least(w.persona, r.persona) is not null or coalesce(w.hay, false) or coalesce(r.hay and not r.duda, false) medible, e.datos->>'AssignedMemberKey' miembro
                from espejo21 e cross join lateral (select (e.datos->>'OriginalEntryTimestamp')::timestamptz llego) z
                left join lateral (select count(*) > 0 hay, min(p.en) filter (where p.autor = 'PERSONA') persona from piloto_mensaje p join piloto_caso c on c.id = p.caso_id and not c.simulado where right(c.telefono, 10) = any(e.telefonos) and p.en >= z.llego - interval '2 minutes' and p.en < ?) w on true
                left join lateral (select count(*) > 0 hay, coalesce(bool_or(q.autor = 'DUDA'), false) duda, min(q.en) filter (where q.autor = 'PERSONA') persona from canal_mensaje q join canal_conversacion c on c.id = q.conversacion where c.lead_key = e.llave and q.en >= z.llego - interval '2 minutes' and q.en < ?) r on true
                where e.tipo = 'Lead' and e.retirado_en is null and coalesce(e.datos->>'ContactMedium', '') <> 'Manual' and z.llego >= ? and z.llego < ? and not coalesce(right(?, 10) = any(e.telefonos), false) and (cast(? as text) is null or e.datos->>'AssignedMemberKey' = ?) order by z.llego, e.llave""",
                (rs, i) -> new Caso(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(), rs.getLong(8), true, rs.getBoolean(9), rs.getString(10)), y, y, y, x, y, permiso.telefono(), miembro, miembro);
    }
    /** miembro: el identificador de 21Online de quien lo tiene; null, todos. */
    public record SinRespuesta(String cliente, String canal, String asesor, String miembro, Instant llego) { }
    /** Abiertos en los que se ve la conversación y no consta que una persona haya contestado. Una llamada o una visita no se ven. */
    public List<SinRespuesta> sinRespuesta(Instant de, Instant a, String miembro) { return de21(Timestamp.from(de), Timestamp.from(a), miembro).stream().filter(c -> c.medible && !c.cerrado && c.atendido == null).map(c -> new SinRespuesta(c.cliente, c.canal, c.asesor, c.miembro, c.llego)).toList(); }
    /** Como antes: a quien escribió con la oficina cerrada se le cuenta desde las 9:10 en que se reparte, no desde que escribió. */
    private static double minutos(Caso c) {
        ZonedDateTime t = c.llego.atZone(Horario.ZONA);
        if (!Horario.abierto(t) || t.toLocalTime().isBefore(Horario.RELOJ_NOCHE)) {
            LocalDate dia = t.toLocalTime().isBefore(Horario.RELOJ_NOCHE) ? t.toLocalDate() : t.toLocalDate().plusDays(1); while (Horario.cerrado(dia)) dia = dia.plusDays(1);
            t = dia.atTime(Horario.RELOJ_NOCHE).atZone(Horario.ZONA);
        }
        return Math.max(0, Duration.between(t.toInstant(), c.atendido).toSeconds() / 60.0);
    }
    private boolean faltaRepartir(LocalDateTime de, LocalDateTime a) { return n("select count(*) from lead l join cliente c on c.id = l.cliente_id and not c.prueba where l.reparto = 'PENDIENTE' and l.etapa not in ('OTRO','GANADO','PERDIDO') and l.llego_en >= ? and l.llego_en < ?", ts(de), ts(a)) > 0; }
    private static List<Long> ids(Jornada j) { return j.casos.stream().map(Caso::id).filter(x -> x > 0).toList(); }
    private static String corto(String n) { String[] p = n.strip().split("\\s+"); return p.length > 1 ? p[0] + " " + p[1] : p[0]; }
    private static String periodo(LocalDateTime de, LocalDateTime a) { return CORTE.format(de) + " a " + CORTE.format(a); }
    private static String texto(Map<String, Long> m, String abre, String cierra) { return m.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).map(x -> x.getKey() + " " + abre + x.getValue() + cierra).collect(Collectors.joining(", ")); }
    private static Timestamp ts(LocalDateTime t) { return Timestamp.from(t.atZone(Horario.ZONA).toInstant()); }

    // ---------- El pedido a mano: solo se guarda, no se envía ----------
    public Reporte ahora() {
        ZonedDateTime t = d.reloj.mx(); Reporte r = nuevo("MANUAL", t.toLocalDate().atStartOfDay(), t.toLocalDateTime()); r.cifras = cifras(r.desde, r.hasta);
        String x = redactar(r.cifras); r.conIa = x != null; r.texto = x != null ? x : llano(r.cifras); return reportes.save(r);
    }
    private Reporte nuevo(String tipo, LocalDateTime de, LocalDateTime a) {
        Reporte r = new Reporte(); r.tipo = tipo; r.dia = d.reloj.mx().toLocalDate(); r.desde = de.atZone(Horario.ZONA).toInstant(); r.hasta = a.atZone(Horario.ZONA).toInstant(); r.en = d.reloj.ahora(); return r;
    }
    /** Vuelve a intentar solo lo que consta que no llegó. No recalcula nada ni toca el reparto. */
    public int reintentar(Long id) {
        return tx.execute(s -> { int k = 0; for (Salida x : salidas.findByReporteId(id)) if (List.of("SIN_CANAL", "CANCELADA").contains(x.estado) || x.estado.equals("FALLIDA") && (x.error == null || !x.error.contains("No se sabe") && !x.error.startsWith("Sin confirmar"))) {
            x.estado = "PENDIENTE"; x.error = null; x.intentos = 0; x.noAntes = d.reloj.ahora(); x.venceEn = x.noAntes.plus(Duration.ofHours(2)); k++; } return k; });
    }
    private Map<String, Object> cifras(Instant de, Instant a) {
        var x = java.sql.Timestamp.from(de); var y = java.sql.Timestamp.from(a);
        String real = " l join cliente c on c.id = l.cliente_id and not c.prueba ", ev = "select count(*) from lead_evento e join lead l on l.id = e.lead_id join cliente c on c.id = l.cliente_id and not c.prueba where e.en >= ? and e.en < ? and e.tipo = ";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Clientes que llegaron", n("select count(*) from lead" + real + "where externo_id is null and llego_en >= ? and llego_en < ?", x, y));
        m.put("Atendidos por su asesor", n("select count(*) from lead" + real + "where importado_en is null and atendido_en >= ? and atendido_en < ?", x, y));
        var min = jdbc.queryForObject("select round(avg(extract(epoch from atendido_en - coalesce(aviso_en, asignado_en)) / 60))::bigint from lead" + real + "where importado_en is null and atendido_en >= ? and atendido_en < ? and atendido_en >= coalesce(aviso_en, asignado_en)", Long.class, x, y);
        if (min != null) m.put("Minutos promedio del aviso al primer mensaje", min);      // sin nadie que medir no hay promedio: un cero diría «al instante»
        long de21 = n("select count(*) from lead" + real + "where externo_id is not null and llego_en >= ? and llego_en < ?", x, y); if (de21 > 0) m.put("Prospectos de 21Online, sin medir su atención", de21);
        m.put("Pasaron a otro asesor", n(ev + "'PASA'", x, y));
        m.put("Pasaron a Calificado", n(ev + "'CALIFICADO'", x, y));
        m.put("Pidieron visita", n(ev + "'PIDE_VISITA'", x, y));
        m.put("Faltas de asesores", n("select count(*) from falta f join asesor s on s.id = f.asesor_id and not s.prueba where f.cuenta and not f.quitada and f.en >= ? and f.en < ?", x, y));
        m.put("Esperan atención ahora", n("select count(*) from lead" + real + "where reparto <> 'ATENDIDO' and etapa not in ('GANADO','PERDIDO')"));
        m.put("Interés alto sin cerrar", n("select count(*) from lead" + real + "where temperatura = 'CALIENTE' and etapa not in ('GANADO','PERDIDO')"));
        m.put("Alertas urgentes abiertas", n("select count(*) from alerta z join lead l on l.id = z.lead_id join cliente c on c.id = l.cliente_id and not c.prueba where z.urgente and not z.resuelta"));
        m.putAll(institucional(x, y)); return m;
    }
    /** Lo del número institucional: sin ensayos ni el teléfono de prueba, y sin nombres de clientes. Lo que solo se propuso no se cuenta como hecho. Vacío si no hubo nada. */
    private Map<String, Object> institucional(Timestamp x, Timestamp y) {
        String mio = " join piloto_caso c on c.id = %s.caso_id and not c.simulado where %s.%s >= ? and %s.%s < ? and c.telefono is distinct from ?", ev = "select count(distinct e.caso_id) from piloto_evento e" + mio.formatted("e", "e", "en", "e", "en") + " and e.tipo = ";
        String yo = permiso.telefono(); Map<String, Object> m = new LinkedHashMap<>(); m.put("Clientes que escribieron a la oficina", n("select count(distinct p.caso_id) from piloto_mensaje p" + mio.formatted("p", "p", "en", "p", "en") + " and p.autor = 'CLIENTE'", x, y, yo));
        m.put("Contestó el asistente", n("select count(distinct p.caso_id) from piloto_mensaje p" + mio.formatted("p", "p", "en", "p", "en") + " and p.autor = 'BOT'", x, y, yo)); m.put("Entregados a una persona, ya perfilados", n(ev + "'ENTREGA'", x, y, yo)); m.put("Contestó una persona", n("select count(distinct p.caso_id) from piloto_mensaje p" + mio.formatted("p", "p", "en", "p", "en") + " and p.autor = 'PERSONA'", x, y, yo));
        m.put("21Online los dio a quien tocaba", n("select count(distinct e.caso_id) from piloto_evento e" + mio.formatted("e", "e", "en", "e", "en") + " and e.tipo in ('ASIGNACION_CONFIRMADA','REASIGNACION_CONFIRMADA')", x, y, yo)); m.put("Se venció el plazo", n(ev + "'PLAZO_VENCIDO'", x, y, yo)); m.put("Avisaron que no podían", n(ev + "'NO_DISPONIBLE'", x, y, yo)); m.put("Faltas observadas, sin contar", n(ev + "'FALTA_OBSERVADA'", x, y, yo));
        m.put("Fichas entregadas a asesores", n("select count(*) from aviso_asesor a join salida s on s.id = a.salida_id" + mio.formatted("a", "a", "en", "a", "en") + " and s.estado in ('ENTREGADA','LEIDA')", x, y, yo)); m.put("Fichas que no salieron", n("select count(*) from aviso_asesor a left join salida s on s.id = a.salida_id" + mio.formatted("a", "a", "en", "a", "en") + " and (s.id is null or s.estado in ('FALLIDA','CANCELADA','SIN_CANAL'))", x, y, yo));
        var min = jdbc.queryForObject("select round(avg(extract(epoch from t.resp - k.turno_en) / 60))::bigint from piloto_canalizacion k join lateral (select min(p.en) resp from piloto_mensaje p where p.caso_id = k.caso_id and p.autor = 'PERSONA' and p.en >= k.turno_en) t on t.resp is not null" + mio.formatted("k", "k", "turno_en", "k", "turno_en"), Long.class, x, y, yo); if (min != null) m.put("Minutos promedio de la asesora en contestar", min);
        return m.values().stream().allMatch(v -> v.equals(0L)) ? Map.of() : m;
    }
    private long n(String q, Object... p) { return jdbc.queryForObject(q, Long.class, p); }
    static String llano(Map<String, Object> c) { StringBuilder s = new StringBuilder(); c.forEach((k, v) -> s.append(k).append(": ").append(v).append(".\n")); return s.toString().strip(); }

    private String redactar(Map<String, Object> cifras) {
        if (!ia.disponible() || cifras.values().stream().allMatch(v -> v.equals(0L))) return null;
        try {
            var r = ia.responder(ia.modelo(), "Escribes un reporte breve para la dirección de una inmobiliaria: de tres a cinco frases claras en español de México, sin Markdown. Di primero lo que requiere atención. Usa solo las cifras que recibes, con dígitos; no calcules otras ni supongas causas.",
                    List.of(Map.of("role", "user", "content", json.writeValueAsString(cifras))), List.of(), false, null, "reporte");
            StringBuilder t = new StringBuilder();
            for (JsonNode x : r.salida()) for (JsonNode y : x.path("content")) if (y.path("type").asString("").equals("output_text")) t.append(y.path("text").asString(""));
            Set<String> van = new HashSet<>(); cifras.values().forEach(v -> van.add(v.toString()));
            for (Matcher m = Pattern.compile("\\d+").matcher(t); m.find(); ) if (!van.contains(m.group())) return null;    // una cifra inventada: mejor las de la base
            return !r.completa() || t.toString().isBlank() ? null : t.toString().strip();
        } catch (OpenAi.Error e) { return null; }
    }
}
