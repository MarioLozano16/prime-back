package com.jlprime.api.web;

import com.jlprime.api.bot.*;
import com.jlprime.api.piloto.Canalizador;
import com.jlprime.api.reparto.*;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Lo que Dirección debe atender primero. Sale de lo ya guardado: no consulta 21Online, no escribe a nadie y no cambia a ningún responsable. */
@RestController
public class Prioridades {
    public enum Nivel { URGENTE, ALTA, REVISAR }
    /** sobre: CLIENTE, SIN_ASESOR, GUARDIA, REPARTO o TECNICA. dice: lo último que escribió. cierra: hasta cuándo se le puede contestar por WhatsApp sin plantilla. */
    public record Pendiente(Nivel nivel, String sobre, String que, String quien, String asesor, String dice, Instant desde, Instant cierra, String hacer, String ruta) { }
    private static final Duration ESPERA = Duration.ofMinutes(10), SIN_ASESOR = Duration.ofMinutes(30), VENTANA = Duration.ofHours(24), POR_CERRAR = Duration.ofHours(6); private static final int DIAS = 3, GUARDIAS = 7;
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", Locale.of("es", "MX"));
    /** En orden: manda la primera que se reconoce. Es una lectura de palabras: dice «parece», no afirma. */
    private static final Map<String, Pattern> SENAL = new LinkedHashMap<>(); private static final String YA_NO = "Parece que ya no busca";
    static {
        SENAL.put("Parece molesto o pide a un responsable", Pattern.compile("\\b(queja|molest[oa]|inconforme|mal servicio|pesim\\w+|gerente|nadie (me )?(ha )?(contest|respond|atend|atiend)\\w*|llevo (\\w+ )?(dias?|horas?) esperando)\\b"));
        SENAL.put("Parece que quiere visitar", Pattern.compile("\\b(visit\\w+|verl[ao]s?|conocerl[ao]s?|(agendar|hacer|una) (una )?cita|recorrido|(ir|pasar|puedo|podemos|podria|podriamos|gustaria) (a )?(ver|conocer))\\b"));
        SENAL.put("Parece que pide una llamada", Pattern.compile("\\b(video ?llamada|llam(e|en|ar|ada|arme|eme|enme)|marc(ar|arme)|marque(n|me|nme)?)\\b"));
        SENAL.put("Parece decidido", Pattern.compile("\\b(apart\\w+|hacer una oferta|ofrezco|enganche|de contado|la quiero|quiero (comprar|rentar)l[ao]|ya tengo (el |mi )?credito)\\b"));
        SENAL.put(YA_NO, Pattern.compile("\\b(ya no (me|nos|le) interesa|ya no (busco|buscamos|estoy buscando|estamos buscando)|(he|hemos|ya) encontr\\w+ (una|otra|casa|departamento|depa|propiedad|algo)|ya (compre|compramos|rente|rentamos))\\b"));
    }
    private final JdbcTemplate jdbc; private final Datos d; private final Calendario calendario; private final Canalizador canalizador;
    public Prioridades(JdbcTemplate jdbc, Datos d, Calendario calendario, Canalizador canalizador) { this.jdbc = jdbc; this.d = d; this.calendario = calendario; this.canalizador = canalizador; }

    @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba") @GetMapping("/api/v1/direccion/prioridades") public List<Pendiente> ver() { return lista(); }
    /** Sin revisar sesión: el asistente ya comprobó el permiso de quien pregunta. */
    public List<Pendiente> lista() {
        return Stream.of(clientes(), sinAsesor(), guardias(), reparto(), envios()).flatMap(List::stream).sorted(Comparator.comparing(Pendiente::nivel).thenComparing(Pendiente::cierra, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(Pendiente::desde, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    private record Chat(String quien, String tel, String textos, Instant desde, Instant ultimo) { }
    /** Ya los atiende una persona y escribieron después de la última respuesta. «Gracias» no espera. */
    private List<Pendiente> clientes() {
        Instant ya = d.reloj.ahora(); Timestamp de = ts(ya.minus(Duration.ofDays(DIAS))); var xs = new ArrayList<Pendiente>();
        for (Chat c : jdbc.query("select coalesce(nullif(c.perfil->>'nombre', ''), c.contacto), c.telefono, s.textos, s.desde, s.ultimo from piloto_caso c cross join lateral (select min(m.en) desde, max(m.en) ultimo, string_agg(m.texto, ' ' order by m.en, m.id) textos from piloto_mensaje m where m.caso_id = c.id and m.autor = 'CLIENTE' and m.en > ? and m.en > coalesce((select max(p.en) from piloto_mensaje p where p.caso_id = c.id and p.autor in ('PERSONA','BOT')), '-infinity') and (c.estado <> 'BAJA' or m.en > (select max(v.en) from piloto_evento v where v.caso_id = c.id and v.tipo = 'BAJA'))) s where not c.simulado and c.estado in ('HUMANO','PAUSA','BAJA') and s.desde <= ?",
                (r, i) -> new Chat(r.getString(1), r.getString(2), r.getString(3), r.getTimestamp(4).toInstant(), r.getTimestamp(5).toInstant()), de, ts(ya.minus(ESPERA)))) {
            if (Agente.CORTESIA.matcher(c.textos).matches()) continue;
            String t = Lectura.plano(c.textos), senal = SENAL.entrySet().stream().filter(e -> e.getValue().matcher(t).find()).map(Map.Entry::getKey).findFirst().orElse(c.textos.strip().matches("(\\[[^\\]]+\\]\\s*)+") ? "Mandó un archivo o audio" : "Espera respuesta");
            Instant cierra = c.ultimo.plus(VENTANA); boolean cerrada = !cierra.isAfter(ya), pide = !senal.startsWith("Espera") && !senal.startsWith("Mandó");
            xs.add(new Pendiente(senal.equals(YA_NO) ? Nivel.REVISAR : !cerrada && (pide || cierra.isBefore(ya.plus(POR_CERRAR))) ? Nivel.URGENTE : Nivel.ALTA, "CLIENTE", senal, (c.quien == null ? "Cliente" : c.quien) + " · termina en " + c.tel.substring(Math.max(0, c.tel.length() - 4)), (String) canalizador.en21(c.tel).get("nombre"), corta(c.textos), c.desde, cerrada ? null : cierra,
                senal.equals(YA_NO) ? "Confirmen si se cierra" : cerrada ? "Ya pasaron 24 horas: hay que llamarle o escribirle con una plantilla" : "Contéstenle en Omnicanal", "/inteligencia/piloto"));
        }
        // Instagram y Messenger: se sabe quién escribió al último, no qué dijo.
        jdbc.query("select coalesce(nullif(c.nombre, ''), c.usuario, 'Sin nombre'), c.plataforma, s.desde, s.ultimo, m.datos->>'MemberFullName' from canal_conversacion c join espejo21 e on e.tipo = 'Lead' and e.llave = c.lead_key and e.retirado_en is null and coalesce(e.datos->>'Stage', '') not like 'Cerrado%' left join espejo21 m on m.tipo = 'Member' and m.llave = e.datos->>'AssignedMemberKey' cross join lateral (select min(x.en) desde, max(x.en) ultimo from canal_mensaje x where x.conversacion = c.id and x.autor = 'CLIENTE' and x.en > ? and x.en > coalesce((select max(p.en) from canal_mensaje p where p.conversacion = c.id and p.autor in ('PERSONA','DUDA')), '-infinity')) s where not c.por_leer and s.desde <= ?",
            r -> { Instant cierra = r.getTimestamp(4).toInstant().plus(VENTANA); boolean cerrada = !cierra.isAfter(ya); xs.add(new Pendiente(!cerrada && cierra.isBefore(ya.plus(POR_CERRAR)) ? Nivel.URGENTE : Nivel.ALTA, "CLIENTE", "Espera respuesta", r.getString(1) + " · " + (r.getString(2).equals("facebook") ? "Messenger" : "Instagram"), r.getString(5), null, r.getTimestamp(3).toInstant(), cerrada ? null : cierra, "Contéstenle en Omnicanal", "/asignaciones")); }, de, ts(ya.minus(ESPERA)));
        return xs;
    }

    private record Solo(String quien, String canal, Instant entro) { }
    /** Abiertos sin responsable, según la última lectura de 21Online. Los que llegaron antes del corte van en un solo renglón: no se reasignan. */
    private List<Solo> solos() {
        return jdbc.query("select coalesce(nullif(btrim(concat_ws(' ', datos->>'FirstName', datos->>'LastName')), ''), 'Sin nombre'), coalesce(nullif(datos->>'ContactMedium', ''), 'sin canal'), (datos->>'OriginalEntryTimestamp')::timestamptz from espejo21 where tipo = 'Lead' and retirado_en is null and nullif(datos->>'AssignedMemberKey', '') is null and coalesce(datos->>'Stage', '') not like 'Cerrado%' order by 3 nulls first", (r, i) -> new Solo(r.getString(1), r.getString(2), r.getTimestamp(3) == null ? null : r.getTimestamp(3).toInstant()));
    }
    private List<Solo> nuevos(List<Solo> xs) { Instant antes = d.reloj.ahora().minus(SIN_ASESOR); return xs.stream().filter(s -> !d.historico(s.entro) && s.entro.isBefore(antes)).toList(); }
    private List<Pendiente> sinAsesor() {
        List<Solo> todos = solos(); long viejos = todos.stream().filter(s -> d.historico(s.entro)).count();
        var xs = new ArrayList<>(nuevos(todos).stream().map(s -> new Pendiente(Nivel.URGENTE, "SIN_ASESOR", "Entró y nadie lo tiene", s.quien + " · " + s.canal, null, null, s.entro, null, "Asígnenlo en 21Online", "/asignaciones")).toList());
        if (viejos > 0) xs.add(new Pendiente(Nivel.REVISAR, "SIN_ASESOR", viejos == 1 ? "1 prospecto anterior sin asesor" : viejos + " prospectos anteriores sin asesor", null, null, null, null, null, "Son históricos: Salvia no los reasigna. Decidan si alguien los busca", "/calidad")); return xs;
    }

    private List<Pendiente> guardias() {
        LocalDate hoy = d.reloj.mx().toLocalDate(); boolean acabo = !d.reloj.mx().toLocalTime().isBefore(Horario.finGuardia(hoy)); var xs = new ArrayList<Pendiente>();
        for (Calendario.Dia x : calendario.cobertura(hoy, hoy.plusDays(GUARDIAS - 1), false).dias()) {
            if (x.cerrado() || acabo && x.fecha().equals(hoy)) continue; boolean cerca = !x.fecha().isAfter(hoy.plusDays(1)); String que = falta(x); if (que == null) continue;
            xs.add(new Pendiente(x.personas() == 0 ? cerca ? Nivel.URGENTE : Nivel.ALTA : cerca ? Nivel.ALTA : Nivel.REVISAR, "GUARDIA", que, null, null, x.avisos().isEmpty() ? null : String.join(". ", x.avisos()), null, null, x.personas() == 0 ? "Programen a alguien" : "Si esa persona falta, nadie la cubre: definan un respaldo", "/asesores?ver=guardias"));
        }
        return xs;
    }
    private static String falta(Calendario.Dia x) {
        String dia = x.fecha().format(DIA); if (x.personas() == 0) return "Sin guardia el " + dia;
        String h = x.huecos().stream().map(v -> v.desde() + " a " + v.hasta()).collect(Collectors.joining(" y ")); return !h.isEmpty() ? "Sin guardia el " + dia + " de " + h + (x.personas() == 1 ? ", y solo hay una persona" : "") : x.personas() == 1 ? "Una sola guardia el " + dia : null;
    }

    private List<Pendiente> reparto() {
        Instant de = d.reloj.ahora().minus(Duration.ofDays(DIAS)); long n = jdbc.query("select entro_en from asignacion where entro_en >= ? and categoria = 'INCORRECTA' and estado <> 'CANCELADO' and revisada_por is null", (r, i) -> r.getTimestamp(1).toInstant(), ts(de)).stream().filter(t -> !d.historico(t)).count();
        return n == 0 ? List.of() : List.of(new Pendiente(Nivel.ALTA, "REPARTO", n == 1 ? "1 prospecto quedó con quien no le tocaba" : n + " prospectos quedaron con quien no les tocaba", null, null, null, null, null, "Revísenlos: el cambio se hace en 21Online", "/asignaciones"));
    }
    private List<Pendiente> envios() {
        Timestamp de = ts(d.reloj.ahora().minus(Duration.ofDays(1)));
        long n = jdbc.queryForObject("select count(*) from salida s left join cliente k on k.id = s.cliente_id where s.estado in ('FALLIDA','SIN_CANAL') and s.creada_en >= ? and not coalesce(k.prueba, false)", Long.class, de) + jdbc.queryForObject("select count(*) from asistente_envio where estado = 'FALLIDO' and creado_en >= ?", Long.class, de);
        return n == 0 ? List.of() : List.of(new Pendiente(Nivel.ALTA, "TECNICA", n == 1 ? "1 mensaje de Salvia no salió en 24 horas" : n + " mensajes de Salvia no salieron en 24 horas", null, null, null, null, null, "Es una falla técnica: no cuenta como falta de nadie", "/inteligencia/piloto"));
    }

    /** Avisos dentro de Salvia, sin WhatsApp: uno por situación y por día, y se quitan solos al resolverse. */
    public void vuelta() {
        if (!Horario.abierto(d.reloj.mx())) return; LocalDate hoy = d.reloj.mx().toLocalDate();
        List<Solo> xs = nuevos(solos()); avisa("PROSPECTO_SIN_ASESOR", xs.isEmpty() ? null : "Entraron y nadie los tiene en 21Online: " + xs.stream().limit(10).map(s -> s.quien + " (" + s.canal + ", " + s.entro.atZone(Horario.ZONA).format(DateTimeFormatter.ofPattern("d/MM H:mm")) + ")").collect(Collectors.joining(", ")) + (xs.size() > 10 ? " y " + (xs.size() - 10) + " más" : "") + ". Asígnenlos allá.");
        String g = calendario.cobertura(hoy, hoy.plusDays(1), false).dias().stream().filter(x -> !x.cerrado() && x.personas() > 0).map(Prioridades::falta).filter(Objects::nonNull).collect(Collectors.joining(". ")); avisa("GUARDIA_SIN_RESPALDO", g.isEmpty() ? null : g + ". Definan quién cubre si falta.");
    }
    private void avisa(String tipo, String texto) {
        if (texto == null) { d.resolver(tipo); return; } if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where tipo = ? and texto = ? and en >= ?)", Boolean.class, tipo, texto, ts(d.reloj.hoy())))) return;
        d.resolver(tipo); d.aviso(tipo, texto);
    }
    private static String corta(String t) { String x = t.replaceAll("\\s+", " ").strip(); return x.length() <= 160 ? x : "…" + x.substring(x.length() - 159); }
    private static Timestamp ts(Instant t) { return Timestamp.from(t); }
}
