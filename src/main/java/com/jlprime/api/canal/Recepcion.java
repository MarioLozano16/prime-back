package com.jlprime.api.canal;

import com.jlprime.api.Config;
import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** Procesa lo que guardó el webhook: botones de asesores, mensajes de clientes y acuses de entrega. */
@Component
public class Recepcion {
    private static final Set<String> TIPOS = Set.of("audio", "image", "document", "video", "location", "contacts", "sticker");
    private final Repos.Entradas entradas; private final Repos.Asesores asesores; private final Repos.Salidas salidas; private final Repos.Leads leads;
    private final Coordinador bot; private final Motor motor; private final Citas citas; private final Ia ia; private final Datos d;
    private final TransactionTemplate tx; private final ObjectMapper json; private final Set<String> solo = new HashSet<>();

    public Recepcion(Repos.Entradas entradas, Repos.Asesores asesores, Repos.Salidas salidas, Repos.Leads leads, Coordinador bot, Motor motor, Citas citas,
                     Ia ia, Datos d, TransactionTemplate tx, ObjectMapper json, Config cfg) {
        this.entradas = entradas; this.asesores = asesores; this.salidas = salidas; this.leads = leads; this.bot = bot; this.motor = motor;
        this.citas = citas; this.ia = ia; this.d = d; this.tx = tx; this.json = json;
        if (cfg.whatsapp().soloNumeros() != null) for (String s : cfg.whatsapp().soloNumeros()) if (Coordinador.telefono(s) != null) solo.add(Coordinador.telefono(s));
    }

    public void vuelta() {
        for (Entrada e : entradas.findTop20ByEstadoOrderByIdAsc("PENDIENTE")) {
            try {
                JsonNode n = json.valueToTree(e.cuerpo);
                Optional<Ia.Datos> leido = e.clase.equals("MENSAJE") && asesor(n) == null && permitido(n) ? ia.leer(texto(n.path("m"))) : Optional.empty();   // la red, fuera de la transacción
                tx.executeWithoutResult(t -> {
                    if (e.clase.equals("ESTADO")) estado(n); else mensaje(n, leido);
                    Entrada x = entradas.findById(e.id).orElseThrow(); x.estado = "HECHA";
                });
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(Recepcion.class).error("Entrada {} falló: {}", e.id, ex.toString().split("\n")[0].replaceAll("\\d{7,}", "…"));
                tx.executeWithoutResult(t -> { Entrada x = entradas.findById(e.id).orElseThrow(); if (++x.intentos >= 5) x.estado = "FALLIDA"; });
            }
        }
    }
    private Asesor asesor(JsonNode n) {
        String tel = Coordinador.telefono(n.at("/m/from").asString(""));
        return tel == null ? null : asesores.findByTelefono(tel).orElse(null);
    }
    private boolean permitido(JsonNode n) { return solo.isEmpty() || solo.contains(Coordinador.telefono(n.at("/m/from").asString(""))); }

    static String texto(JsonNode m) {
        String t = m.path("type").asString("");
        return switch (t) {
            case "text" -> m.at("/text/body").asString("");
            case "button" -> m.at("/button/text").asString("");
            case "interactive" -> m.at("/interactive/button_reply/title").asString(m.at("/interactive/list_reply/title").asString(""));
            default -> TIPOS.contains(t) ? "[" + Map.of("audio", "Nota de voz", "image", "Imagen", "document", "Documento", "video", "Video", "location", "Ubicación", "contacts", "Contacto", "sticker", "Sticker").get(t) + "]" : "[Mensaje no compatible]";
        };
    }
    static String boton(JsonNode m) { return m.at("/button/payload").asString(m.at("/interactive/button_reply/id").asString("")); }

    private void mensaje(JsonNode n, Optional<Ia.Datos> leido) {
        JsonNode m = n.path("m");
        String id = boton(m);
        Asesor a = asesor(n);
        if (a != null) {
            if (id.equals("acepto_lista")) motor.aceptarLista(a.id);
            else if (id.matches("acepto:\\d{1,18}")) motor.aceptar(Long.valueOf(id.substring(7)), a.id);
            else if (id.matches("no:\\d{1,18}")) motor.noDisponible(Long.valueOf(id.substring(3)), a.id);
            else citas.respuesta(id, a.id, null);
            return;
        }
        if (!permitido(n) || List.of("reaction", "system").contains(m.path("type").asString(""))) return;
        String t = texto(m);
        Lead l = bot.llega(new Coordinador.Llegada("WHATSAPP", n.path("nombre").asString(""), m.path("from").asString(""), null, t, null, null), leido);
        citas.respuesta(id, null, l.clienteId);
    }
    private void estado(JsonNode s) {
        salidas.findByWaId(s.path("id").asString("")).ifPresentOrElse(x -> {
            String e = s.path("status").asString("");
            if (e.equals("failed")) {
                x.estado = "FALLIDA"; x.error = "Meta no lo entregó (" + s.at("/errors/0/code").asString("") + ")";
                if (x.leadId != null) d.alerta(leads.findById(x.leadId).orElseThrow(), "ENVIO_FALLIDO", "Un mensaje de WhatsApp no se entregó", true);
            } else if (e.equals("delivered") && x.estado.equals("ENVIADA")) x.estado = "ENTREGADA";
            else if (e.equals("read") && !x.estado.equals("FALLIDA")) x.estado = "LEIDA";
        }, () -> { if (salidas.findByEstado("ENVIANDO").stream().findAny().isPresent()) throw new IllegalStateException("El acuse llegó antes de guardar el envío"); });
    }
}
