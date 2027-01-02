package com.jlprime.api.asistente;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Quién puede usar el asistente interno, con qué permisos y hasta cuánto. Se consulta en cada mensaje: revocar tiene efecto inmediato. */
@Component
public class Accesos {
    public record Rol(String rol, String nombre, List<String> permisos, Integer limiteDia, Integer limiteMes, BigDecimal presupuestoMesUsd, boolean propio) { }
    static final List<String> ESTADOS = List.of("ACTIVO", "SUSPENDIDO", "PENDIENTE", "VENCIDO", "REVOCADO");
    private final JdbcTemplate jdbc; private final ObjectMapper json; private final Datos d;
    public Accesos(JdbcTemplate jdbc, ObjectMapper json, Datos d) { this.jdbc = jdbc; this.json = json; this.d = d; }

    /** Al formato internacional, completo. Los móviles de México que llegan con el 1 de antes son el mismo número. Null si no es un teléfono. */
    public static String e164(String s) {
        String n = Coordinador.telefono(s); if (n == null) return null;
        return n.length() == 10 ? "+52" + n : n.startsWith("0") ? null : "+" + n;
    }
    @SuppressWarnings("unchecked") private final RowMapper<Acceso> fila = (r, i) -> new Acceso(r.getLong("id"), r.getString("nombre"), r.getString("apellidos"), r.getString("telefono"), r.getString("correo"), r.getString("puesto"), r.getString("departamento"), r.getString("oficina"),
            r.getObject("usuario_id", Long.class), r.getObject("asesor_id", Long.class), r.getString("rol"), this.json().readValue(r.getString("permisos"), Map.class), r.getString("estado"), r.getObject("inicia", LocalDate.class), r.getObject("vence", LocalDate.class),
            r.getObject("desde_hora", LocalTime.class), r.getObject("hasta_hora", LocalTime.class), Arrays.stream(r.getString("dias").split(",")).filter(x -> !x.isBlank()).map(Integer::valueOf).toList(), r.getObject("limite_dia", Integer.class), r.getObject("limite_mes", Integer.class),
            r.getBigDecimal("presupuesto_mes_usd"), r.getBoolean("prueba"), r.getString("notas"));
    private ObjectMapper json() { return json; }
    /** Número completo e idéntico; nunca por coincidencia parcial. */
    public Optional<Acceso> porTelefono(String e164) { return e164 == null ? Optional.empty() : jdbc.query("select * from asistente_acceso where telefono = ?", fila, e164).stream().findFirst(); }
    public Optional<Acceso> ver(Long id) { return jdbc.query("select * from asistente_acceso where id = ?", fila, id).stream().findFirst(); }
    public List<Acceso> todos() { return jdbc.query("select * from asistente_acceso order by nombre, apellidos, id", fila); }
    @SuppressWarnings("unchecked") public List<Rol> roles() { return jdbc.query("select * from asistente_rol order by case rol when 'ADMINISTRADOR' then 0 when 'DIRECCION' then 1 when 'GERENCIA' then 2 when 'ADMINISTRACION' then 2 when 'ASESOR' then 3 when 'PERSONALIZADO' then 9 else 5 end, rol", (r, i) ->
            new Rol(r.getString("rol"), r.getString("nombre"), json.readValue(r.getString("permisos"), List.class), r.getObject("limite_dia", Integer.class), r.getObject("limite_mes", Integer.class), r.getBigDecimal("presupuesto_mes_usd"), r.getBoolean("propio"))); }
    public Rol rol(String cual) { return roles().stream().filter(r -> r.rol().equals(cual)).findFirst().orElseThrow(() -> new IllegalArgumentException("Ese rol no existe")); }
    public Set<String> permisos(Acceso a) { return Permisos.efectivos(rol(a.rol()).permisos(), a.permisos()); }

    /** Cambia si cambia lo que puede ver o de quién son «sus» datos: una respuesta escrita con la anterior ya no sale. */
    String huella(Acceso a, Set<String> puede) { return Permisos.huella(puede) + ":" + a.asesorId(); }
    /** ¿Ese acceso es de quien está cambiándolo? Por su cuenta, su asesor, su correo o su nombre completo. */
    private static boolean suyo(Acceso a, Usuario u) { return a != null && (u.id != null && u.id.equals(a.usuarioId()) || u.asesorId != null && u.asesorId.equals(a.asesorId()) || a.correo() != null && a.correo().strip().equalsIgnoreCase(u.correo) || Lectura.plano(a.completo()).strip().equals(Lectura.plano(Objects.toString(u.nombre, "")).strip())); }
    /** Nadie se da permisos a sí mismo. Una cuenta de Dirección ya tiene esa autoridad; las demás necesitan que otra persona lo haga. */
    private static void ajeno(boolean suyo, Usuario u) { if (suyo && !u.rol.equals("DIRECCION")) throw new IllegalArgumentException("No puedes cambiar tu propio acceso: lo hace otra persona con cuenta de Dirección"); }
    /** El número no cambia aunque cambie el nombre: así se encuentra todo su historial. */
    static String marca(Acceso a) { return a.completo() + " · n.º " + a.id(); }
    public List<Map<String, Object>> historial(Long id) { return jdbc.queryForList("select quien, accion, detalle, en from auditoria where accion like 'ASISTENTE\\_%' and objeto like ? order by id desc limit 50", "% · n.º " + id); }

    /** Por qué no se le puede atender ahora; null si se puede. Se pregunta al recibir y otra vez justo antes de enviar. */
    public String impide(Acceso a) {
        if (!a.estado().equals("ACTIVO")) return a.estado();
        ZonedDateTime mx = d.reloj.mx(); LocalDate hoy = mx.toLocalDate();
        if (a.usuarioId() != null && !jdbc.queryForList("select activo from usuario where id = ?", Boolean.class, a.usuarioId()).contains(true)) return "SUSPENDIDO";
        if (a.vence() != null && hoy.isAfter(a.vence())) return "VENCIDO";
        if (a.inicia() != null && hoy.isBefore(a.inicia())) return "PENDIENTE";
        if (!a.dias().contains(hoy.getDayOfWeek().getValue())) return "FUERA_DE_HORARIO";
        LocalTime h = mx.toLocalTime(); return a.desdeHora() != null && h.isBefore(a.desdeHora()) || a.hastaHora() != null && h.isAfter(a.hastaHora()) ? "FUERA_DE_HORARIO" : null;
    }
    public record Uso(int dia, int mes, BigDecimal gastoMes, int topeDia, int topeMes, BigDecimal topeGasto) { }
    public Uso uso(Acceso a, int porDia, int porMes) {
        Rol r = rol(a.rol()); Timestamp hoy = Timestamp.from(d.reloj.hoy()), mes = mes();
        return jdbc.queryForObject("select count(*) filter (where autor = 'PERSONA' and en >= ?), count(*) filter (where autor = 'PERSONA'), coalesce(sum(costo_usd), 0) from asistente_mensaje where quien = ? and en >= ?", (x, i) -> new Uso(x.getInt(1), x.getInt(2), x.getBigDecimal(3),
                primero(a.limiteDia(), r.limiteDia(), porDia), primero(a.limiteMes(), r.limiteMes(), porMes), primero(a.presupuestoMesUsd(), r.presupuestoMesUsd(), BigDecimal.ONE)), hoy, "a:" + a.id(), mes);
    }
    @SafeVarargs private static <T> T primero(T... xs) { return Stream.of(xs).filter(Objects::nonNull).findFirst().orElseThrow(); }
    Timestamp mes() { return Timestamp.from(d.reloj.mx().toLocalDate().withDayOfMonth(1).atStartOfDay(Horario.ZONA).toInstant()); }

    /** Alta o cambio. El rol Administrador del asistente solo lo da una cuenta ADMIN de Salvia. */
    public Long guardar(Long id, Acceso x, Usuario u) {
        Acceso antes = id == null ? null : ver(id).orElseThrow(); String tel = e164(x.telefono());
        if (x.nombre() == null || x.nombre().isBlank() || x.nombre().length() > 120) throw new IllegalArgumentException("Falta el nombre");
        if (tel == null) throw new IllegalArgumentException("El teléfono no es válido: escríbelo completo, a 10 dígitos o con el código del país");
        Rol rol = rol(x.rol()); Map<String, Boolean> ps = x.permisos() == null ? Map.of() : x.permisos(); Permisos.validar(ps.keySet());
        if (!u.rol.equals("ADMIN") && (rol.permisos().contains("*") || (antes == null || !antes.rol().equals(x.rol())) && rol.permisos().stream().anyMatch(p -> p.startsWith("admin.")) || antes != null && rol(antes.rol()).permisos().contains("*") || ps.entrySet().stream().anyMatch(e -> e.getKey().startsWith("admin.") && Boolean.TRUE.equals(e.getValue()) && (antes == null || !Boolean.TRUE.equals(antes.permisos().get(e.getKey())))))) throw new IllegalArgumentException("Solo un administrador puede dar permisos de administración");
        ajeno(suyo(x, u) || suyo(antes, u), u); if (x.rol().equals("TEMPORAL") && x.vence() == null) throw new IllegalArgumentException("Un usuario temporal necesita fecha de vencimiento");
        String estado = x.estado() == null ? "PENDIENTE" : x.estado(); if (!ESTADOS.contains(estado)) throw new IllegalArgumentException("Estado desconocido");
        if (x.inicia() != null && x.vence() != null && x.vence().isBefore(x.inicia())) throw new IllegalArgumentException("El vencimiento es anterior al inicio");
        if (x.desdeHora() != null && x.hastaHora() != null && !x.desdeHora().isBefore(x.hastaHora())) throw new IllegalArgumentException("El horario termina antes de empezar");
        List<Integer> dias = x.dias() == null || x.dias().isEmpty() ? List.of(1, 2, 3, 4, 5, 6, 7) : x.dias().stream().distinct().sorted().toList(); if (dias.stream().anyMatch(n -> n < 1 || n > 7)) throw new IllegalArgumentException("Día no válido");
        porTelefono(tel).filter(o -> !o.id().equals(id)).ifPresent(o -> { throw new IllegalArgumentException("Ese teléfono ya lo tiene " + o.completo()); });
        Timestamp ya = Timestamp.from(d.reloj.ahora());
        Object[] v = {x.nombre().strip(), nada(x.apellidos()), tel, x.correo(), x.puesto(), x.departamento(), x.oficina(), x.usuarioId(), x.asesorId(), x.rol(), json.writeValueAsString(ps), estado, x.inicia(), x.vence(), x.desdeHora(), x.hastaHora(), dias.stream().map(String::valueOf).collect(Collectors.joining(",")),
                x.limiteDia(), x.limiteMes(), x.presupuestoMesUsd(), x.prueba(), nada(x.notas()), ya};
        Long r = id;
        if (id == null) r = jdbc.queryForObject("insert into asistente_acceso(nombre, apellidos, telefono, correo, puesto, departamento, oficina, usuario_id, asesor_id, rol, permisos, estado, inicia, vence, desde_hora, hasta_hora, dias, limite_dia, limite_mes, presupuesto_mes_usd, prueba, notas, actualizado_en, creado_por, creado_en) values (?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",
                Long.class, mas(v, u.nombre, ya));
        else jdbc.update("update asistente_acceso set nombre=?, apellidos=?, telefono=?, correo=?, puesto=?, departamento=?, oficina=?, usuario_id=?, asesor_id=?, rol=?, permisos=?::jsonb, estado=?, inicia=?, vence=?, desde_hora=?, hasta_hora=?, dias=?, limite_dia=?, limite_mes=?, presupuesto_mes_usd=?, prueba=?, notas=?, actualizado_en=? where id=?", mas(v, id));
        if (antes != null && !(antes.telefono().equals(tel) && antes.rol().equals(x.rol()) && antes.permisos().equals(ps) && Objects.equals(antes.asesorId(), x.asesorId()) && Objects.equals(antes.usuarioId(), x.usuarioId()))) olvidar(id);       // otra persona u otros permisos: empieza de cero
        d.auditar(u, id == null ? "ASISTENTE_ALTA" : "ASISTENTE_CAMBIO", (x.nombre().strip() + " " + nada(x.apellidos())).strip() + " · n.º " + r, (antes == null || antes.rol().equals(x.rol()) ? "Rol " + rol.nombre() : "Rol " + rol(antes.rol()).nombre() + " → " + rol.nombre()) + ", " + estado.toLowerCase() + ", " + tapado(tel) + (x.vence() == null ? "" : ", vence " + x.vence()) + propios(ps) + (antes == null || Objects.equals(antes.asesorId(), x.asesorId()) ? "" : ", cambió su asesor")); return r;
    }
    public void estado(Long id, String estado, Usuario u) {
        if (!ESTADOS.contains(estado)) throw new IllegalArgumentException("Estado desconocido"); Acceso a = ver(id).orElseThrow(); if (estado.equals("ACTIVO")) ajeno(suyo(a, u), u);
        if (rol(a.rol()).permisos().contains("*") && !u.rol.equals("ADMIN")) throw new IllegalArgumentException("Solo un administrador puede cambiar a otro");
        jdbc.update("update asistente_acceso set estado = ?, actualizado_en = ? where id = ?", estado, Timestamp.from(d.reloj.ahora()), id);
        if (estado.equals("REVOCADO")) olvidar(id); d.auditar(u, "ASISTENTE_ESTADO", marca(a), estado.toLowerCase());
    }
    public void rol(String cual, List<String> permisos, Integer dia, Integer mes, BigDecimal gasto, Usuario u) {
        Rol r = rol(cual); if (r.permisos().contains("*")) throw new IllegalArgumentException("El rol Administrador siempre tiene todo"); Permisos.validar(permisos);
        ajeno(todos().stream().anyMatch(a -> a.rol().equals(cual) && suyo(a, u)), u); if (permisos.contains("*") || !u.rol.equals("ADMIN") && permisos.stream().anyMatch(p -> p.startsWith("admin.") && !r.permisos().contains(p))) throw new IllegalArgumentException("Solo un administrador puede dar permisos de administración");
        jdbc.update("update asistente_rol set permisos = ?::jsonb, limite_dia = ?, limite_mes = ?, presupuesto_mes_usd = ? where rol = ?", json.writeValueAsString(new TreeSet<>(permisos)), dia, mes, gasto, cual);
        d.auditar(u, "ASISTENTE_ROL", r.nombre(), permisos.size() + " permisos");
    }
    /** Un rol de la oficina: nace con los permisos de otro, o sin ninguno, y se ajusta después. */
    public String crear(String nombre, String como, Usuario u) {
        String n = nombre == null ? "" : nombre.strip(); if (n.length() < 3 || n.length() > 40) throw new IllegalArgumentException("El nombre va de 3 a 40 letras"); if (roles().stream().anyMatch(r -> Lectura.plano(r.nombre()).equals(Lectura.plano(n)))) throw new IllegalArgumentException("Ya hay un rol con ese nombre");
        Rol de = rol(como == null || como.isBlank() ? "PERSONALIZADO" : como); if (de.permisos().contains("*") || !u.rol.equals("ADMIN") && de.permisos().stream().anyMatch(p -> p.startsWith("admin."))) throw new IllegalArgumentException("Solo un administrador puede dar permisos de administración");
        String clave = "PROPIO_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(); jdbc.update("insert into asistente_rol(rol, nombre, permisos, limite_dia, limite_mes, presupuesto_mes_usd, propio) values (?,?,?::jsonb,?,?,?,true)", clave, n, json.writeValueAsString(de.permisos()), de.limiteDia(), de.limiteMes(), de.presupuestoMesUsd()); d.auditar(u, "ASISTENTE_ROL", n, "Rol nuevo, copiado de " + de.nombre()); return clave;
    }
    public void quitar(String cual, Usuario u) {
        Rol r = rol(cual); if (!r.propio()) throw new IllegalArgumentException("Los roles de origen no se quitan"); if (todos().stream().anyMatch(a -> a.rol().equals(cual))) throw new IllegalArgumentException("Hay personas con ese rol: cámbiales el rol primero");
        jdbc.update("delete from asistente_rol where rol = ? and propio", cual); d.auditar(u, "ASISTENTE_ROL", r.nombre(), "Rol quitado");
    }
    private static String propios(Map<String, Boolean> ps) { if (ps.isEmpty()) return ""; List<String> si = new ArrayList<>(), no = new ArrayList<>(); new TreeMap<>(ps).forEach((k, v) -> (Boolean.TRUE.equals(v) ? si : no).add(Permisos.TODOS.get(k).nombre())); return Formato.corta((si.isEmpty() ? "" : ". Además: " + String.join(", ", si)) + (no.isEmpty() ? "" : ". Negado: " + String.join(", ", no)), 600); }
    /** Borra lo que el asistente recuerda de la persona; el registro de sus mensajes se conserva para auditoría. */
    public void olvidar(Long id) { jdbc.update("delete from asistente_memoria where quien = ?", "a:" + id); }
    static String tapado(String tel) { return tel == null || tel.length() < 4 ? "sin teléfono" : "••" + tel.substring(tel.length() - 4); }
    private static String nada(String s) { return s == null ? "" : s.strip(); }
    private static Object[] mas(Object[] v, Object... x) { return Stream.concat(Arrays.stream(v), Arrays.stream(x)).toArray(); }
}
