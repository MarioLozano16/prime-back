package com.jlprime.api.reparto;

import com.jlprime.api.asignacion.*;
import com.jlprime.api.asignacion.Decisor.*;
import com.jlprime.api.modelo.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reparto de clientes: su asesor → captador → guardia → quien tenga menos clientes → oficina. */
@Service
@Transactional
public class Motor {
    public static final String OTRA_PROPIEDAD = "OTRA_PROPIEDAD";
    private static final Map<String, String> OPERACION = Map.of("COMPRADOR", "Compra", "ARRENDATARIO", "Renta", "VENDEDOR", "Quiere vender", "ARRENDADOR", "Quiere dar en renta", "INVERSIONISTA", "Inversión");
    private final Repos.Leads leads; private final Repos.Asesores asesores; private final Repos.Guardias guardias;
    private final Repos.Propiedades propiedades; private final Repos.Clientes clientes; private final Repos.Eventos eventos;
    private final Repos.Faltas faltas; private final Repos.Salidas salidas; private final Datos d; private final Relaciones relaciones; private final Recibidos recibidos;

    public Motor(Repos.Leads leads, Repos.Asesores asesores, Repos.Guardias guardias, Repos.Propiedades propiedades, Repos.Clientes clientes,
                 Repos.Eventos eventos, Repos.Faltas faltas, Repos.Salidas salidas, Datos d, Relaciones relaciones, Recibidos recibidos) {
        this.recibidos = recibidos; this.relaciones = relaciones;
        this.leads = leads; this.asesores = asesores; this.guardias = guardias; this.propiedades = propiedades;
        this.clientes = clientes; this.eventos = eventos; this.faltas = faltas; this.salidas = salidas; this.d = d;
    }

    /** Una revisión completa. De noche y en días cerrados no hace nada: el bot sigue conversando y el reparto espera. */
    public void vuelta() {
        d.cerrojo();
        ZonedDateTime t = d.reloj.mx();
        for (Asesor a : asesores.findAll())
            if (a.estado.equals("PAUSA") && a.pausadoEl != null && a.pausadoEl.isBefore(t.toLocalDate())) { a.estado = "ACTIVO"; a.pausadoEl = null; }
        if (!Horario.abierto(t)) return;
        Map<Long, List<Lead>> listas = new LinkedHashMap<>();
        for (Lead l : leads.enReparto()) {
            switch (l.reparto) {
                case "PENDIENTE" -> { if (!d.turnoReciente(l.id)) asignar(l, listas); }
                case "AVISADO", "ACEPTADO" -> revisar(l);
                default -> manual(l);
            }
        }
        listas.forEach(this::lista);
    }

    public void asignar(Lead l) { asignar(l, null); }

    private void asignar(Lead l, Map<Long, List<Lead>> listas) {
        ZonedDateTime t = d.reloj.mx();
        if (!Horario.abierto(t)) return;                         // espera a las 9:00
        Set<Long> pasaron = new HashSet<>(eventos.yaPasaron(l.id)); Relacion previa = relacion(l, pasaron); Decision x = Decisor.decidir(hechos(l, t, previa, pasaron), new Reglas(d.numero("captador_tope_dia"), false, d.avisaTarde(t)));
        if (x.incidencias().contains("TOPE_CAPTADOR")) d.alerta(l, "TOPE_CAPTADOR", x.descartados().getFirst().quien() + " llegó a su tope de hoy; el cliente pasa a la guardia", false);
        switch (x.que()) {
            case DIRECCION -> direccion(l, "INVERSIONISTA", "Un inversionista espera a dirección");
            case ESPERAR -> { if (x.incidencias().contains("AVISAR_OFICINA")) d.alertaDeHoy(l, "TARDE_OFICINA", "Llegó un cliente después de la guardia: pueden asignarlo hoy; si no, mañana le toca a la guardia", true); }      // después de las 17:45 espera a la guardia de mañana
            case ASIGNAR -> {
                if (x.incidencias().contains("TOPE_CAPTADOR")) propiedades.findById(l.propiedadId).ifPresent(p -> d.avisaTope(asesores.findById(p.captadorId).orElse(null), p.clave));
                Asesor a = asesores.findById(x.asesorId()).orElseThrow(); dar(l, a, x.regla(), d.numero(x.regla().equals(Decisor.CAPTADOR) ? "captador_minutos" : "guardia_minutos"));
                boolean deNoche = listas != null && l.llegoEn.isBefore(t.toLocalDate().atTime(Horario.ABRE).atZone(Horario.ZONA).toInstant());
                if (deNoche && List.of(Decisor.GUARDIA, Decisor.MENOS).contains(x.regla())) listas.computeIfAbsent(a.id, k -> new ArrayList<>()).add(l);
                else avisar(l, a, x.regla().equals(Decisor.SU_ASESOR) ? previa.firme() ? " Tu cliente volvió a escribir" : previa.evidencia() == null ? "" : " Ya es tu cliente en 21Online" : x.incidencias().contains("PROPIEDAD_NO_DISPONIBLE") ? " Ojo: la propiedad ya no está disponible." : "");
            }
            case OFICINA, REVISAR -> {
                if (x.regla().equals("SIN_CALENDARIO")) { d.alerta(l, "SIN_CALENDARIO", "No hay calendario de guardias cargado: asignen a este cliente a mano o carguen las guardias", true); return; }      // no poder leer las guardias no es «no hay guardia»: espera
                if (x.regla().equals("SU_ASESOR_NO_RECIBE")) { deOtro(l, asesores.findById(previa.quien().id()).orElseThrow()); return; }
                boolean duda = x.regla().equals("RELACION_SIN_COMPROBAR"); aLaOficina(l, duda ? "No se sabe si ya tenía asesor en 21Online: " + previa.evidencia() : "Nadie más puede recibirlo: la oficina lo asigna");
                d.alerta(l, duda ? "REVISAR_ASESOR" : "ASIGNAR_A_MANO", duda ? "Este cliente puede tener asesor en 21Online: revísenlo antes de asignarlo" : "Hay un cliente por asignar a mano", true);
            }
        }
    }
    private void aLaOficina(Lead l, String porque) {
        l.reparto = "MANUAL"; l.nivel = "MANUAL"; l.asesorId = null; l.relojEn = d.reloj.ahora(); l.recordatorios = 0; d.evento(l, "A_LA_OFICINA", porque, "sistema");
    }
    private Hechos hechos(Lead l, ZonedDateTime t, Relacion previa, Set<Long> pasaron) {
        Propiedad p = l.propiedadId == null ? null : propiedades.findById(l.propiedadId).orElseThrow(); boolean prueba = prueba(l);
        List<String> otras = p == null ? List.of() : otras(l); Interes i = p == null ? Interes.NADA : !otras.isEmpty() ? new Interes(Casa.VARIAS, p.clave + ", " + String.join(", ", otras), null, null, null) : new Interes(Casa.PROPIA, p.clave, p.estado, p.captadorId == null ? null : asesores.findById(p.captadorId).map(a -> persona(l, a)).orElse(null), null);
        return new Hechos(Horario.guardias(t), l.tipo.equals("INVERSIONISTA") ? Solicitud.DIRECCION : l.tipo.equals("VENDEDOR") || l.tipo.equals("ARRENDADOR") ? Solicitud.OFRECE : Solicitud.NORMAL, previa, i, pasaron, prueba || d.calendarioCargado(false),
                () -> guardias.findByFechaOrderByInicioAscIdAsc(t.toLocalDate()).stream().filter(g -> !t.toLocalTime().isBefore(g.inicio) && t.toLocalTime().isBefore(g.fin)).map(g -> g.asesorId).distinct().map(id -> persona(l, asesores.findById(id).orElseThrow())).toList(),
                () -> asesores.findAll().stream().filter(a -> a.prueba == prueba).map(a -> persona(l, a)).toList(), List.of());
    }
    /** Las que pidió además de la primera, en orden. */
    public List<String> otras(Lead l) { return eventos.findByLeadIdOrderByIdAsc(l.id).stream().filter(e -> e.tipo.equals(OTRA_PROPIEDAD)).map(e -> e.detalle).distinct().toList(); }
    private Persona persona(Lead l, Asesor a) {
        Instant hoy = d.reloj.hoy(); String t = clientes.findById(l.clienteId).orElseThrow().telefono; List<String> yo = List.of(t == null || t.isBlank() ? "lead:" + l.id : t); return new Persona(a.id, a.externoId, a.nombre, recibe(l, a), a.recibe && !a.estado.equals("APAGADO"), a.estado.equals("PAUSA") ? "Está en pausa hoy" : d.descansa(a.id, d.reloj.ahora()) ? "Está en un descanso" : d.ausente(a.id) ? "Está ausente o no participa en el reparto" : "No recibe clientes en Salvia", "Verificada en Salvia", recibidos.de(a, true, hoy, d.reloj.ahora(), yo), recibidos.de(a, false, hoy, d.reloj.ahora(), yo), leads.abiertosDe(a.id), a.ultimoEn);
    }
    /** Quién lo atendía antes de este caso: aquí, en 21Online o, si 21Online no conoce el teléfono, en la lista que cargó la oficina. */
    private Relacion relacion(Lead l, Set<Long> pasaron) {
        if (l.asesorId != null && l.atendidoEn != null) { Asesor a = asesores.findById(l.asesorId).orElseThrow(); if (a.recibe && !a.estado.equals("APAGADO")) return new Relacion(Lazo.VIGENTE, persona(l, a), true, "volvió a escribir", List.of()); }
        if (!pasaron.isEmpty() || l.tipo.equals("INVERSIONISTA")) return Relacion.NADA;
        Asesor suyo = suAsesor(l); if (suyo != null) return new Relacion(Lazo.VIGENTE, persona(l, suyo), false, null, List.of());
        Cliente c = clientes.findById(l.clienteId).orElseThrow(); if (c.prueba) return Relacion.NADA;
        var r = relaciones.antes(c.telefono, l.llegoEn, l.externoId, d.diasDeCartera(l.llegoEn));
        if (!r.conoce()) return d.cartera(c.telefono).flatMap(asesores::findById).filter(a -> !a.prueba).map(a -> new Relacion(Lazo.VIGENTE, persona(l, a), false, "está en la lista de la oficina", List.of())).orElse(Relacion.NADA);
        if (r.lazo() == Lazo.INSUFICIENTE) return new Relacion(Lazo.INSUFICIENTE, null, false, r.evidencia(), List.of());
        return asesores.findAll().stream().filter(a -> !a.prueba && r.miembro() != null && r.miembro().equals(a.externoId)).findFirst().map(a -> new Relacion(r.lazo(), persona(l, a), false, r.evidencia(), List.of())).orElse(Relacion.NADA);
    }

    /** Tiene dueño pero no recibe aquí: decide una persona, no se le da a otro. */
    private void deOtro(Lead l, Asesor a) {
        boolean de21 = l.externoId != null || l.atendidoEn == null; aLaOficina(l, (de21 ? "En 21Online ya lo atiende " : "Ya lo atendía ") + a.nombre + ", que no recibe clientes aquí");
        d.alerta(l, "YA_EN_21ONLINE", (de21 ? "En 21Online este cliente ya es de " : "Este cliente ya era de ") + a.nombre + ", que aquí no recibe clientes: asígnenlo a mano", true);
    }

    /** Lo que llegó de noche: un solo mensaje por asesor y 10 minutos por cada cliente, desde las 9:10. */
    private void lista(Long asesorId, List<Lead> suyos) {
        Asesor a = asesores.findById(asesorId).orElseThrow();
        if (suyos.size() == 1) avisar(suyos.getFirst(), a, "");
        else {
            String nombres = suyos.stream().map(l -> clientes.findById(l.clienteId).orElseThrow().nombre).collect(Collectors.joining(", ")); if (nombres.length() > 300) nombres = nombres.substring(0, 299) + "…";      // Meta rechaza mensajes largos
            d.alAsesor(suyos.getFirst(), a, "AVISO_LISTA", "lista_leads_asesor", List.of(String.valueOf(suyos.size()), nombres),
                    "Tienes " + suyos.size() + " clientes de anoche: " + nombres + ". Atiéndelos en ese orden; tienes 10 minutos para cada uno.", Map.of("acepto_lista:" + d.reloj.mx().toLocalDate(), "Acepto los leads"));
        }
        Instant desde = d.reloj.mx().toLocalDate().atTime(Horario.RELOJ_NOCHE).atZone(Horario.ZONA).toInstant();
        for (int i = 0; i < suyos.size(); i++) {
            Lead l = suyos.get(i);
            l.relojEn = d.reloj.ahora().isAfter(desde) ? d.reloj.ahora() : desde;
            l.plazoMin = d.numero("guardia_minutos") * (i + 1);
        }
    }

    private Asesor suAsesor(Lead l) {
        Instant ya = d.reloj.ahora(); return leads.loAtendio(l.clienteId, "", prueba(l), l.id, ya.minus(Duration.ofDays(d.diasDeCartera(ya)))).flatMap(asesores::findById).filter(a -> a.recibe && !a.estado.equals("APAGADO")).orElse(null);
    }
    /** Los clientes de prueba solo van con asesores de prueba, y los reales solo con reales. */
    private boolean recibe(Lead l, Asesor a) { return a.recibe && a.estado.equals("ACTIVO") && a.prueba == prueba(l) && !d.descansa(a.id, d.reloj.ahora()) && !d.ausente(a.id); }
    private boolean prueba(Lead l) { return clientes.findById(l.clienteId).orElseThrow().prueba; }
    /** Alguien pidió revisar este caso ya: aplica los mismos plazos de siempre. */
    public void revisarAhora(Lead l) { if (Horario.abierto(d.reloj.mx()) && List.of("AVISADO", "ACEPTADO").contains(l.reparto)) revisar(l); }

    private void dar(Lead l, Asesor a, String nivel, int plazo) {
        l.asesorId = a.id; l.nivel = nivel; l.reparto = "AVISADO"; l.plazoMin = plazo; l.recordatorios = 0;
        l.asignadoEn = d.reloj.ahora(); l.avisoEn = null; l.relojEn = null; l.aceptadoEn = null; a.ultimoEn = l.asignadoEn;
        d.resolver(l, "TARDE_OFICINA"); d.evento(l, "ASIGNADO", nivel + " · " + a.nombre, "sistema");
    }
    private void avisar(Lead l, Asesor a, String nota) {
        Cliente c = clientes.findById(l.clienteId).orElseThrow();
        String que = interes(l, 140);
        d.alAsesor(l, a, "AVISO", "nuevo_lead_asesor", List.of(c.nombre, que + nota, String.valueOf(l.plazoMin)),
                "Nuevo cliente: " + c.nombre + ". " + que + nota + ". Tienes " + l.plazoMin + " minutos para aceptarlo.", botones(l));
    }
    private String interes(Lead l, int largo) {
        String t = l.propiedadId != null ? propiedades.findById(l.propiedadId).map(p -> p.clave + " · " + p.titulo + (otras(l).isEmpty() ? "" : ". También le interesa " + String.join(", ", otras(l)))).orElse("") : l.origen != null ? l.origen.replaceAll("\\s+", " ") : "Consulta general";
        return t.length() <= largo ? t : t.substring(0, largo - 1) + "…";
    }
    /** Al tocar «Acepto»: quién es, por qué casa pregunta, qué escribió y dónde contestarle. */
    public void datosAlAsesor(Long leadId, String ultimo, String enlace) {
        Lead l = leads.findById(leadId).orElseThrow(); Cliente c = clientes.findById(l.clienteId).orElseThrow();
        d.textoAlAsesor(l, asesores.findById(l.asesorId).orElseThrow(), "Listo, " + c.nombre + " es tu cliente.\n\nOperación: " + OPERACION.getOrDefault(l.tipo, "por confirmar") + "\n"
                + (l.propiedadId == null && l.origen == null ? "No consta qué propiedad vio: pregúntale cuál le interesó." : "Propiedad: " + interes(l, 400))
                + "\nPresupuesto: " + (l.presupuesto == null ? "por confirmar" : String.format(Locale.US, "$%,.0f MXN", l.presupuesto)) + "\nZona: " + (l.zona == null ? "por confirmar" : l.zona)
                + "\nOrigen: " + (l.canal.equals("WHATSAPP") ? "WhatsApp" : l.canal.charAt(0) + l.canal.substring(1).toLowerCase()) + (l.origen == null ? "" : " · " + l.origen.replaceAll("\\s+", " "))
                + (l.origenUrl == null ? "" : "\nAnuncio: " + l.origenUrl) + (ultimo == null || ultimo.isBlank() ? "" : "\nSolicitud: «" + (ultimo.length() <= 200 ? ultimo : ultimo.substring(0, 199) + "…") + "»")
                + "\n\nContéstale respondiendo a este mensaje: lo que escribas se lo entrego yo, con tu nombre. Tienes " + l.plazoMin + " minutos.\nFicha: " + enlace + "\n\nPor favor registra el resultado de tu primer contacto.\n\nCENTURY 21 JL Prime");
    }
    private Map<String, String> botones(Lead l) {
        Map<String, String> b = new LinkedHashMap<>();
        b.put("acepto:" + l.id, "Acepto el lead"); b.put("no:" + l.id, "No disponible");
        return b;
    }

    /** El buzón confirma la salida del aviso: hasta entonces no corre el reloj. Sin WhatsApp corre, pero no genera falta. */
    public void avisoSalio(Long leadId, Long asesorId, boolean porWhatsapp, boolean lista) {
        d.cerrojo();
        for (Lead l : leads.enReparto()) {
            if (!asesorId.equals(l.asesorId) || !l.reparto.equals("AVISADO") || l.avisoEn != null && l.relojEn != null) continue;
            boolean esteAviso = l.id.equals(leadId);
            boolean deLista = lista && l.relojEn != null;                 // los de la lista ya traen su reloj de las 9:10
            if (!esteAviso && !deLista) continue;
            if (porWhatsapp) l.avisoEn = d.reloj.ahora();
            if (l.relojEn == null) l.relojEn = d.reloj.ahora();
        }
    }

    /** Meta lo aceptó y después dijo que no llegó: el plazo sigue, pero ya no puede ser falta. */
    public void avisoNoLlego(Long leadId, Long asesorId) {
        d.cerrojo(); Lead este = leads.findById(leadId).orElse(null); if (este == null || este.avisoEn == null || !asesorId.equals(este.asesorId)) return; Instant salio = este.avisoEn;
        for (Lead l : leads.enReparto()) if (asesorId.equals(l.asesorId) && l.reparto.equals("AVISADO") && salio.equals(l.avisoEn)) l.avisoEn = null;       // los de una misma lista salieron juntos
    }

    private void revisar(Lead l) {
        Asesor a = asesores.findById(l.asesorId).orElseThrow();
        if (l.relojEn == null) {
            if (Horario.minutos(l.asignadoEn, d.reloj.ahora()) >= 10) d.alerta(l, "AVISO_NO_SALE", "El aviso a " + a.nombre + " no ha salido", true);
            return;
        }
        long van = Horario.minutos(l.relojEn, d.reloj.ahora());
        if (van >= l.plazoMin) {
            if (l.nivel.equals("SU_ASESOR")) {                   // sigue siendo suyo; dirección se entera
                d.alerta(l, "SU_ASESOR_NO_ATIENDE", a.nombre + " no ha atendido a su cliente", true);
                return;
            }
            pasar(l, a, l.aceptadoEn == null ? "No aceptó a tiempo" : "Aceptó y no le escribió al cliente", l.avisoEn != null);
            return;
        }
        if (l.reparto.equals("ACEPTADO")) return;
        int[] rec = d.numeros(l.nivel.equals("CAPTADOR") ? "captador_recordatorios" : "guardia_recordatorios");
        int tocan = (int) Arrays.stream(rec).filter(m -> van >= m).count();
        if (l.plazoMin <= Math.max(d.numero("captador_minutos"), 10) && tocan > l.recordatorios) {
            l.recordatorios = tocan;
            Cliente c = clientes.findById(l.clienteId).orElseThrow();
            long quedan = l.plazoMin - van;
            d.alAsesor(l, a, "RECORDATORIO", "recordatorio_lead", List.of(c.nombre, String.valueOf(quedan)),
                    c.nombre + " te espera. Te quedan " + quedan + " minutos.", botones(l));
        }
    }

    private void pasar(Lead l, Asesor a, String motivo, boolean conFalta) {
        if (conFalta) falta(l, a, motivo);
        d.evento(l, "PASA", motivo + (conFalta ? "" : " · sin falta"), "sistema");
        l.reparto = "PENDIENTE"; l.asesorId = null; l.nivel = null; l.relojEn = null; l.avisoEn = null; l.aceptadoEn = null;
        leads.flush();
        asignar(l);
    }
    private void falta(Lead l, Asesor a, String motivo) {
        LocalDate hoy = d.reloj.mx().toLocalDate();
        List<Falta> van = faltas.findByAsesorIdAndFechaAndQuitadaFalseOrderByIdAsc(a.id, hoy);
        Instant ahora = d.reloj.ahora();
        Falta f = new Falta();
        f.asesorId = a.id; f.leadId = l.id; f.fecha = hoy; f.en = ahora; f.motivo = motivo;
        f.cuenta = van.stream().noneMatch(x -> x.cuenta && x.en.isAfter(ahora.minusSeconds(600)));   // varias en 10 min cuentan una
        faltas.save(f);
        long n = van.stream().filter(x -> x.cuenta).count() + (f.cuenta ? 1 : 0);
        if (!f.cuenta) return;
        if (n == 2) d.alAsesor(l, a, "ADVERTENCIA", "advertencia_faltas", List.of("2"), "Llevas 2 faltas hoy. Con la siguiente quedas en pausa el resto del día.", Map.of());
        if (n >= d.numero("faltas_pausa")) {
            a.estado = "PAUSA"; a.pausadoEl = hoy;
            d.evento(l, "PAUSA", a.nombre + " queda en pausa el resto del día", "sistema");
            d.alerta(l, "ASESOR_EN_PAUSA", a.nombre + " quedó en pausa por faltas", false);
        }
    }

    private void manual(Lead l) {
        ZonedDateTime t = d.reloj.mx(); if (!Horario.oficina(t) && !d.avisaTarde(t)) return;
        long van = Horario.minutos(l.relojEn, d.reloj.ahora());
        if (van >= d.numero("manual_alerta")) d.alerta(l, "SIN_ASIGNAR_30", "Un cliente lleva 30 minutos sin que nadie lo asigne", true);
        else if (van >= d.numero("manual_recordatorio")) d.alerta(l, "SIN_ASIGNAR_15", "Un cliente lleva 15 minutos por asignar", false);
    }
    /** Quejas, inversionistas y quien pide a gerencia: sin guardia, sin reloj y sin falta. */
    public void direccion(Lead l, String tipo, String texto) {
        l.reparto = "MANUAL"; l.nivel = "DIRECCION"; l.asesorId = null; l.relojEn = d.reloj.ahora(); l.recordatorios = 0;
        d.evento(l, "A_DIRECCION", texto, "sistema");
        d.alerta(l, tipo, texto, true);
    }

    // ---------- Lo que responde el asesor ----------
    public boolean aceptar(Long leadId, Long asesorId) {
        d.cerrojo();
        Lead l = leads.findById(leadId).orElse(null);
        if (l == null || !asesorId.equals(l.asesorId) || !l.reparto.equals("AVISADO")) return false;     // botón viejo
        l.reparto = "ACEPTADO"; l.aceptadoEn = l.relojEn = d.reloj.ahora(); l.plazoMin = d.numero("atender_minutos");
        d.evento(l, "ACEPTADO", "Aceptó el cliente", "asesor");
        return true;
    }
    public List<Long> aceptarLista(Long asesorId) {
        d.cerrojo();
        List<Long> n = new ArrayList<>();
        for (Lead l : leads.enReparto()) if (asesorId.equals(l.asesorId) && l.reparto.equals("AVISADO") && l.relojEn != null) {
            n.add(l.id);
            l.reparto = "ACEPTADO"; l.aceptadoEn = d.reloj.ahora();           // conserva su turno de 10 minutos
            d.evento(l, "ACEPTADO", "Aceptó la lista de la mañana", "asesor");
        }
        return n;
    }
    public boolean noDisponible(Long leadId, Long asesorId) {
        d.cerrojo();
        Lead l = leads.findById(leadId).orElse(null);
        if (l == null || !asesorId.equals(l.asesorId) || !List.of("AVISADO", "ACEPTADO").contains(l.reparto)) return false;
        Asesor a = asesores.findById(asesorId).orElseThrow();
        if ("SU_ASESOR".equals(l.nivel)) {                       // ya era su cliente: no se le quita, dirección decide
            d.evento(l, "NO_DISPONIBLE", a.nombre + " no está disponible; el cliente sigue a su nombre", "asesor");
            d.alerta(l, "SU_ASESOR_NO_ATIENDE", a.nombre + " no está disponible para su cliente", true);
            return true;
        }
        pasar(l, a, "No disponible", false);
        return true;
    }
    /** El asesor ya le escribió: se detiene el reloj y calla lo automático. */
    public void atendido(Lead l, String autor) {
        salidas.cancelarAutomaticas(l.id, "Ya le escribió una persona");
        if (l.reparto.equals("ATENDIDO")) return;
        l.reparto = "ATENDIDO"; l.atendidoEn = d.reloj.ahora();
        if (l.etapa.equals("NUEVO")) { l.etapa = "CONTACTADO"; l.etapaEn = l.atendidoEn; }
        d.evento(l, "ATENDIDO", "Le escribió al cliente", autor);
    }
    /** El cliente vuelve a escribir un día después: su mismo asesor tiene 10 minutos. */
    public void volvio(Lead l) {
        if (l.etapa.equals("OTRO")) return;                       // no es cliente: que vuelva a escribir no molesta a nadie
        Asesor a = l.asesorId == null ? null : asesores.findById(l.asesorId).orElse(null);
        if (a == null) { l.reparto = "PENDIENTE"; return; }
        if (a.estado.equals("APAGADO") || !a.recibe) { deOtro(l, a); return; }
        if (!Horario.abierto(d.reloj.mx())) {                    // de noche no se molesta al asesor: al abrir se le avisa primero a él
            l.reparto = "PENDIENTE"; l.relojEn = null; d.evento(l, "EN_ESPERA", "Volvió a escribir con la oficina cerrada; " + a.nombre + " recibe el aviso al abrir", "sistema"); return;
        }
        dar(l, a, "SU_ASESOR", d.numero("guardia_minutos"));
        avisar(l, a, " Tu cliente volvió a escribir");
    }

    // ---------- Órdenes de dirección y oficina ----------
    public void asignarA(Long leadId, Long asesorId, String autor) {
        d.cerrojo();
        Lead l = abierto(leadId);
        Asesor a = asesores.findById(asesorId).orElseThrow(() -> new IllegalArgumentException("Ese asesor no existe"));
        if (!a.recibe || a.estado.equals("APAGADO")) throw new IllegalArgumentException(a.nombre + " no recibe clientes");
        if (a.prueba != prueba(l)) throw new IllegalArgumentException("Los casos de prueba solo van con asesores de prueba");
        siEsCliente(l);
        dar(l, a, "MANUAL", d.numero("guardia_minutos"));
        d.evento(l, "ORDEN", "Asignado a mano a " + a.nombre, autor);
        avisar(l, a, "");
    }
    public void alReparto(Long leadId, String autor) {
        d.cerrojo();
        Lead l = abierto(leadId);
        siEsCliente(l);
        l.asesorId = null; l.nivel = null; l.reparto = "PENDIENTE"; l.atendidoEn = null; l.relojEn = null; l.avisoEn = null; l.aceptadoEn = null;
        d.evento(l, "AL_REPARTO", "Vuelve al reparto", autor);
        leads.flush();
        asignar(l);
    }
    public void quitarFalta(Long id, String autor) {
        d.cerrojo();
        Falta f = faltas.findById(id).orElseThrow(() -> new IllegalArgumentException("Esa falta no existe"));
        f.quitada = true;
        faltas.flush();
        Asesor a = asesores.findById(f.asesorId).orElseThrow();
        long n = faltas.findByAsesorIdAndFechaAndQuitadaFalseOrderByIdAsc(a.id, d.reloj.mx().toLocalDate()).stream().filter(x -> x.cuenta).count();
        if (a.estado.equals("PAUSA") && n < d.numero("faltas_pausa")) { a.estado = "ACTIVO"; a.pausadoEl = null; }
        if (f.leadId != null) d.evento(leads.findById(f.leadId).orElseThrow(), "ORDEN", "Se quitó una falta a " + a.nombre, autor);
    }
    /** Solo las de hoy: son las que cuentan para la pausa. Quedan en el historial, marcadas como quitadas. */
    public int reiniciarFaltas(Long asesorId, String autor) {
        d.cerrojo();
        List<Falta> hoy = faltas.findByAsesorIdAndFechaAndQuitadaFalseOrderByIdAsc(asesorId, d.reloj.mx().toLocalDate());
        hoy.forEach(f -> quitarFalta(f.id, autor));
        return hoy.size();
    }
    /** Proveedor, equipo, publicidad: sale del reparto y de los reportes, y el bot ya no le contesta. No se borra nada. */
    public void noEsCliente(Long leadId, String motivo, String autor) {
        d.cerrojo();
        Lead l = abierto(leadId);
        salidas.cancelarAutomaticas(l.id, "No es cliente");
        l.etapa = "OTRO"; l.etapaEn = d.reloj.ahora(); l.botPausado = true; l.reparto = "ATENDIDO"; l.relojEn = null;
        d.evento(l, "NO_ES_CLIENTE", motivo, autor);
    }
    private void siEsCliente(Lead l) { if (l.etapa.equals("OTRO")) { l.etapa = "NUEVO"; l.etapaEn = d.reloj.ahora(); l.botPausado = false; } }
    private Lead abierto(Long id) {
        Lead l = leads.findById(id).orElseThrow(() -> new IllegalArgumentException("Ese cliente no existe"));
        if (l.cerrado()) throw new IllegalArgumentException("Ese caso ya está cerrado");
        return l;
    }
}
