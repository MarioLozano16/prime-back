package com.jlprime.api.asistente;

import com.jlprime.api.bot.OpenAi;
import com.jlprime.api.canal.Whatsapp;
import com.jlprime.api.reparto.Datos;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** De la entrada a la respuesta: quién es, si puede, cuánto lleva, y contestarle solo a esa persona. No conoce clientes, prospectos ni reparto. */
@Component
public class Cola {
    private static final Logger LOG = LoggerFactory.getLogger(Cola.class); private static final int INTENTOS = 3; private static final double VOZ = 0.0045;
    private final Linea linea; private final Accesos accesos; private final Asistente asistente; private final OrigenSalvia origen; private final OpenAi ia; private final JdbcTemplate jdbc; private final ObjectMapper json; private final Datos d; private final Solicitudes solicitudes;
    public Cola(Linea linea, Accesos accesos, Asistente asistente, OrigenSalvia origen, OpenAi ia, JdbcTemplate jdbc, ObjectMapper json, Datos d, Solicitudes solicitudes) { this.solicitudes = solicitudes; this.linea = linea; this.accesos = accesos; this.asistente = asistente; this.origen = origen; this.ia = ia; this.jdbc = jdbc; this.json = json; this.d = d; }
    private record Entrada(Long id, String externo, String telefono, JsonNode cuerpo, int intentos) { }
    private Timestamp ts(long segundos) { return Timestamp.from(d.reloj.ahora().plusSeconds(segundos)); }

    /** El primer mensaje pendiente de cada persona: los suyos se contestan en orden y nadie espera a otro. */
    private List<Entrada> apartar() {
        List<Entrada> r = new ArrayList<>();
        for (Long id : jdbc.queryForList("select id from (select distinct on (telefono) id, no_antes from asistente_entrada where estado in ('PENDIENTE','PROCESANDO') order by telefono, id) x where no_antes is null or no_antes <= ? limit 20", Long.class, ts(0)))
            r.addAll(jdbc.query("update asistente_entrada set estado = 'PROCESANDO', intentos = intentos + 1, no_antes = ? where id = ? and estado in ('PENDIENTE','PROCESANDO') and (no_antes is null or no_antes <= ?) returning id, externo, telefono, cuerpo, intentos", (x, i) -> new Entrada(x.getLong(1), x.getString(2), x.getString(3), json.readTree(x.getString(4)), x.getInt(5)), ts(240), id, ts(0)));
        return r;
    }
    /** Todo lo pendiente, de corrido. */
    public void vuelta() { for (List<Entrada> es = apartar(); !es.isEmpty(); es = apartar()) es.forEach(this::procesar); while (uno()) { } }

    private void cerrar(Entrada e, String estado, String motivo) { jdbc.update("update asistente_entrada set estado = ?, motivo = ?, cuerpo = '{}'::jsonb where id = ?", estado, motivo, e.id); }
    private void procesar(Entrada e) {
        try {
            String modo = linea.estado(); if (List.of("APAGADO", "PAUSA").contains(modo)) { cerrar(e, "IGNORADA", modo); return; }
            Acceso a = accesos.porTelefono(e.telefono).orElse(null); if (a == null) { cerrar(e, "IGNORADA", "DESCONOCIDO"); return; }       // no se le contesta ni se guarda lo que escribió
            String no = accesos.impide(a); if (no == null && modo.equals("PRUEBAS") && !a.prueba()) no = "MODO_PRUEBAS";
            if (no == null && modo.equals("MANTENIMIENTO")) { avisar(e, a, "MANTENIMIENTO", linea.valor("mensaje_mantenimiento")); return; }
            if (no != null) { String dice = switch (no) { case "FUERA_DE_HORARIO" -> "Tu acceso al asistente no incluye este horario. Con gusto te ayudo cuando esté activo."; case "VENCIDO", "SUSPENDIDO" -> "Tu acceso al asistente no está vigente. Consúltalo con Dirección."; default -> null; }; if (dice == null) cerrar(e, "IGNORADA", no); else avisar(e, a, no, dice); return; }
            var uso = accesos.uso(a, linea.numero("limite_persona_dia"), linea.numero("limite_persona_mes"));
            if (uso.dia() >= uso.topeDia() || uso.mes() >= uso.topeMes()) { avisar(e, a, "LIMITE", uso.dia() >= uso.topeDia() ? "Llegaste a tu límite de mensajes de hoy. Mañana seguimos." : "Llegaste a tu límite de mensajes de este mes."); return; }
            if (jdbc.queryForObject("select count(*) from asistente_mensaje where autor = 'PERSONA' and quien like 'a:%' and en >= ?", Integer.class, Timestamp.from(d.reloj.hoy())) >= linea.numero("limite_dia")) { avisar(e, a, "LIMITE_GENERAL", "El asistente llegó a su límite de mensajes de hoy. Mañana seguimos."); return; }
            if (jdbc.queryForObject("select count(*) from asistente_mensaje where autor = 'PERSONA' and quien = ? and en >= ?", Integer.class, "a:" + a.id(), ts(-60)) >= 12) { avisar(e, a, "MUY_RAPIDO", "Vas muy rápido: dame un minuto y seguimos."); return; }
            if (linea.envia()) Thread.startVirtualThread(() -> linea.leido(e.externo));
            Set<String> puede = accesos.permisos(a); BigDecimal previo = BigDecimal.ZERO; String texto = e.cuerpo.path("texto").asString("").strip(), tipo = e.cuerpo.path("tipo").asString("");
            if (tipo.equals("audio")) {
                if (!linea.si("audios") || !puede.contains("ia.audios")) { contestar(e, a, puede, "Por ahora no puedo escuchar notas de voz. Escríbemelo, por favor.", "AUDIO"); return; }
                if (ia.motivo(false) != null || asistente.agotado()) { contestar(e, a, puede, "No puedo escuchar notas de voz en este momento. Escríbemelo, por favor.", "AUDIO"); return; }
                try { byte[] b = linea.audio(e.cuerpo.path("audio").asString("")); texto = ia.transcribir(b, "interno"); previo = BigDecimal.valueOf(Math.ceil(b.length / 100_000.0) * VOZ); } catch (RuntimeException x) { LOG.warn("Asistente interno, nota de voz: {}", x.getClass().getSimpleName()); texto = ""; }
                if (texto.isBlank()) { contestar(e, a, puede, "No alcancé a entender la nota de voz. ¿Me lo escribes?", "AUDIO"); return; }
            }
            if (texto.isBlank()) { contestar(e, a, puede, "Por ahora solo leo texto. Escríbeme qué necesitas.", "SIN_TEXTO"); return; }
            var r = asistente.atender(new Asistente.Persona("a:" + a.id(), a.id(), a.completo(), accesos.rol(a.rol()).nombre(), a.asesorId(), puede, uso.topeGasto().subtract(uso.gastoMes())), texto, origen, e.id, previo); contestar(e, a, puede, r.texto(), null);
        } catch (RuntimeException x) {
            LOG.error("Asistente interno, entrada {}: {}", e.id, x.toString().split("\n")[0].replaceAll("\\d{7,}", "…"));
            if (e.intentos >= INTENTOS) cerrar(e, "FALLIDA", x.getClass().getSimpleName()); else jdbc.update("update asistente_entrada set estado = 'PENDIENTE', no_antes = ? where id = ?", ts(30), e.id);
        }
    }
    /** Un aviso por motivo y por día: insistir no lo repite. */
    private void avisar(Entrada e, Acceso a, String motivo, String texto) {
        if (jdbc.queryForObject("select count(*) from asistente_entrada where telefono = ? and motivo = ? and recibida_en >= ? and id <> ?", Integer.class, e.telefono, motivo, Timestamp.from(motivo.equals("MUY_RAPIDO") ? d.reloj.ahora().minusSeconds(120) : d.reloj.hoy()), e.id) == 0) encolar(e, a, texto, "aviso");
        cerrar(e, "IGNORADA", motivo);
    }
    private void contestar(Entrada e, Acceso a, Set<String> puede, String texto, String motivo) { encolar(e, a, texto, accesos.huella(a, puede)); cerrar(e, "HECHA", motivo); }
    /** Va siempre al número que escribió. Con los envíos apagados se queda retenido y a la vista en el panel. */
    private void encolar(Entrada e, Acceso a, String texto, String huella) { jdbc.update("insert into asistente_envio(acceso_id, entrada_id, telefono, cuerpo, huella, estado, no_antes, creado_en) values (?,?,?,?,?,?,?,?) on conflict (entrada_id) do nothing", a.id(), e.id, e.telefono, texto, huella, linea.envia() ? "PENDIENTE" : "RETENIDO", ts(0), ts(0)); }

    private record Envio(Long id, Long acceso, String telefono, String cuerpo, String huella, int intentos) { }
    /** Manda uno. Antes vuelve a comprobar a la persona: si la suspendieron o cambiaron sus permisos mientras se escribía la respuesta, no sale. */
    private boolean uno() {
        Envio s = jdbc.query("update asistente_envio set estado = 'ENVIANDO', intentos = intentos + 1, no_antes = ? where id = (select id from asistente_envio where estado = 'PENDIENTE' and no_antes <= ? order by id limit 1 for update skip locked) returning id, acceso_id, telefono, cuerpo, huella, intentos", (x, i) -> new Envio(x.getLong(1), x.getLong(2), x.getString(3), x.getString(4), x.getString(5), x.getInt(6)), ts(300), ts(0)).stream().findFirst().orElse(null); if (s == null) return false;
        Acceso a = accesos.ver(s.acceso).orElse(null); boolean aviso = s.huella.equals("aviso"); String no = a == null || !a.telefono().equals(s.telefono) || a.estado().equals("REVOCADO") ? "El acceso ya no corresponde a ese número" : !aviso && accesos.impide(a) != null ? "El acceso dejó de estar vigente" : !aviso && !accesos.huella(a, accesos.permisos(a)).equals(s.huella) ? "Cambiaron sus permisos" : null;
        if (no != null) { jdbc.update("update asistente_envio set estado = 'CANCELADO', error = ? where id = ?", no, s.id); return true; } if (!linea.envia()) { jdbc.update("update asistente_envio set estado = 'RETENIDO' where id = ?", s.id); return true; }
        try { String id = linea.enviar(s.telefono, s.cuerpo); jdbc.update("update asistente_envio set estado = 'ENVIADO', wa_id = ?, enviado_en = ?, error = null where id = ?", id, ts(0), s.id);
        } catch (Whatsapp.Error x) { if (x.seguro && x.reintentar && s.intentos < INTENTOS) jdbc.update("update asistente_envio set estado = 'PENDIENTE', error = ?, no_antes = ? where id = ?", x.getMessage(), ts(30L * s.intentos), s.id); else jdbc.update("update asistente_envio set estado = 'FALLIDO', error = ? where id = ?", x.getMessage(), s.id);
        } catch (RuntimeException x) { jdbc.update("update asistente_envio set estado = 'FALLIDO', error = ? where id = ?", x.getClass().getSimpleName(), s.id); }
        return true;
    }
    /** Los recordatorios que ya tocan, solo a quien hoy sí se le puede atender. */
    public void recordar() {
        solicitudes.vencer(); String modo = linea.estado(); if (!linea.envia() || modo.equals("MANTENIMIENTO")) return;
        for (var s : solicitudes.tocan()) { Acceso a = accesos.ver(s.accesoId()).orElse(null); if (a != null && accesos.impide(a) == null && (!modo.equals("PRUEBAS") || a.prueba()) && accesos.permisos(a).contains("acciones.solicitudes")) solicitudes.avisar(s); }
    }
    /** Lo viejo se borra; lo que quedó a medias por un reinicio no se repite, porque pudo haber salido. */
    public void limpiar() {
        jdbc.update("update asistente_envio set estado = 'FALLIDO', error = 'No se sabe si salió: Salvia se reinició' where estado = 'ENVIANDO' and no_antes < ?", ts(0)); long dias = linea.numero("retencion_dias") * 86_400L;
        jdbc.update("delete from asistente_mensaje where en < ?", ts(-Math.max(dias, 32 * 86_400L))); jdbc.update("delete from asistente_envio where creado_en < ?", ts(-dias)); jdbc.update("delete from asistente_entrada where recibida_en < ? and estado in ('HECHA','IGNORADA','FALLIDA')", ts(-dias)); jdbc.update("delete from asistente_memoria where usada_en < ?", ts(-7 * 86_400L));
    }

    /** Lo que corre solo. Con el asistente apagado en Render no hace nada. */
    @Component @ConditionalOnProperty(name = "jlprime.tareas", matchIfMissing = true)
    static class Vueltas {
        private final Cola cola; private final Linea linea; Vueltas(Cola cola, Linea linea) { this.cola = cola; this.linea = linea; }
        @Scheduled(fixedDelay = 700, initialDelay = 8_000) public void entrada() { if (linea.encendida()) for (Entrada e : cola.apartar()) Thread.startVirtualThread(() -> cola.procesar(e)); }
        @Scheduled(fixedDelay = 700, initialDelay = 8_300) public void salida() { if (linea.encendida()) for (int i = 0; i < 20 && cola.uno(); i++) { } }
        @Scheduled(fixedDelay = 60_000, initialDelay = 60_000) public void recordatorios() { if (linea.encendida()) cola.recordar(); }
        @Scheduled(fixedDelay = 3_600_000, initialDelay = 300_000) public void limpieza() { cola.limpiar(); }
    }
}
