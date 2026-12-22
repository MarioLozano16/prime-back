package com.jlprime.api.bot;

import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** Lo que la IA propone a Dirección espera aquí hasta que la misma persona lo confirme. Todo queda en la auditoría. */
@Component
public class Propuestas {
    public record Vista(Long id, String titulo, String resumen, Instant venceEn) { }
    public record Desenlace(String estado, String texto) { }
    private static final int MINUTOS = 10;
    private final Map<String, AccionDireccion> acciones = new TreeMap<>(); private final JdbcTemplate jdbc; private final Datos d; private final TransactionTemplate tx; private final ObjectMapper json;
    public Propuestas(ObjectProvider<AccionDireccion> todas, JdbcTemplate jdbc, Datos d, TransactionTemplate tx, ObjectMapper json) {
        todas.forEach(a -> acciones.put(a.nombre(), a)); this.jdbc = jdbc; this.d = d; this.tx = tx; this.json = json;
    }
    private boolean puede(Usuario u) { return !u.prueba && List.of("ADMIN", "DIRECCION").contains(u.rol) && d.ajuste("ia_acciones").equals("si"); }

    public List<Map<String, Object>> herramientas(Usuario u) {
        if (!puede(u)) return List.of();
        return acciones.values().stream().map(a -> Map.<String, Object>of("type", "function", "name", a.nombre(), "description", a.descripcion(), "strict", true,
                "parameters", Map.of("type", "object", "properties", a.parametros(), "required", List.copyOf(a.parametros().keySet()), "additionalProperties", false))).toList();
    }
    public Vista proponer(Usuario u, String nombre, String argumentos) {
        AccionDireccion a = acciones.get(nombre);
        if (a == null || !puede(u)) throw new IllegalArgumentException("Esa acción no está disponible");
        String resumen = a.resumen(leer(argumentos)); Instant ahora = d.reloj.ahora(), vence = ahora.plusSeconds(MINUTOS * 60L);
        return tx.execute(s -> {
            Long id = jdbc.queryForObject("insert into propuesta(usuario_id, accion, argumentos, titulo, resumen, creada_en, vence_en) values (?,?,?,?,?,?,?) returning id", Long.class, u.id, nombre, argumentos, a.titulo(), resumen, Timestamp.from(ahora), Timestamp.from(vence));
            d.auditar(u, "IA_PROPUSO", nombre + " #" + id, resumen);
            return new Vista(id, a.titulo(), resumen, vence);
        });
    }
    private JsonNode leer(String s) { try { return json.readTree(s); } catch (RuntimeException e) { throw new IllegalArgumentException("La propuesta llegó incompleta"); } }

    private record Fila(String accion, String argumentos, String resumen, String estado, Instant vence) { }
    public Desenlace resolver(Usuario u, Long id, boolean confirma) {
        try {
            return tx.execute(s -> {
                Fila f = jdbc.query("select accion, argumentos, resumen, estado, vence_en from propuesta where id = ? and usuario_id = ? for update", (rs, i) -> new Fila(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant()), id, u.id)
                        .stream().findFirst().orElseThrow(() -> new NoSuchElementException("propuesta"));
                if (!f.estado.equals("PENDIENTE")) throw new IllegalStateException("Esa propuesta ya se resolvió");
                if (!confirma) return cerrar(u, id, f.accion, "CANCELADA", "No se hizo ningún cambio.");
                if (!f.vence.isAfter(d.reloj.ahora())) return cerrar(u, id, f.accion, "VENCIDA", "La propuesta venció sin hacer cambios. Pídala de nuevo.");
                AccionDireccion a = acciones.get(f.accion);
                if (a == null || !puede(u)) return cerrar(u, id, f.accion, "CANCELADA", "Esa acción ya no está disponible. No se hizo ningún cambio.");
                JsonNode datos = leer(f.argumentos);
                if (!a.resumen(datos).equals(f.resumen)) return cerrar(u, id, f.accion, "VENCIDA", "Los datos cambiaron desde que se propuso. No se hizo ningún cambio.");
                return cerrar(u, id, f.accion, "HECHA", a.ejecutar(datos, u));
            });
        } catch (IllegalStateException | NoSuchElementException e) { throw e;
        } catch (RuntimeException e) {        // lo que haya hecho a medias ya se deshizo; queda constancia
            LoggerFactory.getLogger(Propuestas.class).error("La propuesta {} falló: {}", id, e.getClass().getSimpleName());
            return tx.execute(s -> cerrar(u, id, "propuesta", "FALLIDA", e instanceof IllegalArgumentException ? e.getMessage() : "No se pudo completar. No se hizo ningún cambio."));
        }
    }
    private Desenlace cerrar(Usuario u, Long id, String accion, String estado, String texto) {
        jdbc.update("update propuesta set estado = ?, resultado = ?, resuelta_en = ? where id = ?", estado, texto, Timestamp.from(d.reloj.ahora()), id);
        d.auditar(u, "IA_" + estado, accion + " #" + id, texto);
        return new Desenlace(estado, texto);
    }
}
