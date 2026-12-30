package com.jlprime.api.piloto;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Entrega el caso en 21Online y lo comprueba releyendo el expediente. Solo lo llama el piloto, ya con el teléfono y la conversación verificados. */
@Component
public class Canalizador {
    static final int INTENTOS = 5, LARGO_NOTA = 500; /** Lo que espera más que esto ya pudo asignarse a mano: no se manda solo. */ static final java.time.Duration VIGENCIA = java.time.Duration.ofHours(2); private static final List<String> A_MANO = List.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_CONFIRMADA");
    public record Entrega(long id, long caso, int prueba, Long asesorId, String quien, String motivo, String nota, String estado, String expediente, int intentos, Instant noAntes, String detalle, Instant creada, String comprobo, Instant asignada, int avisos, Instant recordada, Long siguiente, List<Long> relevados) { }
    private final JdbcTemplate jdbc; private final Destino21 destino; private final Simulador simulador; private final Repos.Asesores asesores; private final Reloj reloj; private final Datos d; private final Permiso permiso; private final boolean permitido;
    public Canalizador(JdbcTemplate jdbc, Destino21 destino, Simulador simulador, Repos.Asesores asesores, Reloj reloj, Datos d, Permiso permiso, @Value("${jlprime.c21.asignar:false}") boolean permitido) { this.d = d; this.permiso = permiso; this.permitido = permitido; this.jdbc = jdbc; this.destino = destino; this.simulador = simulador; this.asesores = asesores; this.reloj = reloj; }

    /** El prospecto más reciente de ese teléfono según la última lectura de 21Online. */
    static final String EN_21 = "from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and telefonos21(e.datos) @> array[right(", ULTIMO = ", 10)] order by e.datos->>'OriginalEntryTimestamp' desc nulls last limit 1";
    /** Quién lo tiene en 21Online: «clave» y «nombre». Vacío si no consta. */
    Map<String, Object> en21(String telefono) {
        return telefono == null ? Map.of() : jdbc.queryForList("select x.clave, m.datos->>'MemberFullName' nombre from (select e.datos->>'AssignedMemberKey' clave " + EN_21 + "?::text" + ULTIMO + ") x join espejo21 m on m.tipo = 'Member' and m.llave = x.clave", telefono).stream().findFirst().orElse(Map.of());
    }
    /** Su asesor lo abrió en Salvia: queda la hora de la primera vez. */
    boolean visto(long caso, int prueba, long asesor) { return jdbc.update("update piloto_canalizacion set visto_en = ? where caso_id = ? and prueba = ? and asesor_id = ? and visto_en is null", Piloto.ts(reloj.ahora()), caso, prueba, asesor) > 0; }
    /** Aviso a Dirección en Salvia mientras el asistente no pueda atender; null lo quita. */
    void detenido(String m) {
        if (m == null) d.resolver("ASISTENTE_DETENIDO"); else if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where lead_id is null and tipo = 'ASISTENTE_DETENIDO' and not resuelta)", Boolean.class))) d.aviso("ASISTENTE_DETENIDO", "Centurionsito lleva más de cinco minutos sin poder atender WhatsApp: " + m + ". Sigue intentando solo; mientras tanto, contesten desde 21Online.");
    }

    public Optional<Entrega> de(Piloto.Caso c) {
        return jdbc.query("select * from piloto_canalizacion where caso_id = ? and prueba = ?", (r, i) -> new Entrega(r.getLong("id"), r.getLong("caso_id"), r.getInt("prueba"), (Long) r.getObject("asesor_id"), r.getString("quien"), r.getString("motivo"), r.getString("nota"), r.getString("estado"), r.getString("expediente"), r.getInt("intentos"), r.getTimestamp("no_antes").toInstant(), r.getString("detalle"), r.getTimestamp("creado_en").toInstant(), r.getString("comprobo"), en(r, "asignado_en"), r.getInt("avisos"), en(r, "recordado_en"), (Long) r.getObject("siguiente_id"), List.of((Long[]) r.getArray("relevados").getArray())), c.id(), c.prueba()).stream().findFirst();
    }
    private static Instant en(java.sql.ResultSet r, String k) throws java.sql.SQLException { var t = r.getTimestamp(k); return t == null ? null : t.toInstant(); }
    /** En qué va el caso, de principio a fin. */
    public String etapa(Piloto.Caso c) {
        var e = de(c); if (e.isPresent()) return e.get().estado; if (c.estado().equals("HUMANO")) return "ATENCION_HUMANA"; if (c.estado().equals("ENTREGADO")) return "PENDIENTE_ASIGNACION";
        if (!Recomendador.lista(c.perfil().get("confirmadas")).isEmpty()) return "INTERES_CONFIRMADO"; if (c.perfil().get("operacion") != null && c.perfil().get("tipo_inmueble") != null) return "PERFILADO"; return c.saludado() ? "ATENDIENDO_IA" : "RECIBIDO";
    }
    /** Una por prueba. Mientras nadie la haya tomado, sigue a lo último que confirmó el cliente. */
    void preparar(Piloto.Caso c, List<Map<String, Object>> opciones) {
        if (c.simulado()) return; var antes = de(c); if (antes.isPresent() && !antes.get().estado.equals("PENDIENTE_ASIGNACION")) return;
        var r = simulador.decidir(c); String nota = simulador.nota(c, opciones); var ya = Piloto.ts(reloj.ahora());
        jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, no_antes, creado_en, cambiado_en, turno_en) values (?,?,?,?,?,?,?,?,?,?) on conflict (caso_id, prueba) do update set asesor_id = case when cardinality(piloto_canalizacion.relevados) = 0 then excluded.asesor_id else piloto_canalizacion.asesor_id end, quien = case when cardinality(piloto_canalizacion.relevados) = 0 then excluded.quien else piloto_canalizacion.quien end, motivo = case when cardinality(piloto_canalizacion.relevados) = 0 then excluded.motivo else piloto_canalizacion.motivo end, turno_en = case when cardinality(piloto_canalizacion.relevados) > 0 or piloto_canalizacion.quien = excluded.quien then piloto_canalizacion.turno_en else excluded.turno_en end, avisos = case when cardinality(piloto_canalizacion.relevados) > 0 or piloto_canalizacion.quien = excluded.quien then piloto_canalizacion.avisos else 0 end, nota = excluded.nota, cambiado_en = excluded.cambiado_en, visto_en = case when piloto_canalizacion.asesor_id is not distinct from excluded.asesor_id then piloto_canalizacion.visto_en end where piloto_canalizacion.estado = 'PENDIENTE_ASIGNACION'", c.id(), c.prueba(), r.asesorId(), r.quien(), r.motivo(), nota, ya, ya, ya, ya);
        if (c.telefono().equals(permiso.telefono()) || antes.isPresent() && (!antes.get().relevados.isEmpty() || antes.get().quien.equals(r.quien()))) return;
        Map<String, Object> alla = en21(c.telefono()); boolean igual = r.asesorId() != null && alla.get("clave") != null && asesores.findById(r.asesorId()).map(a -> alla.get("clave").equals(a.externoId)).orElse(false);
        d.aviso("ASISTENTE_ENTREGA", "Centurionsito entregó un prospecto (termina en " + c.telefono().substring(Math.max(0, c.telefono().length() - 4)) + ") a " + r.quien() + ": " + r.motivo() + ". " + (igual ? "En 21Online ya lo tiene." : (alla.isEmpty() ? "En 21Online todavía no consta quién lo tiene" : "En 21Online lo tiene " + alla.get("nombre")) + ": falta asignarlo allá a mano."));
    }
    /** Un paso. Devuelve lo que Dirección debe saber, o null. */
    String avanzar(Piloto.Caso c, String telefono) {
        Entrega e = de(c).orElse(null); if (e == null || reloj.ahora().isBefore(e.noAntes) || List.of("ATENCION_HUMANA", "ERROR_ASIGNACION").contains(e.estado)) return null;
        if (falta() != null) { if (e.estado.equals("PENDIENTE_ASIGNACION")) cambia(e, e.estado, falta(), 60); return plazo(e, c); }
        if (List.of("PENDIENTE_ASIGNACION", "ASIGNACION_EN_PROCESO").contains(e.estado) && e.creada.isBefore(reloj.ahora().minus(VIGENCIA))) return error(e, "Esperó más de " + VIGENCIA.toHours() + " horas y pudo asignarse a mano: revise el expediente");
        if (e.asesorId == null) { cambia(e, e.estado, "La asigna una persona: " + e.motivo, 300); return null; }
        Asesor a = asesores.findById(e.asesorId).orElseThrow();
        try {
            if (List.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_ENVIADA", "NOTIFICACION_CONFIRMADA").contains(e.estado)) { String r = vigila(e, a, telefono); e = de(c).orElseThrow(); return r != null || e.estado.equals("NOTIFICACION_CONFIRMADA") || !a.id.equals(e.asesorId) || e.estado.equals("ATENCION_HUMANA") ? r : aviso(e, a); }
            Destino21.Expediente x = unico(telefono); boolean suyo = a.id.equals(x.asesorId());
            if (!suyo && x.atiende()) return error(e, "Ya lo atiende " + x.responsable() + ": no se le quita");
            if (jdbc.update("update piloto_canalizacion set estado = 'ASIGNACION_EN_PROCESO', expediente = ?, intentos = intentos + 1, cambiado_en = ? where id = ? and estado in ('PENDIENTE_ASIGNACION','ASIGNACION_EN_PROCESO')", x.id(), Piloto.ts(reloj.ahora()), e.id) == 0) return null;
            for (String n : partes(e.nota, "Folio JLP-" + e.id)) { String folio = n.substring(n.lastIndexOf('\n') + 1); if (x.notas().stream().noneMatch(y -> y.contains(folio))) destino.anotar(x.id(), n); }       // el folio evita repetir la que ya quedó
            if (!suyo) destino.asignar(x.id(), a);
            Destino21.Expediente y = unico(telefono); if (!y.id().equals(x.id()) || !a.id.equals(y.asesorId())) throw new Destino21.Error("Se pidió, pero el expediente no muestra a " + a.nombre, true);
            jdbc.update("update piloto_canalizacion set estado = 'ASIGNADO_EN_21ONLINE', asignado_en = ?, comprobo = 'sistema', detalle = 'Comprobado en el expediente', no_antes = ?, cambiado_en = ? where id = ?", Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), e.id);
            return "Asignado en 21Online a " + a.nombre + " y comprobado en el expediente. Falta comprobar el aviso.";
        } catch (Destino21.Error z) {
            if (e.asignada != null && z.reintentar) {        // ya está asignado: solo se vuelve a leer; un relevo que no queda sí tiene límite
                Entrega y = de(c).orElse(e); if (y.siguiente != null) { if (y.intentos + 1 >= INTENTOS) return error(e, z.getMessage()); jdbc.update("update piloto_canalizacion set intentos = intentos + 1 where id = ?", e.id); }
                cambia(e, y.estado, z.getMessage(), 60); return null;
            }
            if (!z.reintentar || e.intentos + 1 >= INTENTOS) return error(e, z.getMessage());
            jdbc.update("update piloto_canalizacion set intentos = ? where id = ?", e.intentos + 1, e.id); cambia(e, de(c).orElse(e).estado, z.getMessage(), 30L << e.intentos); return null;
        }
    }
    /**
     * 21Online no releva solo a quien no contesta ni deja hacerlo por su API. Salvia mide el plazo en horario de oficina, elige a la guardia y le deja a Dirección el cambio.
     * En cuanto una persona contesta en Omnicanal, la entrega pasa a ATENCION_HUMANA y esto ya no corre.
     */
    private String plazo(Entrega e, Piloto.Caso c) {
        if (e.asesorId == null || e.avisos > 0) return null; Instant turno = jdbc.queryForObject("select turno_en from piloto_canalizacion where id = ?", java.sql.Timestamp.class, e.id).toInstant(); int plazo = d.numero(e.relevados.isEmpty() && !e.motivo.contains("uardia") ? "captador_minutos" : "guardia_minutos");
        if (Horario.minutos(turno, reloj.ahora()) < plazo) return null; String fin = e.quien + " no contestó en " + plazo + " minutos", m; var ya = new HashSet<>(e.relevados); ya.add(e.asesorId); Asesor s = e.motivo.startsWith(Simulador.SUYO) ? null : simulador.deGuardia(ya).orElse(null);
        if (s == null) { if (jdbc.update("update piloto_canalizacion set avisos = 1 where id = ? and avisos = 0", e.id) == 0) return null; m = fin + (e.motivo.startsWith(Simulador.SUYO) ? ". Ya era su cliente: no se le quita, decide Dirección." : ". No hay nadie de guardia que lo releve: decide Dirección."); }
        else { jdbc.update("update piloto_canalizacion set asesor_id = ?, quien = ?, motivo = ?, estado = 'PENDIENTE_ASIGNACION', comprobo = null, asignado_en = null, notificado_en = null, visto_en = null, relevados = relevados || ?::bigint, turno_en = ?, cambiado_en = ? where id = ? and estado <> 'ATENCION_HUMANA'", s.id, s.nombre, "Guardia: " + fin, e.asesorId, Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), e.id); m = fin + ". Le toca a " + s.nombre + ", de guardia: hay que pasarlo a mano en 21Online."; }
        if (!c.telefono().equals(permiso.telefono())) d.aviso("ASISTENTE_PLAZO", "Prospecto que termina en " + c.telefono().substring(Math.max(0, c.telefono().length() - 4)) + ": " + m); return m;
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
        var v = destino.aviso(e.expediente, a); if (v == Destino21.Aviso.SIN_DATO) { cambia(e, e.estado, e.detalle != null && e.detalle.startsWith("Nadie de guardia") ? e.detalle : "21Online no informa si se le avisó", 60); return null; }
        String s = v == Destino21.Aviso.CONFIRMADO ? "NOTIFICACION_CONFIRMADA" : "NOTIFICACION_ENVIADA"; if (s.equals(e.estado)) { cambia(e, s, "Enviado, sin confirmar", 60); return null; }
        jdbc.update("update piloto_canalizacion set notificado_en = coalesce(notificado_en, ?) where id = ?", Piloto.ts(reloj.ahora()), e.id); cambia(e, s, null, 60); return s.equals("NOTIFICACION_CONFIRMADA") ? a.nombre + " recibió el aviso." : "Se envió el aviso a " + a.nombre + "; falta que se confirme.";
    }
    /**
     * Recordatorios y relevo mientras nadie atienda: al captador a los 10 y 18 minutos y, a los 25, último aviso y pasa a la guardia. La guardia rota con sus propios tiempos.
     * Solo corre en horario de oficina y sobre lo que asignó Salvia. A un cliente que ya era de su asesor no se le cambia.
     */
    private String vigila(Entrega e, Asesor a, String telefono) {
        if (!"sistema".equals(e.comprobo) || e.asignada == null) return null;
        jdbc.update("update piloto_canalizacion set no_antes = ? where id = ?", Piloto.ts(reloj.ahora().plusSeconds(60)), e.id);
        Destino21.Expediente x = unico(telefono); boolean aMedias = e.siguiente != null && e.siguiente.equals(x.asesorId());
        if (!a.id.equals(x.asesorId()) && !aMedias) { cambia(e, "ATENCION_HUMANA", "En 21Online ahora lo tiene " + x.responsable(), 0); return "Alguien cambió el asesor en 21Online: Salvia ya no recuerda ni releva."; }
        if (x.atiende() && !aMedias) { cambia(e, "ATENCION_HUMANA", "Lo atiende " + a.nombre, 0); return a.nombre + " ya lo atiende: se cancelaron los recordatorios."; }
        boolean guardia = !e.relevados.isEmpty() || !e.motivo.equals(Simulador.CAPTO), protegido = e.motivo.startsWith(Simulador.SUYO); int plazo = d.numero(guardia ? "guardia_minutos" : "captador_minutos"); int[] tocan = d.numeros(guardia ? "guardia_recordatorios" : "captador_recordatorios");
        long van = Horario.minutos(e.asignada, reloj.ahora()), desdeElUltimo = e.recordada == null ? Long.MAX_VALUE : Horario.minutos(e.recordada, reloj.ahora()); int k = e.avisos;
        // Tras una caída no salen todos juntos: entre uno y otro se respeta su distancia.
        if (k < tocan.length) { if (van >= tocan[k] && (k == 0 || desdeElUltimo >= tocan[k] - tocan[k - 1])) return (recuerda(e, a, x, "Recordatorio " + (k + 1) + ": un prospecto espera su atención en la Bandeja Omnicanal.") ? "Recordatorio " : "21Online no aceptó el recordatorio ") + (k + 1) + " a " + a.nombre + " a los " + van + " minutos."; return null; }
        if (e.siguiente == null && (van < plazo || k > 0 && k == tocan.length && desdeElUltimo < plazo - tocan[k - 1])) return null;
        if (k == tocan.length) recuerda(e, a, x, protegido ? "Último aviso: su cliente sigue sin respuesta." : "Último aviso: el prospecto sigue sin atención y pasa a la guardia.");
        if (protegido) { if (k > tocan.length) return null; return a.nombre + " no ha atendido a su cliente. No se le quita: lo revisa Dirección."; }
        return releva(e, a, x, telefono);
    }
    /** Se anota antes de mandarlo: si se corta, es mejor perder un recordatorio que repetirlo. */
    private boolean recuerda(Entrega e, Asesor a, Destino21.Expediente x, String texto) {
        if (jdbc.update("update piloto_canalizacion set avisos = avisos + 1, recordado_en = ? where id = ? and avisos = ? and estado <> 'ATENCION_HUMANA'", Piloto.ts(reloj.ahora()), e.id, e.avisos) == 0) return false; try { destino.recordar(x.id(), a, texto); return true; } catch (Destino21.Error z) { return false; }       // el relevo no depende del recordatorio
    }
    private String releva(Entrega e, Asesor a, Destino21.Expediente x, String telefono) {
        var ya = new HashSet<>(e.relevados); ya.add(a.id); Asesor s = e.siguiente != null ? asesores.findById(e.siguiente).orElseThrow() : simulador.deGuardia(ya).orElse(null);
        if (s == null) { String m = "Nadie de guardia puede relevar a " + a.nombre; boolean dicho = m.equals(e.detalle); cambia(e, e.estado, m, 60); return dicho ? null : m + ": decide la oficina."; }
        if (e.siguiente == null) jdbc.update("update piloto_canalizacion set siguiente_id = ?, intentos = 0 where id = ?", s.id, e.id);       // si se corta aquí, al volver termina el mismo relevo
        if (!s.id.equals(x.asesorId())) { destino.asignar(x.id(), s); if (!s.id.equals(unico(telefono).asesorId())) throw new Destino21.Error("Se pidió el relevo, pero el expediente no muestra a " + s.nombre, true); }
        jdbc.update("update piloto_canalizacion set asesor_id = ?, quien = ?, motivo = ?, estado = 'ASIGNADO_EN_21ONLINE', detalle = 'Comprobado en el expediente', relevados = relevados || ?::bigint, siguiente_id = null, avisos = 0, recordado_en = null, notificado_en = null, asignado_en = ?, no_antes = ?, cambiado_en = ? where id = ? and estado <> 'ATENCION_HUMANA'", s.id, s.nombre, "Relevo: " + a.nombre + " no lo atendió a tiempo", a.id, Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), e.id);
        return "Relevo en 21Online: pasó de " + a.nombre + " a " + s.nombre + ", comprobado en el expediente.";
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
