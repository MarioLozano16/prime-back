package com.jlprime.api.piloto;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Entrega el caso en 21Online y lo comprueba releyendo el expediente. Solo lo llama el piloto, ya con el teléfono y la conversación verificados. */
@Component
public class Canalizador {
    static final int INTENTOS = 5, LARGO_NOTA = 500; /** Lo que espera más que esto ya pudo asignarse a mano: no se manda solo. */ static final java.time.Duration VIGENCIA = java.time.Duration.ofHours(2); private static final List<String> A_MANO = List.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_CONFIRMADA");
    public record Entrega(long id, long caso, int prueba, Long asesorId, String quien, String motivo, String nota, String estado, String expediente, int intentos, Instant noAntes, String detalle, Instant creada) { }
    private final JdbcTemplate jdbc; private final Destino21 destino; private final Simulador simulador; private final Repos.Asesores asesores; private final Reloj reloj; private final boolean permitido;
    public Canalizador(JdbcTemplate jdbc, Destino21 destino, Simulador simulador, Repos.Asesores asesores, Reloj reloj, @Value("${jlprime.c21.asignar:false}") boolean permitido) { this.permitido = permitido; this.jdbc = jdbc; this.destino = destino; this.simulador = simulador; this.asesores = asesores; this.reloj = reloj; }

    public Optional<Entrega> de(Piloto.Caso c) {
        return jdbc.query("select * from piloto_canalizacion where caso_id = ? and prueba = ?", (r, i) -> new Entrega(r.getLong("id"), r.getLong("caso_id"), r.getInt("prueba"), (Long) r.getObject("asesor_id"), r.getString("quien"), r.getString("motivo"), r.getString("nota"), r.getString("estado"), r.getString("expediente"), r.getInt("intentos"), r.getTimestamp("no_antes").toInstant(), r.getString("detalle"), r.getTimestamp("creado_en").toInstant()), c.id(), c.prueba()).stream().findFirst();
    }
    /** En qué va el caso, de principio a fin. */
    public String etapa(Piloto.Caso c) {
        var e = de(c); if (e.isPresent()) return e.get().estado; if (c.estado().equals("HUMANO")) return "ATENCION_HUMANA"; if (c.estado().equals("ENTREGADO")) return "PENDIENTE_ASIGNACION";
        if (!Recomendador.lista(c.perfil().get("confirmadas")).isEmpty()) return "INTERES_CONFIRMADO"; if (c.perfil().get("operacion") != null && c.perfil().get("tipo_inmueble") != null) return "PERFILADO"; return c.saludado() ? "ATENDIENDO_IA" : "RECIBIDO";
    }
    /** Una por prueba. Mientras nadie la haya tomado, sigue a lo último que confirmó el cliente. */
    void preparar(Piloto.Caso c, List<Map<String, Object>> opciones) {
        if (c.simulado()) return; var antes = de(c); if (antes.isPresent() && !antes.get().estado.equals("PENDIENTE_ASIGNACION")) return;
        var r = simulador.decidir(c); String nota = simulador.nota(c, opciones); var ya = Piloto.ts(reloj.ahora());
        jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, no_antes, creado_en, cambiado_en) values (?,?,?,?,?,?,?,?,?) on conflict (caso_id, prueba) do update set asesor_id = excluded.asesor_id, quien = excluded.quien, motivo = excluded.motivo, nota = excluded.nota, cambiado_en = excluded.cambiado_en where piloto_canalizacion.estado = 'PENDIENTE_ASIGNACION'", c.id(), c.prueba(), r.asesorId(), r.quien(), r.motivo(), nota, ya, ya, ya);
    }
    /** Un paso. Devuelve lo que Dirección debe saber, o null. */
    String avanzar(Piloto.Caso c, String telefono) {
        Entrega e = de(c).orElse(null); if (e == null || reloj.ahora().isBefore(e.noAntes) || List.of("NOTIFICACION_CONFIRMADA", "ATENCION_HUMANA", "ERROR_ASIGNACION").contains(e.estado)) return null;
        if (falta() != null) { if (e.estado.equals("PENDIENTE_ASIGNACION")) cambia(e, e.estado, falta(), 60); return null; }
        if (List.of("PENDIENTE_ASIGNACION", "ASIGNACION_EN_PROCESO").contains(e.estado) && e.creada.isBefore(reloj.ahora().minus(VIGENCIA))) return error(e, "Esperó más de " + VIGENCIA.toHours() + " horas y pudo asignarse a mano: revise el expediente");
        if (e.asesorId == null) { cambia(e, e.estado, "La asigna una persona: " + e.motivo, 300); return null; }
        Asesor a = asesores.findById(e.asesorId).orElseThrow();
        try {
            if (e.estado.equals("ASIGNADO_EN_21ONLINE") || e.estado.equals("NOTIFICACION_ENVIADA")) return aviso(e, a);
            Destino21.Expediente x = unico(telefono); boolean suyo = a.id.equals(x.asesorId());
            if (!suyo && x.atiende()) return error(e, "Ya lo atiende " + x.responsable() + ": no se le quita");
            if (jdbc.update("update piloto_canalizacion set estado = 'ASIGNACION_EN_PROCESO', expediente = ?, intentos = intentos + 1, cambiado_en = ? where id = ? and estado in ('PENDIENTE_ASIGNACION','ASIGNACION_EN_PROCESO')", x.id(), Piloto.ts(reloj.ahora()), e.id) == 0) return null;
            for (String n : partes(e.nota, "Folio JLP-" + e.id)) { String folio = n.substring(n.lastIndexOf('\n') + 1); if (x.notas().stream().noneMatch(y -> y.contains(folio))) destino.anotar(x.id(), n); }       // el folio evita repetir la que ya quedó
            if (!suyo) destino.asignar(x.id(), a);
            Destino21.Expediente y = unico(telefono); if (!y.id().equals(x.id()) || !a.id.equals(y.asesorId())) throw new Destino21.Error("Se pidió, pero el expediente no muestra a " + a.nombre, true);
            jdbc.update("update piloto_canalizacion set estado = 'ASIGNADO_EN_21ONLINE', asignado_en = ?, comprobo = 'sistema', detalle = 'Comprobado en el expediente', no_antes = ?, cambiado_en = ? where id = ?", Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), e.id);
            return "Asignado en 21Online a " + a.nombre + " y comprobado en el expediente. Falta comprobar el aviso.";
        } catch (Destino21.Error z) {
            if (!z.reintentar || e.intentos + 1 >= INTENTOS) return error(e, z.getMessage());
            jdbc.update("update piloto_canalizacion set intentos = ? where id = ?", e.intentos + 1, e.id); cambia(e, de(c).orElse(e).estado, z.getMessage(), 30L << e.intentos); return null;
        }
    }
    /** Primero el permiso de Render y luego la conexión: agregarla no la enciende. */
    private String falta() { return destino.falta() != null ? destino.falta() : permitido ? null : "La asignación en 21Online está apagada en Render (C21_ASSIGN_ENABLED)"; }
    /** 21Online corta las notas a 500 letras y no avisa: van en partes, por renglones enteros y con folio. */
    static List<String> partes(String nota, String folio) {
        int cabe = LARGO_NOTA - folio.length() - 10; var r = new ArrayList<String>(); String va = "";
        for (String l : nota.replaceAll("\n{2,}", "\n").split("\n")) while (true) {
            String x = va.isEmpty() ? l : va + "\n" + l; if (x.length() <= cabe) { va = x; break; }
            if (!va.isEmpty()) { r.add(va); va = ""; continue; }
            int i = l.lastIndexOf(' ', cabe); if (i < 1) i = cabe; r.add(l.substring(0, i)); l = l.substring(i).strip();
        }
        if (!va.isEmpty()) r.add(va); int n = r.size(); for (int i = 0; i < n; i++) r.set(i, r.get(i) + "\n" + folio + " " + (i + 1) + "/" + n + "."); return r;
    }
    private Destino21.Expediente unico(String telefono) {
        var xs = destino.buscar(telefono).stream().filter(x -> telefono.equals(Permiso.completo(x.telefono()))).toList();
        if (xs.isEmpty()) throw new Destino21.Error("Todavía no aparece su expediente en 21Online", true); if (xs.size() > 1) throw new Destino21.Error("Tiene " + xs.size() + " expedientes en 21Online: hay que elegir a mano", false); return xs.getFirst();
    }
    private String aviso(Entrega e, Asesor a) {
        var v = destino.aviso(e.expediente, a); if (v == Destino21.Aviso.SIN_DATO) { cambia(e, e.estado, "21Online no informa si se le avisó", 300); return null; }
        String s = v == Destino21.Aviso.CONFIRMADO ? "NOTIFICACION_CONFIRMADA" : "NOTIFICACION_ENVIADA"; if (s.equals(e.estado)) { cambia(e, s, "Enviado, sin confirmar", 60); return null; }
        jdbc.update("update piloto_canalizacion set notificado_en = coalesce(notificado_en, ?) where id = ?", Piloto.ts(reloj.ahora()), e.id); cambia(e, s, null, 60); return s.equals("NOTIFICACION_CONFIRMADA") ? a.nombre + " recibió el aviso." : "Se envió el aviso a " + a.nombre + "; falta que se confirme.";
    }
    private String error(Entrega e, String m) { cambia(e, "ERROR_ASIGNACION", m, 0); return "No se pudo asignar en 21Online: " + m + ". Hay que asignarlo a mano."; }
    private void cambia(Entrega e, String estado, String detalle, long segundos) { jdbc.update("update piloto_canalizacion set estado = ?, detalle = ?, no_antes = ?, cambiado_en = ? where id = ? and estado <> 'ATENCION_HUMANA'", estado, detalle, Piloto.ts(reloj.ahora().plusSeconds(segundos)), Piloto.ts(reloj.ahora()), e.id); }
    /** Contestó una persona: ya no hay nada que entregar. */
    void humano(long caso) { jdbc.update("update piloto_canalizacion k set estado = 'ATENCION_HUMANA', detalle = 'Contestó una persona', cambiado_en = ? from piloto_caso c where c.id = k.caso_id and k.prueba = c.prueba and c.id = ?", Piloto.ts(reloj.ahora()), caso); }
    /** Lo vio una persona en 21Online. Queda su nombre. */
    public void comprobar(long id, String estado, String quien) {
        if (!A_MANO.contains(estado)) throw new IllegalArgumentException("Ese estado no se marca a mano"); var ya = Piloto.ts(reloj.ahora()); boolean aviso = estado.equals("NOTIFICACION_CONFIRMADA");
        if (jdbc.update("update piloto_canalizacion set estado = ?, comprobo = ?, detalle = ?, asignado_en = coalesce(asignado_en, ?), notificado_en = case when ? then ? else notificado_en end, cambiado_en = ? where id = ? and estado = any(?)", ps -> {
            ps.setString(1, estado); ps.setString(2, quien); ps.setString(3, "Lo comprobó " + quien); ps.setTimestamp(4, ya); ps.setBoolean(5, aviso); ps.setTimestamp(6, ya); ps.setTimestamp(7, ya); ps.setLong(8, id);
            ps.setArray(9, ps.getConnection().createArrayOf("text", aviso ? new String[]{"ASIGNADO_EN_21ONLINE", "NOTIFICACION_ENVIADA"} : new String[]{"PENDIENTE_ASIGNACION", "ASIGNACION_EN_PROCESO", "ERROR_ASIGNACION"}));
        }) == 0) throw new IllegalArgumentException(aviso ? "Primero debe quedar asignado" : "Esa entrega ya avanzó");
    }
    /** Lo que se puede afirmar hoy, sin suponer. */
    String situacion(Piloto.Caso c) {
        var e = de(c).orElse(null); String s = e == null ? "PENDIENTE_ASIGNACION" : e.estado;
        return switch (s) { case "ASIGNADO_EN_21ONLINE" -> "Asignado a " + e.quien + " en 21Online. El aviso no está comprobado"; case "NOTIFICACION_ENVIADA" -> "Asignado a " + e.quien + ". Aviso enviado, sin confirmar"; case "NOTIFICACION_CONFIRMADA" -> "Asignado a " + e.quien + " y avisado"; case "ATENCION_HUMANA" -> "Ya lo atiende una persona"; case "ERROR_ASIGNACION" -> "No se pudo asignar: " + e.detalle; case "ASIGNACION_EN_PROCESO" -> "Asignación en proceso, sin comprobar"; default -> "Por canalizar en 21Online" + (falta() == null ? "" : ": " + falta()) + "\nSalvia no asignó ni avisó a nadie"; };
    }
}
