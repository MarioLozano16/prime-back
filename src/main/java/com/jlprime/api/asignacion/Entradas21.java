package com.jlprime.api.asignacion;

import com.jlprime.api.c21.Espejo21;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/**
 * Registra en 21Online, con su propiedad, a quien llenó un formulario ANTES de escribir por WhatsApp. No sirve para quien ya escribió: 21Online ya lo creó y repartió.
 * Cada solicitud se manda una sola vez. Si no se sabe si llegó, se busca al prospecto por la API; nunca se repite el envío.
 */
@Component
public class Entradas21 {
    private static final Duration PAUSA = Duration.ofMinutes(2), LIMITE = Duration.ofMinutes(30);
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Control control; private final FuenteLeads21 fuente; private final Espejo21 espejo; private final Repos.Propiedades propiedades; private final Repos.Asesores asesores; private final Reloj reloj; private final ObjectMapper json = new ObjectMapper();
    public Entradas21(JdbcTemplate jdbc, TransactionTemplate tx, Control control, FuenteLeads21 fuente, Espejo21 espejo, Repos.Propiedades propiedades, Repos.Asesores asesores, Reloj reloj) { this.jdbc = jdbc; this.tx = tx; this.control = control; this.fuente = fuente; this.espejo = espejo; this.propiedades = propiedades; this.asesores = asesores; this.reloj = reloj; }
    private record Fila(long id, String estado, String telefono, long propiedad, String datos, Instant enviada) { }

    /** Por qué no se manda nada; null si se puede. */
    public String falta() { return fuente.falta() != null ? fuente.falta() : control.detenido() ? "Está puesto el paro de emergencia" : !control.activo("fuente_leads") ? "Está apagado" : null; }

    /** Guarda la solicitud. Falso si ya se tenía: el mismo aviso repetido o la misma persona pidiendo la misma propiedad. */
    public boolean pedir(FuenteLeads21.Solicitud s) {
        String tel = Relaciones.diez(s.telefono()); if (s.origen() == null || s.origen().isBlank() || s.nombre() == null || s.nombre().isBlank() || tel == null) throw new IllegalArgumentException("Hacen falta origen, nombre y un teléfono completo");
        Propiedad p = propiedades.porClave(s.propiedad()).filter(x -> !x.prueba).orElseThrow(() -> new IllegalArgumentException("Esa clave no está en el inventario")); Timestamp ya = Timestamp.from(reloj.ahora());
        return jdbc.update("insert into entrada21(origen, telefono, propiedad_id, datos, creada_en, no_antes) values (?, ?, ?, ?::jsonb, ?, ?) on conflict do nothing", s.origen(), tel, p.id, json.writeValueAsString(s), ya, ya) == 1;
    }
    public void vuelta() {
        if (falta() != null || jdbc.queryForObject("select count(*) from entrada21 where estado in ('PENDIENTE','ENVIANDO','VERIFICANDO') and no_antes <= ?", Integer.class, Timestamp.from(reloj.ahora())) == 0 || !control.hayCupo()) return;
        espejo.prospectos(); if (!espejo.listo("Lead")) return;      // sin una lectura buena no se sabe quién ya existe
        for (int i = 0; i < 20 && falta() == null && una(); i++) { }
    }

    /** Se aparta y se anota «ENVIANDO» antes de llamar: si el servidor se cae a la mitad, al volver solo se comprueba. */
    boolean una() {
        Instant ahora = reloj.ahora(); Fila f;
        try { f = tx.execute(t -> {
            Fila x = jdbc.query("select id, estado, telefono, propiedad_id, datos::text, enviada_en from entrada21 where estado in ('PENDIENTE','ENVIANDO','VERIFICANDO') and no_antes <= ? order by id limit 1 for update skip locked", (r, i) -> new Fila(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getString(5), r.getTimestamp(6) == null ? null : r.getTimestamp(6).toInstant()), Timestamp.from(ahora)).stream().findFirst().orElse(null);
            if (x == null) return null; boolean nueva = x.estado.equals("PENDIENTE"); String ya = nueva ? yaEsta(x.telefono) : null; if (ya != null) { fin(x.id, "YA_EXISTIA", ya, null); return x; }
            jdbc.update("update entrada21 set estado = ?, enviada_en = coalesce(enviada_en, ?), no_antes = ? where id = ?", nueva ? "ENVIANDO" : "VERIFICANDO", Timestamp.from(ahora), Timestamp.from(ahora.plus(PAUSA)), x.id); return x;
        }); } catch (DuplicateKeyException e) { return jdbc.update("update entrada21 set no_antes = ? where id = (select e.id from entrada21 e where e.estado = 'PENDIENTE' and e.no_antes <= ? order by e.id limit 1)", Timestamp.from(ahora.plus(PAUSA)), Timestamp.from(ahora)) > 0; }      // otra solicitud de esa persona va en camino
        if (f == null) return false; if (!f.estado.equals("PENDIENTE")) { comprueba(f, ahora); return true; }
        if (jdbc.queryForObject("select estado from entrada21 where id = ?", String.class, f.id).equals("YA_EXISTIA")) return true;
        try { fuente.mandar(json.readValue(f.datos, FuenteLeads21.Solicitud.class)); sigue(f.id, "21Online la recibió; falta ver al prospecto"); }
        catch (FuenteLeads21.Rechazo e) { fin(f.id, "RECHAZADA", e.getMessage(), null); }
        catch (RuntimeException e) { sigue(f.id, "No se sabe si 21Online la recibió: se busca al prospecto, no se repite"); }
        return true;
    }
    /** Que no aparezca en la API no basta: si ya escribió por WhatsApp, 21Online lo tiene o lo está creando. */
    private String yaEsta(String tel) {
        if (!leads(tel).isEmpty()) return "Ya estaba en 21Online: no se sabe si volver a mandarlo lo actualiza o lo duplica";
        return jdbc.queryForObject("select count(*) from zernio_evento where telefono = ?", Integer.class, tel) > 0 ? "Ya había escrito por WhatsApp: 21Online crea y reparte a ese prospecto" : null;
    }
    private List<JsonNode> leads(String tel) { return jdbc.queryForList("select datos::text from espejo21 where tipo = 'Lead' and retirado_en is null and telefonos21(datos) @> array[?]::text[]", String.class, tel).stream().map(x -> json.readTree(x)).toList(); }
    private void comprueba(Fila f, Instant ahora) {
        List<JsonNode> xs = leads(f.telefono); if (xs.size() > 1) { fin(f.id, "INCIDENCIA", "Quedaron " + xs.size() + " prospectos con ese teléfono: únanlos en 21Online", null); return; }
        if (xs.isEmpty()) { if (f.enviada.isBefore(ahora.minus(LIMITE))) fin(f.id, "INCIDENCIA", "No aparece en 21Online. Búsquenlo allá; Salvia no lo vuelve a mandar", null); else sigue(f.id, "Todavía no aparece en 21Online"); return; }
        JsonNode x = xs.getFirst(); Propiedad p = propiedades.findById(f.propiedad).orElseThrow(); String de = x.path("AssignedMemberKey").asString(""), captador = p.captadorId == null ? null : asesores.findById(p.captadorId).map(a -> a.externoId).orElse(null);
        boolean casa = p.clave.replaceAll("--\\d+$", "").equalsIgnoreCase(x.path("InterestListingKey").asString("")), suya = captador != null && captador.equals(de);
        fin(f.id, casa && suya ? "CONFIRMADA" : "DIFERENTE", casa && suya ? "Quedó con su propiedad y con quien la captó" : !casa ? "Se creó sin la propiedad que pidió" : "Tiene la propiedad, pero no quedó con quien la captó", x.path("LeadKey").asString(null));
    }
    private void sigue(long id, String detalle) { jdbc.update("update entrada21 set estado = 'VERIFICANDO', detalle = ?, no_antes = ? where id = ?", detalle, Timestamp.from(reloj.ahora().plus(PAUSA)), id); }
    /** Al cerrar se borran sus datos: ya están en 21Online o en el formulario de origen. */
    private void fin(long id, String estado, String detalle, String lead) { jdbc.update("update entrada21 set estado = ?, detalle = ?, lead_key = ?, cerrada_en = ?, datos = null where id = ?", estado, detalle, lead, Timestamp.from(reloj.ahora()), id); }
}
