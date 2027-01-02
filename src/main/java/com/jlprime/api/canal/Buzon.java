package com.jlprime.api.canal;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.*;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Buzón de salida: vuelve a validar cada mensaje justo antes de enviarlo y nunca lo manda dos veces. */
@Component
public class Buzon {
    private final Repos.Salidas salidas; private final Repos.Leads leads; private final Repos.Clientes clientes; private final Repos.Asesores asesores;
    private final Repos.Mensajes mensajes; private final Whatsapp wa; private final Redes redes; private final Datos d; private final Motor motor; private final TransactionTemplate tx; private final com.jlprime.api.Config.Whatsapp cfg; private final com.jlprime.api.piloto.Avisos avisos;

    public Buzon(Repos.Salidas salidas, Repos.Leads leads, Repos.Clientes clientes, Repos.Asesores asesores, Repos.Mensajes mensajes,
                 Whatsapp wa, Datos d, Motor motor, TransactionTemplate tx, com.jlprime.api.Config cfg, Redes redes, com.jlprime.api.piloto.Avisos avisos) {
        this.avisos = avisos;
        this.redes = redes;
        this.cfg = cfg.whatsapp();
        this.salidas = salidas; this.leads = leads; this.clientes = clientes; this.asesores = asesores; this.mensajes = mensajes;
        this.wa = wa; this.d = d; this.motor = motor; this.tx = tx;
    }

    /** Si la app se cerró a medio envío no se sabe si salió: no se repite, se avisa. */
    @EventListener(ApplicationReadyEvent.class)
    public void alArrancar() {      // cada minuto también: un despliegue puede cortar un envío recién hecho. noAntes es cuando empezó el intento; ninguno tarda cinco minutos
        tx.executeWithoutResult(t -> salidas.findByEstado("ENVIANDO").stream().filter(s -> s.noAntes.isBefore(d.reloj.ahora().minusSeconds(300))).forEach(s -> { fallo(s, "Sin confirmar: la app se reinició durante el envío"); aviso(s, false); }));
    }

    /** Devuelve true si procesó un mensaje. */
    public boolean uno() {
        Salida s = tx.execute(t -> {
            Salida x = salidas.siguiente(d.reloj.ahora()).orElse(null);
            if (x == null) return null;
            String no = impedimento(x);
            if (no != null) { x.estado = "CANCELADA"; x.error = no; if (ficha(x) && !no.startsWith("Ya no")) avisos.noSalio(x, no); }
            else if (ficha(x) && x.extra != null && x.extra.containsKey("aviso") && !Horario.abierto(d.reloj.mx()) && Horario.abierto(x.creadaEn.atZone(Horario.ZONA))) { x.noAntes = Horario.abre(d.reloj.mx()).toInstant(); x.venceEn = x.noAntes.plus(Duration.ofHours(2)); }       // se atoró y ya cerró la oficina; lo creado de noche lo pidió una persona
            else if (prueba(x)) { x.estado = "SIMULADA"; aviso(x, true); }
            else if (x.para.equals("ASESOR") && x.telefono.isBlank()) { x.estado = "SIN_CANAL"; x.error = "No hay WhatsApp al que avisarle"; aviso(x, false); }
            else if (!x.canal.equals("WHATSAPP") && !redes.listo()) { x.estado = "SIN_CANAL"; x.error = "La página de Facebook e Instagram no está conectada"; }
            else if (x.canal.equals("WHATSAPP") && !wa.listo()) { x.estado = "SIN_CANAL"; x.error = "WhatsApp no está conectado"; aviso(x, false); }
            else if (x.canal.equals("WHATSAPP") && !cfg.solo().isEmpty() && !cfg.solo().contains(x.telefono)) { x.estado = "SIN_CANAL"; x.error = "Piloto: solo se envía al número autorizado"; aviso(x, false); }
            else { x.estado = "ENVIANDO"; x.intentos++; x.noAntes = d.reloj.ahora(); }
            return x;
        });
        if (s == null) return false;
        if (!s.estado.equals("ENVIANDO")) return true;
        String id = null; Whatsapp.Error error = null;
        try { if (s.extra != null && s.extra.containsKey("propiedad")) { s.extra = new HashMap<>(s.extra); s.extra.put("media", avisos.archivo(s)); } id = s.canal.equals("WHATSAPP") ? wa.enviar(s) : redes.enviar(s); } catch (Whatsapp.Error e) { error = e; } catch (RuntimeException e) { error = new Whatsapp.Error("Falló el envío", false, false); }
        final String waId = id; final Whatsapp.Error err = error;
        tx.executeWithoutResult(t -> {
            Salida x = salidas.findById(s.id).orElseThrow();
            if (err == null) { x.estado = "ENVIADA"; x.waId = waId; x.error = null; aviso(x, true); d.resolver(x.canal.equals("WHATSAPP") ? "WHATSAPP_SIN_LLAVE" : "REDES_SIN_LLAVE"); if (x.para.equals("DIRECCION")) d.resolver(x.uso.equals("ALERTA") ? "ALERTA_NO_SALIO" : "REPORTE_NO_SALIO"); }
            else if (err.sinLlave) esperar(x);
            else if (err.reintentar && x.intentos < 4) { x.estado = "PENDIENTE"; x.noAntes = d.reloj.ahora().plusSeconds(15L << x.intentos); x.error = err.getMessage(); }
            else fallo(x, err.getMessage() + (err.seguro ? "" : ". No se sabe si llegó"));
        });
        return true;
    }
    /** La llave de Meta venció: Meta no lo recibió, así que se guarda y sale solo cuando haya llave nueva. Antes de salir se vuelve a validar. */
    private void esperar(Salida x) {
        Instant ahora = d.reloj.ahora(), ultimo = x.clienteId == null ? null : clientes.findById(x.clienteId).map(c -> c.ultimoEntranteEn).orElse(null);
        x.estado = "PENDIENTE"; x.intentos--; x.noAntes = ahora.plusSeconds(120); x.error = "En espera: la llave de Meta venció";
        Instant tope = x.creadaEn.plus(Duration.ofHours(x.para.equals("CLIENTE") ? 23 : x.para.equals("ASESOR") ? 12 : 6));
        if (ultimo != null && ultimo.plus(Duration.ofHours(23)).isBefore(tope)) tope = ultimo.plus(Duration.ofHours(23));
        if (x.venceEn != null && tope.isAfter(x.venceEn)) x.venceEn = tope;
        if (x.canal.equals("WHATSAPP")) avisarLlave(); else d.alertaDelDia("REDES_SIN_LLAVE", "No se puede contestar por Facebook ni Instagram: la llave de la página venció (META_PAGINA_TOKEN en Render). Los clientes se siguen registrando.");
    }
    private void avisarLlave() { d.alertaDelDia("WHATSAPP_SIN_LLAVE", "WhatsApp no puede enviar: la llave de Meta venció. Los clientes se siguen registrando y los mensajes esperan. Pongan la llave nueva en Render (WHATSAPP_ACCESS_TOKEN)."); }
    /** Cada hora: si la llave ya no sirve o vence en menos de tres días, dirección se entera antes que los clientes. */
    public void llave() {
        if (!wa.listo()) return;
        wa.revisar();
        tx.executeWithoutResult(t -> {
            if (wa.sinLlave()) avisarLlave(); else d.resolver("WHATSAPP_SIN_LLAVE");
            if (wa.vence() != null && wa.vence().isBefore(d.reloj.ahora().plus(Duration.ofDays(3)))) d.alertaDelDia("WHATSAPP_POR_VENCER", "La llave de WhatsApp vence el " + wa.vence().atZone(Horario.ZONA).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm")) + ". Hay que poner una que no venza."); else d.resolver("WHATSAPP_POR_VENCER");
        });
    }
    /** Las personas ficticias nunca reciben nada por WhatsApp. */
    private boolean prueba(Salida s) { return s.para.equals("DIRECCION") || s.asesorId == null && ficha(s) ? false : s.para.equals("ASESOR") ? asesores.findById(s.asesorId).orElseThrow().prueba : clientes.findById(s.clienteId).orElseThrow().prueba; }
    private static boolean ficha(Salida s) { return s.uso.equals(com.jlprime.api.piloto.Avisos.USO); }
    private void aviso(Salida s, boolean porWhatsapp) {
        if (s.para.equals("ASESOR") && s.uso.startsWith("AVISO") && s.leadId != null) motor.avisoSalio(s.leadId, s.asesorId, porWhatsapp, s.uso.equals("AVISO_LISTA"));
    }
    private void fallo(Salida s, String error) {
        s.estado = "FALLIDA"; s.error = error; org.slf4j.LoggerFactory.getLogger(Buzon.class).warn("El envío {} falló: {}", s.id, error);
        if (s.leadId != null) leads.findById(s.leadId).ifPresent(l -> d.alerta(l, "ENVIO_FALLIDO", "Un mensaje de WhatsApp no salió: " + error, true));
        if (ficha(s)) avisos.noSalio(s, error);
        if (s.para.equals("DIRECCION")) if (s.uso.equals("ALERTA")) d.alertaDelDia("ALERTA_NO_SALIO", "Una alerta a dirección no salió por WhatsApp: " + error); else d.alertaDelDia("REPORTE_NO_SALIO", "El reporte a dirección no salió por WhatsApp: " + error);
    }

    String impedimento(Salida s) {
        Instant ahora = d.reloj.ahora();
        if (s.venceEn != null && ahora.isAfter(s.venceEn)) return "Venció antes de salir";
        if (s.para.equals("DIRECCION")) return null;
        if (ficha(s)) return avisos.impedimento(s);
        Lead l = s.leadId == null ? null : leads.findById(s.leadId).orElse(null);
        if (s.para.equals("ASESOR")) {
            Asesor a = asesores.findById(s.asesorId).orElseThrow();
            if (!a.prueba && wa.listo() && s.telefono.isBlank()) return "Falta el WhatsApp del dispositivo de guardia, o el del asesor";
            if (!a.recibe || a.estado.equals("APAGADO")) return "El asesor ya no recibe avisos";
            if (List.of("AVISO", "RECORDATORIO").contains(s.uso) && (l == null || !s.asesorId.equals(l.asesorId) || !l.reparto.equals("AVISADO"))) return "El cliente ya no está con ese asesor";
            return null;
        }
        Cliente c = clientes.findById(s.clienteId).orElseThrow();
        if (!Objects.equals(c.destino(s.canal), s.telefono)) return "Cambió el teléfono";
        if (!s.canal.equals("WHATSAPP") && s.automatica && !redes.responde()) return "Las respuestas automáticas por redes están apagadas";
        if (l != null && l.cerrado() && s.automatica) return "El caso ya cerró";
        if (c.baja && s.automatica) return "El cliente pidió BAJA";
        if (s.automatica && !c.prueba && !d.botActivo()) return "El bot está apagado";
        if (s.uso.equals("BOT") && l != null && l.botPausado) return "El bot está en pausa en esta conversación";
        if (s.uso.equals("BOT") && l != null && mensajes.existsByLeadIdAndAutorAndEnAfter(l.id, "PERSONA", s.creadaEn.minus(Horario.calla(s.creadaEn.atZone(Horario.ZONA))))) return "Ya le escribe una persona";
        if (!s.tipo.equals("PLANTILLA") && (c.ultimoEntranteEn == null || c.ultimoEntranteEn.isBefore(ahora.minus(Duration.ofHours(24))))) return "Pasaron 24 horas: solo se puede con plantilla";
        return null;
    }
}
