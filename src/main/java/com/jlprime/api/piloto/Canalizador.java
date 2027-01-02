package com.jlprime.api.piloto;

import com.jlprime.api.c21.*;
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
    /** Lo comprobó Salvia leyendo 21Online. */ static final String EL_21 = "21Online"; static final int INTENTOS = 5, LARGO_NOTA = 500; /** Lo que espera más que esto ya pudo asignarse a mano: no se manda solo. */ static final java.time.Duration VIGENCIA = java.time.Duration.ofHours(2); private static final List<String> A_MANO = List.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_CONFIRMADA");
    public record Entrega(long id, long caso, int prueba, Long asesorId, String quien, String motivo, String nota, String estado, String expediente, int intentos, Instant noAntes, String detalle, Instant creada, String comprobo, Instant asignada, int avisos, Instant recordada, Long siguiente, List<Long> relevados, Instant turno, Instant acepto, boolean noPuede, int recordatorios) { }
    /** Minutos que lleva y los que tiene en total. */ record Plazo(long van, long total) { }
    private final JdbcTemplate jdbc; private final Destino21 destino; private final Simulador simulador; private final Repos.Asesores asesores; private final Reloj reloj; private final Datos d; private final Permiso permiso; private final Lat21 lat; @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.asignacion.Operaciones robot; private final boolean permitido; private final Map<Long, Instant> leido = new java.util.concurrent.ConcurrentHashMap<>();
    public Canalizador(JdbcTemplate jdbc, Destino21 destino, Simulador simulador, Repos.Asesores asesores, Reloj reloj, Datos d, Permiso permiso, Lat21 lat, @Value("${jlprime.c21.asignar:false}") boolean permitido) { this.lat = lat; this.d = d; this.permiso = permiso; this.permitido = permitido; this.jdbc = jdbc; this.destino = destino; this.simulador = simulador; this.asesores = asesores; this.reloj = reloj; }

    /** El prospecto más reciente de ese teléfono según la última lectura de 21Online. */
    static final String EN_21 = "from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and telefonos21(e.datos) @> array[right(", ULTIMO = ", 10)] order by e.datos->>'OriginalEntryTimestamp' desc nulls last limit 1";
    /** Quién lo tiene en 21Online: «clave» y «nombre». Vacío si no consta. */
    public Map<String, Object> en21(String telefono) {
        return telefono == null ? Map.of() : jdbc.queryForList("select x.clave, m.datos->>'MemberFullName' nombre from (select e.datos->>'AssignedMemberKey' clave " + EN_21 + "?::text" + ULTIMO + ") x join espejo21 m on m.tipo = 'Member' and m.llave = x.clave", telefono).stream().findFirst().orElse(Map.of());
    }
    /** Su asesor lo abrió en Salvia: queda la hora de la primera vez. */
    boolean visto(long caso, int prueba, long asesor) { return jdbc.update("update piloto_canalizacion set visto_en = ? where caso_id = ? and prueba = ? and asesor_id = ? and visto_en is null", Piloto.ts(reloj.ahora()), caso, prueba, asesor) > 0; }
    /** Aviso a Dirección en Salvia mientras el asistente no pueda atender; null lo quita. */
    void detenido(String m) {
        if (m == null) d.resolver("ASISTENTE_DETENIDO"); else if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where lead_id is null and tipo = 'ASISTENTE_DETENIDO' and not resuelta)", Boolean.class))) d.urgente("ASISTENTE_DETENIDO", "Centurionsito lleva más de cinco minutos sin poder atender WhatsApp: " + m + ". Sigue intentando solo; mientras tanto, contesten desde 21Online.");
    }

    public Optional<Entrega> de(Piloto.Caso c) {
        return jdbc.query(ENTREGA + "caso_id = ? and prueba = ?", Canalizador::fila, c.id(), c.prueba()).stream().findFirst();
    }
    private static final String ENTREGA = "select * from piloto_canalizacion where ";
    private static Entrega fila(java.sql.ResultSet r, int i) throws java.sql.SQLException {
        return new Entrega(r.getLong("id"), r.getLong("caso_id"), r.getInt("prueba"), (Long) r.getObject("asesor_id"), r.getString("quien"), r.getString("motivo"), r.getString("nota"), r.getString("estado"), r.getString("expediente"), r.getInt("intentos"), r.getTimestamp("no_antes").toInstant(), r.getString("detalle"), r.getTimestamp("creado_en").toInstant(), r.getString("comprobo"), en(r, "asignado_en"), r.getInt("avisos"), en(r, "recordado_en"), (Long) r.getObject("siguiente_id"), List.of((Long[]) r.getArray("relevados").getArray()), en(r, "turno_en"), en(r, "aceptado_en"), r.getTimestamp("no_puede_en") != null, r.getInt("recordatorios"));
    }
    private static Instant en(java.sql.ResultSet r, String k) throws java.sql.SQLException { var t = r.getTimestamp(k); return t == null ? null : t.toInstant(); }
    /** En qué va el caso, de principio a fin. */
    public String etapa(Piloto.Caso c) {
        var e = de(c); if (e.isPresent()) return e.get().estado; if (c.estado().equals("HUMANO")) return "ATENCION_HUMANA"; if (c.estado().equals("ENTREGADO")) return "PENDIENTE_ASIGNACION";
        if (!Recomendador.lista(c.perfil().get("confirmadas")).isEmpty()) return "INTERES_CONFIRMADO"; if (c.perfil().get("operacion") != null && c.perfil().get("tipo_inmueble") != null) return "PERFILADO"; return c.saludado() ? "ATENDIENDO_IA" : "RECIBIDO";
    }
    /** El paso exacto de la entrega, para Dirección. El plazo solo corre en ESPERANDO_RESPUESTA. Los momentos (confirmada, vencida, resumen) quedan en los movimientos. */
    public String fase(Piloto.Caso c) {
        Entrega e = de(c).orElse(null); if (e == null) return c.estado().equals("ENTREGADO") ? "PERFILADO" : etapa(c); if (e.estado.equals("ERROR_ASIGNACION")) return "EXCEPCION_DIRECCION"; if (!e.estado.equals("PENDIENTE_ASIGNACION") && !EL_21.equals(e.comprobo) || e.estado.equals("ATENCION_HUMANA")) return e.estado;
        if (e.avisos > 0) return "EXCEPCION_DIRECCION"; if (EL_21.equals(e.comprobo)) return "ESPERANDO_RESPUESTA"; if (!e.relevados.isEmpty()) return "REASIGNACION_PENDIENTE";
        return Boolean.TRUE.equals(jdbc.queryForObject("select alerta_id is not null from piloto_canalizacion where id = ?", Boolean.class, e.id)) ? "ASIGNACION_PENDIENTE" : "ASESOR_DETERMINADO";
    }
    /** Lo que pasó entre un paso y otro, para los movimientos. */
    static List<String> hitos(Entrega a, Entrega b) {
        var r = new ArrayList<String>(); if (b == null) return r; int antes = a == null ? 0 : a.relevados.size();
        if (a == null || !a.quien.equals(b.quien) && b.relevados.size() == antes) r.add("ASESOR_DETERMINADO"); if (b.relevados.size() > antes || a != null && b.avisos > a.avisos) r.add("PLAZO_VENCIDO"); if (b.relevados.size() > antes) r.add("REASIGNACION_PENDIENTE");
        if (EL_21.equals(b.comprobo) && (a == null || !EL_21.equals(a.comprobo))) r.add(b.relevados.isEmpty() ? "ASIGNACION_CONFIRMADA" : "REASIGNACION_CONFIRMADA"); return r;
    }
    /** Una por prueba. Mientras nadie la haya tomado, sigue a lo último que confirmó el cliente. */
    void preparar(Piloto.Caso c, List<Map<String, Object>> opciones) {
        if (c.simulado()) return; Entrega e = de(c).orElse(null); if (e != null && d.historico(e.creada)) return; if (e != null && !e.estado.equals("PENDIENTE_ASIGNACION") && !(e.estado.equals("ASIGNADO_EN_21ONLINE") && EL_21.equals(e.comprobo))) return;
        var r = simulador.decidir(c); String nota = simulador.nota(c, opciones); var ya = Piloto.ts(reloj.ahora());
        // Si 21Online ya lo muestra con alguien, el cambio de turno no se lo quita: solo su asesor anterior, la captadora de lo que confirmó o Dirección.
        boolean fijo = e != null && e.asesorId != null && !e.estado.equals("PENDIENTE_ASIGNACION") && !List.of(Simulador.SUYO, Simulador.CAPTO).contains(r.motivo()) && !r.quien().equals("Dirección");
        if (e != null && (fijo || !e.relevados.isEmpty() || e.quien.equals(r.quien()))) { jdbc.update("update piloto_canalizacion set nota = ? where id = ? and nota <> ?", nota, e.id, nota); return; }
        if (e != null) resuelta(e.id);
        jdbc.update("insert into piloto_canalizacion(caso_id, prueba, asesor_id, quien, motivo, nota, no_antes, creado_en, cambiado_en) values (?,?,?,?,?,?,?,?,?) on conflict (caso_id, prueba) do update set asesor_id = excluded.asesor_id, quien = excluded.quien, motivo = excluded.motivo, nota = excluded.nota, estado = 'PENDIENTE_ASIGNACION', comprobo = null, asignado_en = null, turno_en = null, avisos = 0, visto_en = null, aceptado_en = null, no_puede_en = null, recordatorios = 0, cambiado_en = excluded.cambiado_en where piloto_canalizacion.estado <> 'ATENCION_HUMANA'", c.id(), c.prueba(), r.asesorId(), r.quien(), r.motivo(), nota, ya, ya, ya);
        if (c.telefono().equals(permiso.telefono())) return; if (r.tope()) simulador.confirmadas(c).stream().findFirst().ifPresent(p -> d.avisaTope(asesores.findById(p.captadorId).orElse(null), Recomendador.clave(p)));
        String m = "Centurionsito perfiló un prospecto (" + fin(c) + "). Le toca a " + r.quien() + persona(r.quien(), c) + ": " + r.motivo() + ". Salvia comprueba que 21Online se lo haya dado.";
        if (r.quien().equals("Dirección") && inversion(c)) d.urgente("INVERSIONISTA", m); else if (r.quien().equals("Dirección") && Simulador.queja(c)) d.urgente("QUEJA", m); else d.aviso("ASISTENTE_ENTREGA", m);       // urgente: también le llega a Dirección por WhatsApp
    }
    /** Quién de Dirección, si lo escribieron en Ajustes: inversionistas y quejas no van con la misma persona. */
    private String persona(String quien, Piloto.Caso c) { String x = !quien.equals("Dirección") ? "-" : d.ajuste(inversion(c) ? "direccion_inversion" : "direccion_quejas"); return x.equals("-") ? "" : " (" + x + ")"; }
    private static boolean inversion(Piloto.Caso c) { return "INVERTIR".equalsIgnoreCase(String.valueOf(c.perfil().get("motivo_contacto"))); }
    /** Contestó la página de selección cuando el asistente ya no puede escribirle. */
    long olvido(String m) { return d.aviso("CLIENTE_ESPERA", m); }
    void marco(Piloto.Caso c, String dijo) { d.aviso("ASISTENTE_SELECCION", "El prospecto que " + fin(c) + " contestó su página de selección y Centurionsito ya no le escribe. " + dijo); }
    void baja(Piloto.Caso c) { d.aviso("BAJA", "El prospecto que " + fin(c) + " pidió no recibir mensajes: nadie debe escribirle."); }
    private static String fin(Piloto.Caso c) { return "termina en " + c.telefono().substring(Math.max(0, c.telefono().length() - 4)); }
    /** Un paso. Devuelve lo que Dirección debe saber, o null. */
    String avanzar(Piloto.Caso c, String telefono) {
        Entrega e = de(c).orElse(null); if (e == null || reloj.ahora().isBefore(e.noAntes) || List.of("ATENCION_HUMANA", "ERROR_ASIGNACION").contains(e.estado)) return null;
        if (falta() != null) {      // la siguiente vuelta es en un minuto: así los casos viejos no le quitan su lugar a los nuevos
            if (e.estado.equals("PENDIENTE_ASIGNACION")) cambia(e, e.estado, falta(), 60); else jdbc.update("update piloto_canalizacion set no_antes = ? where id = ?", Piloto.ts(reloj.ahora().plusSeconds(60)), e.id); return plazo(e, c);
        }
        if (List.of("PENDIENTE_ASIGNACION", "ASIGNACION_EN_PROCESO").contains(e.estado) && e.creada.isBefore(reloj.ahora().minus(VIGENCIA))) return error(e, "Esperó más de " + VIGENCIA.toHours() + " horas y pudo asignarse a mano: revise el expediente");
        if (e.asesorId == null) { cambia(e, e.estado, "La asigna una persona: " + e.motivo, 300); return null; }
        Asesor a = asesores.findById(e.asesorId).orElseThrow();
        try {
            if (List.of("ASIGNADO_EN_21ONLINE", "NOTIFICACION_ENVIADA", "NOTIFICACION_CONFIRMADA").contains(e.estado)) { String r = vigila(e, a, telefono); e = de(c).orElseThrow(); return r != null || e.estado.equals("NOTIFICACION_CONFIRMADA") || !a.id.equals(e.asesorId) || e.estado.equals("ATENCION_HUMANA") ? r : aviso(e, a); }
            Destino21.Expediente x = unico(telefono); boolean suyo = a.id.equals(x.asesorId());
            if (!suyo && x.atiende()) return error(e, "Ya lo atiende " + x.responsable() + ": no se le quita");
            if (jdbc.update("update piloto_canalizacion set estado = 'ASIGNACION_EN_PROCESO', expediente = ?, intentos = intentos + 1, cambiado_en = ? where id = ? and estado in ('PENDIENTE_ASIGNACION','ASIGNACION_EN_PROCESO')", x.id(), Piloto.ts(reloj.ahora()), e.id) == 0) return null;
            for (String n : partes(e.nota, "Folio JLP-" + e.id)) { String folio = n.substring(n.lastIndexOf('\n') + 1); if (x.notas().stream().noneMatch(y -> y.contains(folio))) destino.anotar(x.id(), n); }       // el folio evita repetir la que ya quedó
            if (!suyo) destino.asignar(x.id(), tenia(x), a);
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
    /** Los que ya tienen al prospecto y no han contestado: a ellos se les recuerda. */
    /** Quien lo tenía al decidir: si en ese momento alguien lo cambia en 21Online, el robot se detiene en vez de pisarlo. */
    private String tenia(Destino21.Expediente x) { String k = x.asesorId() == null ? null : asesores.findById(x.asesorId()).map(a -> a.externoId).orElse(null); return k != null ? k : destino.responsable(x.id()); }
    List<Entrega> esperando() { return corriendo().stream().filter(e -> e.acepto == null).toList(); }
    /** Minutos que lleva y que tiene cada caso con un plazo corriendo, para la televisión. */
    public Map<Long, long[]> plazos() { Map<Long, long[]> m = new HashMap<>(); for (Entrega e : corriendo()) { Plazo p = corre(e); m.put(e.caso, new long[]{p.van, p.total}); } return m; }
    private List<Entrega> corriendo() { return jdbc.query("select k.* from piloto_canalizacion k join piloto_caso c on c.id = k.caso_id and c.prueba = k.prueba where not c.simulado and c.estado = 'ENTREGADO' and c.telefono is distinct from ? and k.estado = 'ASIGNADO_EN_21ONLINE' and k.comprobo = ? and k.turno_en is not null and k.asesor_id is not null and k.no_puede_en is null and k.avisos = 0", Canalizador::fila, permiso.telefono(), EL_21); }
    /** 25 minutos solo a quien captó la propiedad; a los demás, 10. Lo de anoche corre desde las 9:10, en orden y con sus minutos por cada cliente. Al aceptar tiene los de escribirle, sin perder su turno de la mañana. */
    Plazo corre(Entrega e) {
        Instant ya = reloj.ahora(), desde = Horario.reloj(e.turno); boolean noche = !desde.equals(e.turno); long total = d.numero(e.motivo.equals(Simulador.CAPTO) ? "captador_minutos" : "guardia_minutos"), van = Horario.minutos(desde, ya);
        if (noche) total *= 1 + jdbc.queryForList("select turno_en from piloto_canalizacion where asesor_id = ? and id < ? and turno_en > ?", java.sql.Timestamp.class, e.asesorId, e.id, Piloto.ts(e.turno.minus(java.time.Duration.ofDays(4)))).stream().map(java.sql.Timestamp::toInstant).filter(t -> Horario.reloj(t).equals(desde) && !t.equals(desde)).count();
        if (e.acepto != null) { long v = Horario.minutos(Horario.reloj(e.acepto), ya), t = d.numero("atender_minutos"); if (!noche || t - v > total - van) return new Plazo(v, t); } return new Plazo(van, total);
    }
    /** Solo cuenta si consta que recibió la ficha con su tiempo completo, o que la aceptó. Lo que no salió, no llegó o no le tocaba nunca es falta. Mientras Dirección no lo encienda, solo se anota. */
    private void falta(Entrega e, Piloto.Caso c, long total) {
        Instant ya = reloj.ahora(); if (c.telefono().equals(permiso.telefono())) return;
        if (!e.motivo.equals(Simulador.CAPTO) && Horario.tarde(e.turno.atZone(Horario.ZONA))) { anota(c, "SIN_FALTA", e.quien + ": lo recibió cuando la guardia ya había terminado: no cuenta"); return; }
        if (d.ausente(e.asesorId) || Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor_pausa where asesor_id = ? and desde < ? and coalesce(hasta, 'infinity') > ?)", Boolean.class, e.asesorId, Piloto.ts(ya), Piloto.ts(e.turno)))) { anota(c, "SIN_FALTA", e.quien + ": estuvo en un descanso o ausente mientras corría su tiempo: no cuenta"); return; }
        String prueba = e.acepto != null ? "Aceptó la ficha y no le escribió al cliente" : jdbc.query("select s.estado, coalesce(s.entregada_en, a.en) from aviso_asesor a join salida s on s.id = a.salida_id where a.caso_id = ? and a.prueba = ? and a.asesor_id = ? and a.tipo in ('ASIGNACION','REASIGNACION') and s.estado in ('ENTREGADA','LEIDA') order by a.id", (r, i) -> Map.entry(r.getString(1), r.getTimestamp(2).toInstant()), e.caso, e.prueba, e.asesorId).stream().filter(x -> Horario.minutos(Horario.reloj(x.getValue()), ya) + 1 >= total).findFirst().map(x -> "WhatsApp marcó la ficha como " + (x.getKey().equals("LEIDA") ? "leída" : "entregada")).orElse(null);
        String que = e.quien + ": no atendió en " + total + " minutos"; if (prueba == null) { anota(c, "SIN_FALTA", que + ", pero no consta que recibiera la ficha a tiempo: no cuenta"); return; }
        if (!d.ajuste("faltas_institucionales").equals("si")) { anota(c, "FALTA_OBSERVADA", que + ". " + prueba + ". Las faltas están apagadas: no cuenta"); return; }
        var hoy = java.sql.Date.valueOf(reloj.mx().toLocalDate()); boolean cuenta = !Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from falta where asesor_id = ? and cuenta and not quitada and en > ?)", Boolean.class, e.asesorId, Piloto.ts(ya.minusSeconds(600))));       // varias en 10 minutos cuentan una
        jdbc.update("insert into falta(asesor_id, caso_id, fecha, en, cuenta, motivo, evidencia) values (?,?,?,?,?,?,?)", e.asesorId, e.caso, hoy, Piloto.ts(ya), cuenta, "No atendió en " + total + " minutos al prospecto JLP-" + e.caso, prueba); int n = jdbc.queryForObject("select count(*) from falta where asesor_id = ? and fecha = ? and cuenta and not quitada", Integer.class, e.asesorId, hoy), tope = d.numero("faltas_pausa");
        anota(c, "FALTA", que + ". " + prueba + (cuenta ? ". Lleva " + n + " hoy" : ". Va junto con la anterior")); if (!cuenta) return; Asesor a = asesores.findById(e.asesorId).orElseThrow();
        if (n == tope - 1 && a.avisos && a.whatsappValidadoEn != null) d.alInterno(a, "advertencia_faltas", List.of("" + n), "Llevas " + n + " faltas hoy. Con la siguiente quedas en pausa el resto del día.");
        if (n == tope) d.urgente("ASESOR_EN_PAUSA", a.nombre + " llegó a " + n + " faltas: hoy ya no se le proponen clientes nuevos. Conserva los suyos. Se puede quitar una falta en Asesores.");
    }
    /** Su ficha todavía está por salir: tras una caída de Salvia se le da su tiempo, hasta diez minutos más. */
    private boolean sinFicha(Entrega e) {
        return e.acepto == null && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor a cross join piloto_control z where a.id = ? and a.avisos and a.whatsapp_validado_en is not null and z.fichas_desde is not null) and not exists(select 1 from aviso_asesor v join salida s on s.id = v.salida_id where v.caso_id = ? and v.prueba = ? and v.asesor_id = ? and s.estado not in ('PENDIENTE','ENVIANDO'))", Boolean.class, e.asesorId, e.caso, e.prueba, e.asesorId));
    }
    private void anota(Piloto.Caso c, String tipo, String que) { jdbc.update("insert into piloto_evento(caso_id, tipo, detalle, en) values (?,?,?,?)", c.id(), tipo, que, Piloto.ts(reloj.ahora())); }
    /**
     * 21Online no reasigna por su API ni releva a quien no contesta. Salvia lee quién lo tiene de verdad: el plazo corre desde que lo tiene quien toca y, si vence, elige a la guardia y Dirección hace el cambio.
     * Sin entrega comprobada no hay plazo, solo una alerta urgente que se quita sola. Si 21Online no contesta, no se afirma nada. Cuando contesta una persona pasa a ATENCION_HUMANA y esto ya no corre.
     */
    private String plazo(Entrega e, Piloto.Caso c) {
        if (d.historico(e.creada)) return null;       // lo anterior a las reglas nuevas ni se releva ni se vuelve a decidir
        var f = jdbc.queryForMap("select etapa21, alerta_id from piloto_canalizacion where id = ?", e.id); Instant ya = reloj.ahora(), turno = e.turno; if (turno != null && (e.avisos > 0 || e.asesorId == null)) return null;
        String clave = e.asesorId == null ? null : asesores.findById(e.asesorId).map(a -> a.externoId).orElse(null); Object copia = en21(c.telefono()).get("clave"); boolean cree = clave != null && clave.equals(copia); Plazo p = turno == null ? null : corre(e);
        boolean vencio = p != null && (e.noPuede || p.van >= p.total && (p.van >= p.total + 10 || !sinFicha(e))) && Horario.abierto(reloj.mx()); if (turno != null && !vencio && (copia == null || cree)) return null;
        // Se pregunta cada vez menos para no gastar el cupo; si la copia de cada 15 minutos ya lo muestra, enseguida.
        boolean espera = turno != null && f.get("alerta_id") != null;       // venció sin guardia y ya se avisó: sigue con la siguiente
        long cada = espera && !Horario.guardias(reloj.mx()) ? 15 : cree || turno != null ? 1 : Math.clamp(java.time.Duration.between(e.creada, ya).toMinutes() / 4, 1, 30); if (ya.isBefore(leido.getOrDefault(e.id, Instant.EPOCH).plusSeconds(cada * 60))) return null; leido.put(e.id, ya);
        String tiene, etapa, lead; try { var x = lat.prospecto(c.telefono()).orElse(null); tiene = x == null ? "" : x.path("AssignedMemberKey").asString(""); etapa = x == null ? "" : x.path("Stage").asString(""); lead = x == null ? null : x.path("LeadKey").asString(null); } catch (Cliente21.Error z) { return null; }
        // Lo que le tocaba a la guardia, o que nadie pudo decidir, es de quien 21Online ya eligió con su propia regla: pedir otro cambio solo estorba.
        if (turno == null && !tiene.isEmpty() && !tiene.equals(clave) && !e.quien.equals("Dirección") && !e.motivo.equals(Simulador.CAPTO) && (e.asesorId == null || !e.motivo.startsWith("Ya es"))) {
            String m = tiene; Asesor h = asesores.findAll().stream().filter(a -> !a.prueba && m.equals(a.externoId) && !e.relevados.contains(a.id) && (a.recibe || !e.motivo.startsWith("Ya es"))).findFirst().orElse(null);
            if (h != null && jdbc.update("update piloto_canalizacion set asesor_id = ?, quien = ?, motivo = 'Guardia: se lo dio 21Online' where id = ? and asesor_id is not distinct from ? and estado <> 'ATENCION_HUMANA'", h.id, h.nombre, e.id, e.asesorId) > 0) { leido.remove(e.id); return plazo(jdbc.query(ENTREGA + "id = ?", Canalizador::fila, e.id).getFirst(), c); }
        }
        // Si su asesor anterior ya no recibe, que 21Online lo siga teniendo con esa persona no lo resuelve: falta que la oficina decida.
        boolean suyo = e.asesorId == null ? !tiene.isEmpty() && !e.motivo.startsWith("Ya es") : tiene.equals(clave); String quien = tiene.isEmpty() ? "nadie todavía" : jdbc.queryForList("select datos->>'MemberFullName' from espejo21 where tipo = 'Member' and llave = ?", String.class, tiene).stream().findFirst().orElse("otra persona");
        if (turno == null && suyo) {
            jdbc.update("update piloto_canalizacion set turno_en = ?, etapa21 = ?, asignado_en = ?, comprobo = ?, estado = 'ASIGNADO_EN_21ONLINE', detalle = 'Comprobado en 21Online', cambiado_en = ? where id = ? and asesor_id is not distinct from ? and estado <> 'ATENCION_HUMANA'", Piloto.ts(ya), etapa, Piloto.ts(ya), EL_21, Piloto.ts(ya), e.id, e.asesorId); resuelta(e.id); return null;
        }
        // Mientras el robot lo tenga en sus manos no se molesta a nadie; si no pudo, avisa como siempre.
        if (turno == null && clave != null && robot.relevar(lead, tiene, clave, "entrega " + e.id + "/" + e.relevados.size(), e.id)) return null;
        if (turno == null) {
            boolean oficina = e.asesorId == null && !e.quien.equals("Dirección"); long van = Horario.minutos(Horario.reloj(e.creada), ya); int va = van >= d.numero("manual_alerta") ? 2 : 1;       // a la oficina se le recuerda a los 15 y, a los 30, otra vez
            if (oficina ? van < d.numero("manual_recordatorio") || e.recordatorios >= va : f.get("alerta_id") != null || van < 5) return null; if (oficina) jdbc.update("update piloto_canalizacion set recordatorios = ? where id = ?", va, e.id);
            String m = oficina ? "Lleva " + van + (tiene.isEmpty() ? " minutos sin asesor en 21Online (" : " minutos con " + quien + " en 21Online y nadie que lo atienda (") + e.motivo + "). Asígnenlo en el Pipeline de 21Online." : "21Online lo tiene con " + quien + " y le toca a " + e.quien + persona(e.quien, c) + " (" + e.motivo + "). Cámbielo en el Pipeline de 21Online. El plazo no corre hasta que lo tenga."; alerta(e, c, m); return m; }
        if (!suyo) { cambia(e, "ATENCION_HUMANA", "En 21Online ahora lo tiene " + quien, 0); return "Alguien lo cambió en 21Online: ahora lo tiene " + quien + ". Salvia ya no mide el plazo."; }
        if (!vencio) return null; if (!etapa.equals(f.get("etapa21"))) { cambia(e, "ATENCION_HUMANA", e.quien + " lo movió a «" + etapa + "» en 21Online", 0); return e.quien + " ya lo trabaja en 21Online: no hay relevo."; }
        String que = e.noPuede ? " avisó que no puede" : (e.acepto != null ? " aceptó y no le escribió en " : " no contestó en ") + p.total + " minutos", m = e.quien + que + (e.noPuede || e.acepto != null ? "" : " desde que lo tuvo en 21Online"); var no = new HashSet<>(e.relevados); no.add(e.asesorId); boolean propio = e.motivo.startsWith(Simulador.SUYO); Asesor s = propio ? null : simulador.releva(no, e.caso).orElse(null); boolean turnoSuyo = s != null && simulador.enTurno(s.id), suyoYa = false;
        if (s == null && !propio && !Horario.guardias(reloj.mx())) { if (espera) return null; if (!e.noPuede) falta(e, c, p.total); m += ". La guardia ya terminó: si nadie lo atiende, le toca a la siguiente."; alerta(e, c, m); return m; }
        if (s == null) { if (jdbc.update("update piloto_canalizacion set avisos = 1 where id = ? and avisos = 0 and estado <> 'ATENCION_HUMANA'", e.id) == 0) return null; m += propio ? ". Ya era su cliente: no se le quita, decide Dirección." : ". No hay nadie de guardia que lo releve: decide Dirección."; }
        else { if (jdbc.update("with r as (insert into piloto_relevo(caso_id, asesor_id, motivo, turno_en) select caso_id, asesor_id, motivo, turno_en from piloto_canalizacion where id = ? and asesor_id = ? and estado <> 'ATENCION_HUMANA') update piloto_canalizacion set asesor_id = ?, quien = ?, motivo = ?, estado = 'PENDIENTE_ASIGNACION', comprobo = null, asignado_en = null, notificado_en = null, visto_en = null, relevados = relevados || ?::bigint, turno_en = null, aceptado_en = null, no_puede_en = null, recordatorios = 0, cambiado_en = ? where id = ? and asesor_id = ? and estado <> 'ATENCION_HUMANA'", e.id, e.asesorId, s.id, s.nombre, (turnoSuyo ? "Guardia: " : "Menos clientes: ") + e.quien + que, e.asesorId, Piloto.ts(ya), e.id, e.asesorId) == 0) return null; suyoYa = robot.relevar(lead, tiene, s.externoId, "entrega " + e.id + "/" + (e.relevados.size() + 1), e.id); m += ". Le toca a " + s.nombre + (turnoSuyo ? ", de guardia" : ", que tiene menos clientes abiertos") + (suyoYa ? ": Salvia pidió el cambio al robot, sin confirmar en 21Online" : ": cámbielo en el Pipeline de 21Online") + ". Su plazo empieza cuando lo tenga."; }
        if (!propio && !e.noPuede && !espera) falta(e, c, p.total); if (!suyoYa) alerta(e, c, m); return m;
    }
    /** Urgente y solo para Dirección. Se quita cuando 21Online muestra a quien toca o contesta una persona. */
    private void alerta(Entrega e, Piloto.Caso c, String m) {
        resuelta(e.id); boolean prueba = c.telefono().equals(permiso.telefono());
        jdbc.update("update piloto_canalizacion set alerta_id = ? where id = ?", d.urgente("ASISTENTE_PLAZO", (prueba ? "Prueba interna. " : "") + "Prospecto que " + fin(c) + ": " + m), e.id);
        if (prueba) jdbc.update("update alerta set resuelta = true where id = (select alerta_id from piloto_canalizacion where id = ?)", e.id);      // solo marca que ya se dijo una vez
    }
    private void resuelta(long id) { jdbc.update("update alerta set resuelta = true where id = (select alerta_id from piloto_canalizacion where id = ?)", id); jdbc.update("update piloto_canalizacion set alerta_id = null where id = ? and alerta_id is not null", id); }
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
        var ya = new HashSet<>(e.relevados); ya.add(a.id); Asesor s = e.siguiente != null ? asesores.findById(e.siguiente).orElseThrow() : simulador.releva(ya, e.caso).orElse(null);
        if (s == null) { String m = "Nadie de guardia puede relevar a " + a.nombre; boolean dicho = m.equals(e.detalle); cambia(e, e.estado, m, 60); return dicho ? null : m + ": decide la oficina."; }
        if (e.siguiente == null) jdbc.update("update piloto_canalizacion set siguiente_id = ?, intentos = 0 where id = ?", s.id, e.id);       // si se corta aquí, al volver termina el mismo relevo
        if (!s.id.equals(x.asesorId())) { destino.asignar(x.id(), tenia(x), s); if (!s.id.equals(unico(telefono).asesorId())) throw new Destino21.Error("Se pidió el relevo, pero el expediente no muestra a " + s.nombre, true); }
        jdbc.update("update piloto_canalizacion set asesor_id = ?, quien = ?, motivo = ?, estado = 'ASIGNADO_EN_21ONLINE', detalle = 'Comprobado en el expediente', relevados = relevados || ?::bigint, siguiente_id = null, avisos = 0, recordado_en = null, notificado_en = null, asignado_en = ?, no_antes = ?, cambiado_en = ? where id = ? and estado <> 'ATENCION_HUMANA'", s.id, s.nombre, "Relevo: " + a.nombre + " no lo atendió a tiempo", a.id, Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), Piloto.ts(reloj.ahora()), e.id);
        return "Relevo en 21Online: pasó de " + a.nombre + " a " + s.nombre + ", comprobado en el expediente.";
    }
    private String error(Entrega e, String m) { cambia(e, "ERROR_ASIGNACION", m, 0); return "No se pudo asignar en 21Online: " + m + ". Hay que asignarlo a mano."; }
    private void cambia(Entrega e, String estado, String detalle, long segundos) { jdbc.update("update piloto_canalizacion set estado = ?, detalle = ?, no_antes = ?, cambiado_en = ? where id = ? and estado <> 'ATENCION_HUMANA'", estado, detalle, Piloto.ts(reloj.ahora().plusSeconds(segundos)), Piloto.ts(reloj.ahora()), e.id); }
    /** Contestó una persona: ya no hay nada que entregar. */
    void humano(long caso) { jdbc.queryForList("select id from piloto_canalizacion where caso_id = ? and alerta_id is not null", Long.class, caso).forEach(this::resuelta); jdbc.update("update piloto_canalizacion k set estado = 'ATENCION_HUMANA', detalle = 'Contestó una persona', cambiado_en = ? from piloto_caso c where c.id = k.caso_id and k.prueba = c.prueba and c.id = ?", Piloto.ts(reloj.ahora()), caso); }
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
