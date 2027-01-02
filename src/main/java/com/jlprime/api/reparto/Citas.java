package com.jlprime.api.reparto;

import com.jlprime.api.modelo.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Visitas: se confirman solo con cliente, asesor y acceso. La etapa Visita la acredita únicamente el reporte. */
@Service
@Transactional
public class Citas {
    private static final DateTimeFormatter F = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'a las' H:mm", Locale.of("es", "MX"));
    private static final int DURA = 45, MARGEN = 30;
    private final Repos.Citas citas; private final Repos.Leads leads; private final Repos.Clientes clientes; private final Repos.Asesores asesores; private final Datos d; private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public Citas(Repos.Citas citas, Repos.Leads leads, Repos.Clientes clientes, Repos.Asesores asesores, Datos d, org.springframework.jdbc.core.JdbcTemplate jdbc) { this.asesores = asesores; this.jdbc = jdbc; this.citas = citas; this.leads = leads; this.clientes = clientes; this.d = d; }

    /** Días en que no hay citas: cierres de la oficina y feriados oficiales fijos o de lunes. */
    static boolean feriado(LocalDate f) {
        int m = f.getMonthValue(), dia = f.getDayOfMonth(); boolean lunes = f.getDayOfWeek() == DayOfWeek.MONDAY;
        return Horario.cerrado(f) || m == 5 && dia == 1 || m == 9 && dia == 16 || lunes && (m == 2 && dia <= 7 || (m == 3 || m == 11) && dia >= 15 && dia <= 21)
                || m == 10 && dia == 1 && (f.getYear() - 2024) % 6 == 0;
    }
    /** Por qué no puede haber visita a esa hora; null si se puede. */
    private String impide(Long asesor, Instant inicio) {
        ZonedDateTime t = inicio.atZone(Horario.ZONA);
        LocalTime h = t.toLocalTime(), ultima = Horario.cierre(t.toLocalDate()).equals(Horario.CIERRA) ? LocalTime.of(17, 0) : LocalTime.of(14, 15);
        if (feriado(t.toLocalDate())) return "Ese día no hay visitas";
        if (h.isBefore(Horario.ABRE) || h.isAfter(ultima)) return "Las visitas empiezan entre las 9:00 y las " + ultima;
        if (inicio.isBefore(d.reloj.ahora().plus(Duration.ofHours(4)))) return "Se agenda con al menos 4 horas de anticipación";
        if (d.ocupado(asesor, inicio, inicio.plusSeconds(DURA * 60L))) return "El asesor tiene ocupada esa hora";
        return citas.findByInicioBetweenOrderByInicioAsc(inicio.minusSeconds((DURA + MARGEN) * 60L - 1), inicio.plusSeconds((DURA + MARGEN) * 60L - 1)).stream()
                .anyMatch(c -> c.asesorId.equals(asesor) && List.of("PROPUESTA", "CONFIRMADA").contains(c.estado)) ? "El asesor ya tiene una visita a esa hora" : null;
    }
    /** Horas en punto que hoy están libres para ese asesor. Cuenta lo agendado aquí, sus descansos y su calendario de 21Online si lo compartió. */
    public List<LocalTime> libres(Long asesor, LocalDate dia) {
        return java.util.stream.IntStream.rangeClosed(9, 17).mapToObj(h -> LocalTime.of(h, 0)).filter(h -> impide(asesor, dia.atTime(h).atZone(Horario.ZONA).toInstant()) == null).toList();
    }
    public Cita proponer(Long leadId, Instant inicio, String lugar) {
        d.cerrojo();
        Lead l = leads.findById(leadId).orElseThrow(() -> new IllegalArgumentException("Ese cliente no existe"));
        if (l.cerrado() || l.asesorId == null) throw new IllegalArgumentException("El cliente necesita un caso abierto con asesor");
        String no = impide(l.asesorId, inicio); if (no != null) throw new IllegalArgumentException(no);
        ZonedDateTime t = inicio.atZone(Horario.ZONA);
        Cita c = new Cita();
        c.leadId = l.id; c.asesorId = l.asesorId; c.propiedadId = l.propiedadId; c.inicio = inicio; c.lugar = lugar;
        c = citas.save(c);
        d.evento(l, "CITA", "Visita propuesta: " + F.format(t), "asesor");
        Map<String, String> si = new LinkedHashMap<>(); si.put("cita_si:" + c.id, "Sí, confirmo"); si.put("cita_no:" + c.id, "No puedo");   // el orden de los botones es el de la plantilla
        cliente(l, "Le proponemos visitar el " + F.format(t) + ". Lugar: " + lugar + ". ¿Le queda bien?", "cita_propuesta", List.of(F.format(t), lugar), si);
        return c;
    }
    public void cambiar(Long id, String quien, String autor) {
        d.cerrojo();
        Cita c = citas.findById(id).orElseThrow(() -> new IllegalArgumentException("Esa visita no existe"));
        if (!List.of("PROPUESTA", "CONFIRMADA").contains(c.estado)) throw new IllegalArgumentException("Esa visita ya terminó");
        Lead l = leads.findById(c.leadId).orElseThrow();
        ZonedDateTime t = c.inicio.atZone(Horario.ZONA);
        d.resolver(l, "CITA_SIN_CONFIRMAR");
        switch (quien) {
            case "cliente" -> c.okCliente = true;
            case "asesor" -> c.okAsesor = true;
            case "acceso" -> c.okAcceso = true;
            case "cancelar" -> { c.estado = "CANCELADA"; d.evento(l, "CITA", "Visita cancelada", autor); d.alerta(l, "REAGENDAR", "Hay que ofrecer dos horarios nuevos", false); String x = "Se canceló la visita del " + F.format(t) + ". Ofrécele dos horarios nuevos."; d.alAsesor(l, asesores.findById(c.asesorId).orElseThrow(), "INFORMATIVO", "resumen_cliente", List.of(clientes.findById(l.clienteId).orElseThrow().nombre, x), x, Map.of()); return; }
            case "no_llego" -> {
                if (d.reloj.ahora().isBefore(c.inicio)) throw new IllegalArgumentException("La visita todavía no empieza");
                c.estado = "NO_LLEGO"; d.resolver(l, "SIN_REPORTE"); d.evento(l, "CITA", "El cliente no llegó", autor);
                cliente(l, "Lamentamos no coincidir hoy. ¿Le gustaría elegir otro horario para su visita?", "cita_reagendar", List.of(), Map.of());
                return;
            }
            default -> throw new IllegalArgumentException("Acción desconocida");
        }
        if (c.okCliente && c.okAsesor && c.okAcceso && c.estado.equals("PROPUESTA")) {
            // Entre proponerla y confirmarla pudo ocuparse esa hora, o pasar.
            if (!c.inicio.isAfter(d.reloj.ahora()) || d.ocupado(c.asesorId, c.inicio, c.inicio.plusSeconds(DURA * 60L))) { c.okAsesor = false; d.evento(l, "CITA", "No se confirmó: esa hora ya no está libre", "sistema"); d.alerta(l, "REAGENDAR", "La visita del " + F.format(t) + " no se pudo confirmar: el asesor ya tiene algo a esa hora, o la hora ya pasó. Hay que ofrecer otro horario", true); return; }
            c.estado = "CONFIRMADA"; d.evento(l, "CITA", "Visita confirmada", autor);
            cliente(l, "Su visita quedó confirmada: " + F.format(t) + ". Lugar: " + c.lugar + ".", "cita_confirmada", List.of(F.format(t), c.lugar), Map.of());
        }
    }
    public void reporte(Long id, String texto, String autor) {
        d.cerrojo();
        Cita c = citas.findById(id).orElseThrow(() -> new IllegalArgumentException("Esa visita no existe"));
        if (d.reloj.ahora().isBefore(c.inicio)) throw new IllegalArgumentException("La visita todavía no empieza");
        if (!c.estado.equals("CONFIRMADA")) throw new IllegalArgumentException("Solo se reporta una visita confirmada");
        c.estado = "REALIZADA"; c.reporte = texto;
        Lead l = leads.findById(c.leadId).orElseThrow();
        if (List.of("NUEVO", "CONTACTADO", "CALIFICADO").contains(l.etapa)) { l.etapa = "VISITA"; l.etapaEn = d.reloj.ahora(); }
        d.resolver(l, "SIN_REPORTE"); d.evento(l, "VISITA", "Reporte de visita: " + texto, autor);
    }
    /** Botones de cliente o asesor. Solo valen para quien está en la cita. */
    public void respuesta(String boton, Long asesorId, Long clienteId) {
        String[] p = boton.split(":");
        if (p.length != 2 || !p[1].matches("\\d{1,18}")) return;
        Cita c = citas.findById(Long.valueOf(p[1])).orElse(null);
        if (c == null) return;
        Lead l = leads.findById(c.leadId).orElseThrow();
        if (clienteId == null || !clienteId.equals(l.clienteId)) return;
        if (List.of("me_interesa", "ver_otras", "no_convencio").contains(p[0])) {
            String t = Map.of("me_interesa", "Le interesa la propiedad que visitó", "ver_otras", "Quiere ver otras opciones", "no_convencio", "No le convenció la propiedad").get(p[0]);
            d.evento(l, "SEGUIMIENTO", t, "cliente"); d.alerta(l, "RESPUESTA_VISITA", t, p[0].equals("me_interesa"));
        } else if (List.of("PROPUESTA", "CONFIRMADA").contains(c.estado)) {
            if (p[0].equals("cita_si")) cambiar(c.id, "cliente", "cliente"); else if (p[0].equals("cita_no")) cambiar(c.id, "cancelar", "cliente");
        }
    }
    /** Recordatorios de 24 h y 1 h, y seguimiento 2 h después (o al día siguiente a las 10:00 si la visita terminó después de las 18:00). Al dueño no se le escribe. */
    public void vuelta() {
        d.cerrojo();
        Instant ahora = d.reloj.ahora();
        for (Cita c : citas.findByInicioBetweenOrderByInicioAsc(ahora.minus(Duration.ofDays(3)), ahora.plus(Duration.ofHours(24)))) {
            Lead l = leads.findById(c.leadId).orElseThrow();
            String cuando = F.format(c.inicio.atZone(Horario.ZONA));
            long faltan = Duration.between(ahora, c.inicio).toMinutes();
            if (c.estado.equals("CONFIRMADA") && faltan > 0) {
                boolean una = faltan <= 60 && !c.aviso1h, dia = faltan > 60 && faltan > 20 * 60 && !c.aviso24h;
                if (una || dia) { if (una) c.aviso1h = true; else c.aviso24h = true; cliente(l, "Le recordamos su visita: " + cuando + ". Lugar: " + c.lugar + ".", "cita_recordatorio", List.of(cuando, c.lugar), Map.of()); }
            } else if (c.estado.equals("REALIZADA") && !c.seguimiento && !List.of("VENDEDOR", "ARRENDADOR").contains(l.tipo)) {
                ZonedDateTime fin = c.inicio.plusSeconds(DURA * 60L).atZone(Horario.ZONA), toca = fin.plusHours(2);
                if (fin.toLocalTime().isAfter(LocalTime.of(18, 0))) toca = fin.toLocalDate().plusDays(1).atTime(10, 0).atZone(Horario.ZONA);
                if (!ahora.isBefore(toca.toInstant()) && Horario.abierto(d.reloj.mx())) {
                    c.seguimiento = true;
                    Map<String, String> b = new LinkedHashMap<>(); b.put("me_interesa:" + c.id, "Me interesa"); b.put("ver_otras:" + c.id, "Quiero ver otras"); b.put("no_convencio:" + c.id, "No me convenció");
                    cliente(l, "Gracias por su visita. ¿Qué le pareció la propiedad?", "seguimiento_visita", List.of(), b);
                }
            }
        }
    }
    /** Cada hora, con la oficina abierta: lo que quedó a medias entre la visita y el cierre. Avisa a personas; al cliente solo le escribe si Dirección encendió «seguimiento_negociacion». */
    public void supervisar() {
        if (!Horario.abierto(d.reloj.mx())) return;
        d.cerrojo(); Instant ahora = d.reloj.ahora();
        for (Cita c : citas.findByInicioBetweenOrderByInicioAsc(ahora.minus(Duration.ofDays(14)), ahora.plus(Duration.ofHours(24)))) {
            Lead l = leads.findById(c.leadId).orElseThrow(); if (l.cerrado()) continue;
            String cuando = F.format(c.inicio.atZone(Horario.ZONA));
            if (c.estado.equals("PROPUESTA") && c.inicio.isAfter(ahora)) d.alerta(l, "CITA_SIN_CONFIRMAR", "Visita del " + cuando + " sin confirmar. Falta: " + String.join(", ", java.util.stream.Stream.of(c.okCliente ? null : "cliente", c.okAsesor ? null : "asesor", c.okAcceso ? null : "acceso").filter(Objects::nonNull).toList()), false);
            else if (c.estado.equals("CONFIRMADA") && c.inicio.plusSeconds((DURA + 120) * 60L).isBefore(ahora)) d.alerta(l, "SIN_REPORTE", "Falta el reporte de la visita del " + cuando, false);
        }
        for (Long id : jdbc.queryForList("select l.id from lead l where l.tipo in ('VENDEDOR','ARRENDADOR') and l.etapa in ('NUEVO','CONTACTADO','CALIFICADO') and l.asesor_id is not null and l.externo_id is null and l.llego_en >= ? and not exists (select 1 from lead_evento e where e.lead_id = l.id and e.tipo = 'ESTUDIO') order by l.id", Long.class, java.sql.Timestamp.from(ahora.minus(Duration.ofDays(7))))) {
            Lead l = leads.findById(id).orElseThrow(); String que = "Antes de visitar el inmueble, prepara el estudio de mercado en 21Online y el análisis de factibilidad";
            d.evento(l, "ESTUDIO", que, "sistema"); d.alAsesor(l, asesores.findById(l.asesorId).orElseThrow(), "INFORMATIVO", "resumen_cliente", List.of(clientes.findById(l.clienteId).orElseThrow().nombre, que + "."), que + ".", Map.of());
        }
        boolean escribe = d.ajuste("seguimiento_negociacion").equals("si");
        for (Long id : jdbc.queryForList("select l.id from lead l join cliente c on c.id = l.cliente_id and not c.baja join lateral (select autor, en from mensaje where cliente_id = c.id order by en desc, id desc limit 1) m on m.autor <> 'CLIENTE' and m.en <= ? where l.etapa = 'NEGOCIACION' and l.tipo not in ('VENDEDOR','ARRENDADOR') and not exists (select 1 from lead_evento e where e.lead_id = l.id and e.tipo = 'SILENCIO' and e.en > m.en) order by l.id", Long.class, java.sql.Timestamp.from(ahora.minus(Duration.ofDays(3))))) {
            Lead l = leads.findById(id).orElseThrow(); boolean manda = escribe && !l.botPausado;
            d.evento(l, "SILENCIO", "Tres días sin respuesta en la negociación" + (manda ? ": se le recordó" : ""), "sistema"); d.alerta(l, "SEGUIMIENTO", "Lleva tres días sin responder en la negociación", false);
            if (manda) cliente(l, "Seguimos al pendiente de su trámite. ¿Tiene alguna duda sobre documentos, fechas o su próxima cita?", "negociacion_recordatorio", List.of(), Map.of());
        }
    }
    private void cliente(Lead l, String texto, String plantilla, List<String> parametros, Map<String, String> botones) {
        Cliente c = clientes.findById(l.clienteId).orElseThrow();
        if (c.destino(c.ultimoCanal) == null || c.baja) return;
        boolean ventana = c.ultimoEntranteEn != null && c.ultimoEntranteEn.isAfter(d.reloj.ahora().minus(Duration.ofHours(23)));
        if (!ventana && c.telefono == null) { d.alerta(l, "SIN_CANAL", "No se le pudo escribir por la visita: solo tenemos su red social y ya pasaron 24 horas", true); return; }
        Map<String, Object> x = Map.of("plantilla", plantilla, "parametros", parametros, "botones", botones);
        d.alCliente(l, c, !ventana ? "PLANTILLA" : botones.isEmpty() ? "TEXTO" : "BOTONES", texto + "\n\nCENTURY 21 JL Prime", "CITA", x, true);
    }
}
