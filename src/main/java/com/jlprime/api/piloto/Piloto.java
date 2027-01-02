package com.jlprime.api.piloto;

import com.jlprime.api.bot.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/**
 * Centurionsito en el número institucional: lee la conversación de prueba o, si Dirección lo abre, las de todos los clientes; piensa y contesta. Atiende varias a la vez, cada una en su propio hilo y nunca en dos, y en una sola copia de la app.
 * Antes de cada mensaje vuelve a leer: si una persona contestó, se calla. No conoce prospectos, reparto, avisos ni reportes.
 */
@Component
public class Piloto {
    private static final Logger LOG = LoggerFactory.getLogger(Piloto.class); @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.asignacion.Identificador cual;
    public static final String ENSAYO = "ensayo";
    /** El saludo automático que ya existe en la cuenta. No es una persona. */
    private static final String SALUDO = "hola gracias por comunicarte con century 21 jl prime en unos momentos uno de nuestros asesores te brindara atencion personalizada";
    /** Lo que Zernio marca como enviado sin una persona. Lo de 21Online llega como «api», lo escriba alguien o no: ahí solo vale el texto conocido. */
    public static final Set<String> SIN_PERSONA = Set.of("broadcast", "sequence", "workflow", "comment_automation", "bulk-api");
    public record Caso(long id, String conversacion, String telefono, boolean simulado, String estado, String motivo, int prueba, Map<String, Object> perfil, Map<String, Object> origen, Map<String, Object> cita, String resumen, boolean saludado, Instant desde, Instant espera, Instant noAntes, int fallos, String escenario, Long protegido, String contacto) {
        boolean puedeHablar() { return estado.equals("IA") || estado.equals("ENTREGADO"); }
    }
    public record Mensaje(long id, String autor, String texto, Instant en) { }
    /** Lo que decidió el turno; se manda completo o nada. */
    public record Turno(String mensaje, List<Propiedad> opciones, List<Propiedad> seleccion, int ronda, List<String[]> fotos, List<Propiedad> pdfs, String cierre, String entrega) { }
    record Envio(long id, String tipo, String texto, Long propiedad, BigDecimal precio, String url, String llave, String estado, int intentos, Instant creado, Instant enviado, Integer ronda) { }

    private final JdbcTemplate jdbc; private final Permiso permiso; private final Zernio zernio; private final Conversador ia; private final Simulador simulador; private final Canalizador canalizador; private final Notas21 notas; private final Seleccion seleccion; private final Repos.Propiedades propiedades; private final Ficha ficha; private final Reloj reloj; private final TransactionTemplate tx; private final OpenAi openai; private final String aviso;
    private final ObjectMapper json = new ObjectMapper(); private final String yo = "%013d-".formatted(System.currentTimeMillis()) + UUID.randomUUID(); private final AtomicBoolean ocupado = new AtomicBoolean(); private final long pausa; private final int aLaVez; private final Set<Long> enCurso = java.util.concurrent.ConcurrentHashMap.newKeySet(); private final java.util.concurrent.locks.ReentrantLock unPdf = new java.util.concurrent.locks.ReentrantLock();
    private volatile Instant leerDesde = Instant.EPOCH, verConversacion = Instant.EPOCH; private volatile String error; private volatile Instant fallaDesde; private volatile boolean sinAviso;
    public Piloto(JdbcTemplate jdbc, Permiso permiso, Zernio zernio, Conversador ia, Simulador simulador, Canalizador canalizador, Notas21 notas, Seleccion seleccion, Repos.Propiedades propiedades, Ficha ficha, Reloj reloj, TransactionTemplate tx, OpenAi openai, com.jlprime.api.Config cfg, @Value("${jlprime.zernio.pausa-ms:1500}") long pausa, @Value("${jlprime.zernio.a-la-vez:3}") int aLaVez) {
        this.aLaVez = aLaVez; this.jdbc = jdbc; this.permiso = permiso; this.zernio = zernio; this.ia = ia; this.simulador = simulador; this.canalizador = canalizador; this.notas = notas; this.seleccion = seleccion; this.propiedades = propiedades; this.ficha = ficha; this.reloj = reloj; this.tx = tx; this.openai = openai; this.aviso = "\n\nAviso de privacidad: " + cfg.avisoPrivacidad(); this.pausa = pausa;
    }

    // ---------- Interruptores ----------
    public String modo() { return jdbc.queryForObject("select modo from piloto_control", String.class); }
    public String alcance() { return jdbc.queryForObject("select alcance from piloto_control", String.class); }
    private boolean todos() { return alcance().equals("TODOS"); }
    /** Con TODOS atiende a quien escriba desde este momento. Lo que llegó antes, o lo que ya lleva una persona, no se toca. */
    public void alcance(String a, String quien) {
        if (!List.of("PILOTO", "TODOS").contains(a)) throw new IllegalArgumentException("Ese alcance no existe"); if (paro()) throw new IllegalArgumentException("Primero hay que quitar el paro de emergencia");
        jdbc.update("update piloto_control set alcance = ?", a); desdeAhora(); jdbc.update("update piloto_envio set estado = 'CANCELADO', error = 'Diagnóstico de una prueba anterior' where tipo = 'DIAGNOSTICO' and estado = 'PENDIENTE'"); if (a.equals("PILOTO")) for (Long id : jdbc.queryForList("select id from piloto_caso where not simulado and telefono <> ?", Long.class, permiso.telefono())) cancelar(id, "El asistente volvió a atender solo al teléfono de prueba");
        evento(null, "ALCANCE", quien + (a.equals("TODOS") ? " abrió el asistente a todos los clientes" : " lo dejó solo para el teléfono de prueba")); deNuevo();
    }
    /** Al abrir o encender no se contesta lo atrasado: pudo resolverlo una persona. */
    private void desdeAhora() { jdbc.update("update piloto_control set abierto_desde = ?, cambios_desde = null", ts(reloj.ahora())); jdbc.update("update piloto_caso set espera_desde = null where not simulado and telefono <> ?", permiso.telefono()); }
    public boolean paro() { return permiso.paroFijo() || Boolean.TRUE.equals(jdbc.queryForObject("select paro from piloto_control", Boolean.class)); }
    public String error() { return error; }
    /** Por qué el piloto real no corre; vacío si todo está en orden. */
    public List<String> cerrado() { var f = new ArrayList<>(permiso.faltan()); if (paro()) f.add("Paro de emergencia"); if (modo().equals("APAGADO")) f.add("Apagado en Salvia"); return f; }
    public void modo(String m, String quien) {
        if (!List.of("APAGADO", "OBSERVA", "RESPONDE").contains(m)) throw new IllegalArgumentException("Ese modo no existe");
        if (!m.equals("APAGADO")) { if (paro()) throw new IllegalArgumentException("Primero hay que quitar el paro de emergencia"); if (!permiso.faltan().isEmpty()) throw new IllegalArgumentException("Falta configurar en Render: " + String.join(", ", permiso.faltan())); }
        if (m.equals("RESPONDE") && !permiso.envia()) throw new IllegalArgumentException("El envío está apagado en Render: ZERNIO_SEND_ENABLED");
        // Lo redactado mientras observaba nunca llegó: al encender, ni el saludo ni las opciones cuentan como enviados.
        if (m.equals("RESPONDE")) jdbc.update("update piloto_caso c set prueba = prueba + 1, saludado = false where not simulado and exists (select 1 from piloto_envio e where e.caso_id = c.id and e.prueba = c.prueba and e.estado = 'BORRADOR')");
        jdbc.update("update piloto_control set modo = ?, quien = ?, cambiado_en = ?", m, quien, ts(reloj.ahora())); if (!m.equals("APAGADO")) desdeAhora(); evento(null, "MODO", quien + ": " + m); deNuevo();
        if (!m.equals("RESPONDE")) cancelar(null, "El piloto dejó de responder");
    }
    /** El paro corta todo al instante. Quitarlo no enciende nada: hay que volver a elegir el modo. */
    public void paro(boolean si, String quien) {
        jdbc.update("update piloto_control set paro = ?, modo = 'APAGADO', quien = ?, cambiado_en = ?", si, quien, ts(reloj.ahora())); if (si) cancelar(null, "Paro de emergencia"); evento(null, "PARO", quien + (si ? " detuvo todo" : " quitó el paro; sigue apagado"));
    }

    /** Vuelve a comprobar cuenta y conversación sin confiar en lo ya visto. */
    private void deNuevo() { leerDesde = verConversacion = Instant.EPOCH; error = null; permiso.olvidar(); }

    // ---------- Casos ----------
    public Optional<Caso> caso(boolean simulado) { return jdbc.query("select * from piloto_caso where simulado = ? and (simulado or telefono = ?) order by id desc limit 1", this::fila, simulado, permiso.telefono()).stream().findFirst(); }
    /** Las conversaciones de clientes, de la más reciente a la más vieja. */
    List<Caso> casos() { return casos(null, null); }
    /** Con asesor, solo los que le entregó el asistente o los que tiene en 21Online. */
    List<Caso> casos(Long id, Asesor a) {
        return jdbc.query("select c.* from piloto_caso c left join lateral (select max(en) en from piloto_mensaje m where m.caso_id = c.id) u on true where not simulado and (?::bigint is null or c.id = ?) and (?::bigint is null or exists (select 1 from piloto_canalizacion k where k.caso_id = c.id and k.prueba = c.prueba and k.asesor_id = ?) or ?::text = (select e.datos->>'AssignedMemberKey' " + Canalizador.EN_21 + "c.telefono" + Canalizador.ULTIMO + ")) order by u.en desc nulls last, c.id desc limit 100", this::fila, id, id, a == null ? null : a.id, a == null ? null : a.id, a == null ? null : a.externoId);
    }
    Caso caso(long id) { return jdbc.query("select * from piloto_caso where id = ?", this::fila, id).getFirst(); }
    private Caso fila(ResultSet r, int i) throws SQLException {
        return new Caso(r.getLong("id"), r.getString("conversacion_id"), r.getString("telefono"), r.getBoolean("simulado"), r.getString("estado"), r.getString("motivo"), r.getInt("prueba"), mapa(r.getString("perfil")), mapa(r.getString("origen")), mapa(r.getString("cita")), r.getString("resumen"), r.getBoolean("saludado"), en(r, "desde"), en(r, "espera_desde"), en(r, "no_antes"), r.getInt("fallos"), r.getString("escenario"), (Long) r.getObject("protegido_id"), r.getString("contacto"));
    }
    /** Empieza una prueba limpia: lo anterior se conserva, pero ya no cuenta como conversación. */
    /** Con «nuevo» se le atiende como cliente sin historial; sus registros reales no cambian. */
    public void iniciarNuevo(String quien) { iniciar(false, quien); jdbc.update("update piloto_caso set escenario = 'NUEVO', protegido_id = null where id = ?", caso(false).orElseThrow().id); }
    public void iniciar(boolean simulado, String quien) {
        if (simulado) jdbc.update("insert into piloto_caso(conversacion_id, telefono, simulado, desde, creado_en) values (?, '-', true, ?, ?) on conflict (conversacion_id) do nothing", ENSAYO, ts(reloj.ahora()), ts(reloj.ahora()));
        else if (caso(false).isEmpty()) { if (!cerrado().isEmpty()) throw new IllegalArgumentException("El piloto está cerrado: " + String.join(", ", cerrado())); abrir(); }
        Caso c = caso(simulado).orElseThrow(); cancelar(c.id, "Prueba nueva"); if (!simulado) deNuevo();
        limpia(c.id, reloj.ahora());
        evento(c.id, "INICIO", quien + " inició una prueba nueva");
    }
    private void limpia(long id, Instant desde) { jdbc.update("update piloto_caso set estado = 'IA', motivo = null, prueba = prueba + 1, perfil = '{}', origen = case when simulado then '{}'::jsonb else origen end, cita = null, resumen = null, saludado = false, desde = ?, espera_desde = null, no_antes = null, fallos = 0, humano_en = null where id = ?", ts(desde), id); }

    // ---------- Comandos privados ----------
    static final String COMANDOS = "/reiniciar, /cliente_nuevo, /cliente_existente, /perfil, /asignacion, /resumen, /estado y /detener";
    private static final java.util.regex.Pattern DE_CERO = java.util.regex.Pattern.compile("(quiero |vamos a )?(ser |soy (un )?|como )?(cliente nuevo|nuevo cliente)|(quiero |vamos a )?(empezar|empecemos|iniciar|comenzar) (de|desde) (cero|nuevo)");
    /** «Cliente nuevo» o «empezar de cero», aunque no lleve la diagonal ni el guion, vale como el comando. Solo si es todo el mensaje. */
    static String comoOrden(String t) { return DE_CERO.matcher(Lectura.plano(t).replaceAll("[^a-z0-9]+", " ").strip()).matches() ? "/cliente_nuevo" : t; }
    /** Llega aquí solo después de comprobar el teléfono completo, o desde el ensayo de Dirección. La IA nunca los ve. */
    private void comando(long id, String texto, Instant en) {
        String[] x = texto.strip().split("\\s+", 2); String que = Lectura.plano(x[0]), dato = x.length > 1 ? x[1] : null; Caso c = caso(id); evento(id, "COMANDO", que.replaceAll("[^a-z_/]", ""));
        if (que.equals("/detener")) { detener(id, "PAUSA", "La detuvo el teléfono autorizado con /detener"); return; }
        if (!c.puedeHablar()) { evento(id, "COMANDO_NO", "No se atendió: " + c.motivo); return; }       // la tomó una persona o está en pausa: solo Dirección la devuelve
        String r;
        switch (que) {
            case "/reiniciar" -> { limpiaPorComando(c, en); r = "Prueba limpia. Lo anterior se conserva en Salvia, pero ya no cuenta. Escenario: " + escenario(caso(id)); }
            case "/cliente_nuevo" -> { limpiaPorComando(c, en); jdbc.update("update piloto_caso set escenario = 'NUEVO', protegido_id = null where id = ?", id); r = "Desde ahora se le atiende como cliente nuevo, sin asesor ni historial. Sus registros reales no cambian."; }
            case "/cliente_existente" -> {
                Asesor a; try { a = simulador.protector(dato); } catch (IllegalArgumentException e) { r = e.getMessage() + ". Ejemplo: /cliente_existente y el nombre del asesor"; break; }
                limpiaPorComando(c, en); jdbc.update("update piloto_caso set escenario = 'EXISTENTE', protegido_id = ? where id = ?", a.id, id); r = "Desde ahora se le atiende como cliente que ya tiene asesor: " + a.nombre + " (relación simulada). Sus registros reales no cambian.";
            }
            case "/identidad_real" -> { limpiaPorComando(c, en); jdbc.update("update piloto_caso set escenario = 'REAL', protegido_id = null where id = ?", id); r = "Desde ahora se respeta su relación comercial real."; }
            case "/perfil" -> r = "Escenario: " + escenario(c) + "\n" + Simulador.corto(Conversador.resumen(c, c.motivo, opciones(c)));
            case "/asignacion" -> { var a = simulador.decidir(c); r = (a.asesorId() == null ? "Pasaría a: " : "Se propondría a: ") + a.quien() + "\nMotivo: " + a.motivo() + "\nDisponibilidad: " + a.disponibilidad() + "\n• " + String.join("\n• ", a.pasos()) + Simulador.sello(c, canalizador.situacion(c)); }
            case "/resumen" -> r = simulador.diagnostico(c, opciones(c), canalizador.situacion(c));
            case "/estado" -> { String no = openai.motivo(c.simulado); r = "Piloto: " + (c.simulado ? "ensayo aislado, nada sale de Salvia" : modo() + (permiso.envia() ? "" : ", envío bloqueado")) + "\nConversación: " + c.estado + "\nEscenario: " + escenario(c) + "\nIA: " + (no == null ? "lista" : no) + "\nInventario: " + jdbc.queryForObject("select count(*) from propiedad where estado = 'ACTIVA' and not prueba", Long.class) + " propiedades activas\nZernio: " + (!permiso.faltan().isEmpty() ? "sin configurar" : error == null ? "sin errores" : error) + "\nAtiende a: " + (todos() ? "todos los clientes" : "solo este teléfono") + "\nAsignar desde Salvia: 21Online no lo permite\nEtapa: " + canalizador.fase(c); }
            default -> r = "Ese comando no existe. Puede usar " + COMANDOS + ".";
        }
        poner(caso(id), "DIAGNOSTICO", r.startsWith("🧪") ? r : "🧪 " + r, null, null);
    }
    /** Cuenta desde el comando, no desde ahora: lo que escriba enseguida no se pierde. */
    private void limpiaPorComando(Caso c, Instant en) { cancelar(c.id, "Prueba nueva"); limpia(c.id, en.plusMillis(1)); evento(c.id, "INICIO", "El teléfono autorizado inició una prueba nueva"); }
    private static String escenario(Caso c) { return switch (c.escenario) { case "NUEVO" -> "cliente nuevo (simulado)"; case "EXISTENTE" -> "cliente con asesor (simulado)"; default -> "identidad real"; }; }

    /** Solo una persona de Dirección devuelve la conversación a la IA. */
    public void reanudar(long id, String quien) {
        Caso c = caso(id); if (c.estado.equals("BAJA")) throw new IllegalArgumentException("El cliente pidió que no le escriban");
        jdbc.update("update piloto_caso set estado = 'IA', motivo = null, fallos = 0, devuelta_en = ?, espera_desde = case when (select autor from piloto_mensaje where caso_id = ? and autor <> 'SISTEMA' order by en desc, id desc limit 1) = 'CLIENTE' then ?::timestamptz end where id = ?", ts(reloj.ahora()), id, ts(reloj.ahora()), id); evento(id, "REANUDA", quien + " devolvió la conversación a Centurionsito");
    }
    /** Dirección reconoce un mensaje que mandó 21Online solo: desde ahora ese texto ya no cuenta como de una persona. */
    public void automatico(long id, long mensaje, String quien) {
        Caso c = caso(id); String h = jdbc.queryForList("select texto from piloto_mensaje where id = ? and caso_id = ? and autor = 'PERSONA'", String.class, mensaje, id).stream().findFirst().map(t -> huella(t, c)).orElseThrow(() -> new IllegalArgumentException("Ese mensaje no está marcado como de una persona"));
        if (h.length() < 40) throw new IllegalArgumentException("Es muy corto para reconocerlo: una asesora podría escribir lo mismo");
        jdbc.update("insert into piloto_automatico(huella, quien, en) values (?, ?, ?) on conflict (huella) do nothing", h, quien, ts(reloj.ahora())); jdbc.update("update piloto_mensaje set autor = 'SISTEMA' where id = ?", mensaje); evento(id, "AUTOMATICO", quien + " marcó un mensaje como automático de 21Online");
        if (c.estado.equals("HUMANO") && jdbc.queryForObject("select count(*) from piloto_mensaje where caso_id = ? and autor = 'PERSONA'", Long.class, id) == 0) reanudar(id, quien);
    }
    /** El texto sin acentos, signos ni el nombre del cliente, que es lo único que cambia entre un automático y otro. */
    private static String huella(String t, Caso c) {
        var suyo = new HashSet<String>(); for (Object n : Arrays.asList(c.contacto, c.perfil.get("nombre"))) if (n != null) suyo.addAll(List.of(palabras(n.toString()))); return String.join(" ", Arrays.stream(palabras(t)).filter(x -> !suyo.contains(x)).toList());
    }
    private static String[] palabras(String t) { return Lectura.plano(t).replaceAll("[^a-z0-9]+", " ").strip().split(" "); }
    /** El saludo que 21Online manda solo, por cualquier canal. */
    public static boolean saludo(String texto) { return String.join(" ", palabras(texto)).equals(SALUDO); }
    private boolean automatico(Caso c, JsonNode m, String texto, String via) {
        if (via != null && SIN_PERSONA.contains(via) || m.at("/metadata/source").asString("").equals("meta_business_agent")) return true; if (via != null && !via.equals("api")) return false;
        return saludo(texto) || Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_automatico where huella = ?)", Boolean.class, huella(texto, caso(c.id))));
    }
    public void pausar(long id, String quien) { detener(id, "PAUSA", "La pausó " + quien); }
    private void detener(long id, String estado, String motivo) {
        int n = jdbc.update("update piloto_caso set estado = ?, motivo = ?, espera_desde = null, humano_en = case when ? = 'HUMANO' then coalesce(humano_en, ?) else humano_en end where id = ? and estado <> ? and estado <> 'BAJA'", estado, motivo, estado, ts(reloj.ahora()), id, estado);
        cancelar(id, motivo); if (n > 0 && estado.equals("HUMANO")) canalizador.humano(id); if (n > 0) evento(id, estado, motivo);
    }
    private void cancelar(Long caso, String motivo) { jdbc.update("update piloto_envio set estado = 'CANCELADO', error = ? where estado in ('PENDIENTE','ENVIANDO') and (?::bigint is null or caso_id = ?)", motivo, caso, caso); }
    /** Solo el teléfono de prueba, o el ensayo, usa comandos y recibe diagnósticos. */
    private boolean dePrueba(Caso c) { return c.simulado || c.telefono.equals(permiso.telefono()); }
    private boolean vigente(Caso c) { return dePrueba(c) || todos(); }
    private static Map<String, Object> origen(JsonNode x) { JsonNode r = x.path("referral"); var o = new LinkedHashMap<String, Object>(); for (String k : List.of("kind", "headline", "sourceUrl", "adId")) if (!r.path(k).asString("").isBlank()) o.put(k, r.path(k).asString("")); return o; }
    private void abrir() {
        Permiso.Conversacion v = permiso.conversacion(caso(false).map(Caso::conversacion).orElse(null)); Instant ya = reloj.ahora(); var o = origen(v.datos());
        jdbc.update("insert into piloto_caso(conversacion_id, telefono, motivo, origen, desde, creado_en) values (?,?,'Esperando que Dirección inicie la prueba',?::jsonb,?,?) on conflict (conversacion_id) do update set origen = excluded.origen", v.id(), permiso.telefono(), json.writeValueAsString(o), ts(ya), ts(ya)); verConversacion = ya.plusSeconds(60);
    }

    // ---------- Vuelta ----------
    public void vuelta() {
        if (!ocupado.compareAndSet(false, true)) return;
        try { cuida(() -> {
            boolean real = cerrado().isEmpty(), ensayo = !paro() && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_caso c where simulado and (espera_desde is not null or exists (select 1 from piloto_seleccion s where s.caso_id = c.id and s.prueba = c.prueba and s.respondida_en is not null and s.aplicada_en is null) or exists (select 1 from piloto_envio e where e.caso_id = c.id and e.estado in ('PENDIENTE','ENVIANDO'))))", Boolean.class));
            if (!real && !ensayo || !apartar()) return;
            if (ensayo) caso(true).ifPresent(c -> lanza(c, () -> atender(c)));
            if (real) if (todos()) conversaciones(); else conversacion();
        }); } finally { ocupado.set(false); }
    }
    private void cuida(Runnable paso) {
        try { paso.run(); }
        catch (Zernio.Error e) { falla(e.getMessage(), e.codigo == 401 || e.codigo == 403 ? 300 : e.codigo == 429 ? 60 : 20); } catch (IllegalStateException e) { falla(e.getMessage(), 60); }
        catch (RuntimeException e) { LOG.error("El piloto falló: {}", e.getClass().getSimpleName(), sinDatos(e)); falla("Error interno (" + e.getClass().getSimpleName() + ")", 30); }
    }
    /** Solo la vuelta aparta conversaciones; si no hay lugar, la siguiente vuelta lo intenta. Con una a la vez, trabaja aquí mismo. */
    // shortcut: tres a la vez, por la memoria del servidor y el límite de Zernio; subir ZERNIO_A_LA_VEZ si crece el plan.
    private void lanza(Caso c, Runnable paso) {
        if (enCurso.size() >= aLaVez || !enCurso.add(c.id)) return; Runnable r = () -> { try { cuida(paso); } finally { enCurso.remove(c.id); } };
        if (aLaVez == 1) r.run(); else Thread.startVirtualThread(r);
    }
    private static Throwable sinDatos(Throwable e) { Throwable x = new Throwable(e.getClass().getName()); x.setStackTrace(e.getStackTrace()); return x; }
    private void falla(String m, int seg) {
        if (!m.equals(error)) evento(null, "ERROR", m); error = m; leerDesde = reloj.ahora().plusSeconds(seg);
        if (fallaDesde == null) fallaDesde = reloj.ahora(); else if (fallaDesde.plusSeconds(300).isBefore(reloj.ahora())) { sinAviso = false; canalizador.detenido(m); }
    }
    private void bien() { error = null; fallaDesde = null; if (!sinAviso) { canalizador.detenido(null); sinAviso = true; } }
    /** Una sola copia de la app trabaja; si se apaga, otra la releva en tres minutos. */
    /** Al desplegar conviven dos copias: manda la que arrancó después, y la vieja ya no contesta. */
    private boolean apartar() { return jdbc.update("update piloto_control set dueno = ?, hasta = ? where dueno is null or dueno = ? or hasta < ? or dueno collate \"C\" < ?", yo, ts(reloj.ahora().plusSeconds(180)), yo, ts(reloj.ahora()), yo) > 0; }
    @PreDestroy void soltar() { try { jdbc.update("update piloto_control set dueno = null where dueno = ?", yo); } catch (RuntimeException e) { } }

    private void conversacion() {
        Caso c = caso(false).orElse(null);
        if (c == null) { if (reloj.ahora().isBefore(leerDesde)) return; abrir(); c = caso(false).orElseThrow(); }
        if (enCurso.contains(c.id)) return; if (reloj.ahora().isBefore(leerDesde) && (error != null || !toca(c))) return;
        leer(c); boolean viva = jdbc.queryForObject("select count(*) from piloto_mensaje where caso_id = ? and en > ?", Long.class, c.id, ts(reloj.ahora().minusSeconds(1200))) > 0;
        leerDesde = reloj.ahora().plusSeconds(viva ? 4 : 12); bien(); atender(caso(c.id)); canalizar(caso(c.id));
    }
    // ---------- Todos los clientes ----------
    /** Pregunta a Zernio qué cambió, lee solo esas conversaciones y atiende las que esperan, la más antigua primero. */
    private void conversaciones() {
        boolean listo = !reloj.ahora().isBefore(leerDesde); if (!listo && error != null) return;
        if (listo) { permiso.cuentaCorrecta(); descubrir(); leerDesde = reloj.ahora().plusSeconds(6); bien(); }
        for (Caso c : jdbc.query("select * from piloto_caso where not simulado and por_leer order by id limit 20", this::fila)) if (!enCurso.contains(c.id)) uno(c, () -> { leer(c); jdbc.update("update piloto_caso set por_leer = false where id = ?", c.id); yaLaLleva(c); });
        Timestamp ya = ts(reloj.ahora());
        for (Caso c : jdbc.query("select c.* from piloto_caso c where not simulado and (estado in ('IA','ENTREGADO') and (espera_desde is not null and (no_antes is null or no_antes <= ?) or exists (select 1 from piloto_envio e where e.caso_id = c.id and e.estado in ('PENDIENTE','ENVIANDO') and e.no_antes <= ?)) or estado <> 'BAJA' and exists (select 1 from piloto_seleccion s where s.caso_id = c.id and s.prueba = c.prueba and s.respondida_en is not null and s.aplicada_en is null)) order by espera_desde nulls last, id limit 20", this::fila, ya, ya)) { if (error != null) return; lanza(c, () -> uno(c, () -> atender(caso(c.id)))); }
        for (Caso c : jdbc.query("select c.* from piloto_caso c left join piloto_canalizacion k on k.caso_id = c.id and k.prueba = c.prueba where not simulado and c.estado = 'ENTREGADO' and (k.id is null or k.no_antes <= ? and k.estado not in ('ATENCION_HUMANA','ERROR_ASIGNACION') and k.creado_en > ?) order by k.no_antes nulls first, c.id limit 20", this::fila, ya, ts(reloj.ahora().minus(Duration.ofDays(7))))) lanza(c, () -> uno(c, () -> canalizar(caso(c.id))));
    }
    /** Qué propiedad pidió cada mensaje se anota al llegar. Lo que no se pudo anotar entonces se anota después; repetirlo no lo duplica. */
    public void anotarPendientes() {
        for (var x : jdbc.queryForList("select m.externo_id, m.texto, m.en, c.conversacion_id, right(c.telefono, 10) quien from piloto_mensaje m join piloto_caso c on c.id = m.caso_id where not c.simulado and m.autor = 'CLIENTE' and m.externo_id is not null and m.externo_id not like 'seleccion:%' and c.telefono is distinct from ? and m.en > ? and not exists (select 1 from zernio_evento z where z.id = 'wa:' || m.externo_id) order by m.en limit 200", permiso.telefono(), ts(reloj.ahora().minus(Duration.ofDays(30)))))
            try { String t = (String) x.get("texto"); cual.anota("wa:" + x.get("externo_id"), (String) x.get("conversacion_id"), (String) x.get("quien"), t.matches("\\[[^\\]]+\\]") ? "" : t, json.createObjectNode(), "WhatsApp", ((Timestamp) x.get("en")).toInstant(), reloj.ahora()); } catch (RuntimeException e) { LOG.warn("Sin anotar qué propiedad pidió: {}", e.getClass().getSimpleName()); }
    }
    /** Un cliente que ya atiende una persona también espera: a los 30 minutos de oficina sale en Alertas y se quita solo cuando le contestan. «De acuerdo, gracias» no espera. Con el cliente no se habla. */
    public void olvidos() {
        if (!todos() || !cerrado().isEmpty() || error != null || !Horario.abierto(reloj.mx())) return; Instant ya = reloj.ahora();
        for (var x : jdbc.queryForList("select c.id, c.estado, right(c.telefono, 4) fin, c.contacto, c.olvido_id, z.en avisado, s.desde, s.textos from piloto_caso c left join alerta z on z.id = c.olvido_id left join lateral (select min(m.en) desde, string_agg(m.texto, ' ' order by m.en) textos from piloto_mensaje m where m.caso_id = c.id and m.autor = 'CLIENTE' and m.en > ? and m.en > coalesce((select max(p.en) from piloto_mensaje p where p.caso_id = c.id and p.autor in ('PERSONA','BOT')), '-infinity') and (c.estado <> 'BAJA' or m.en > (select max(v.en) from piloto_evento v where v.caso_id = c.id and v.tipo = 'BAJA'))) s on true where not c.simulado and c.telefono is distinct from ? and (c.olvido_id is not null or c.estado in ('HUMANO','PAUSA','BAJA') and s.desde is not null)", ts(ya.minus(Duration.ofDays(3))), permiso.telefono())) {
            Timestamp desde = (Timestamp) x.get("desde"), avisado = (Timestamp) x.get("avisado"); long id = ((Number) x.get("id")).longValue(); boolean espera = desde != null && List.of("HUMANO", "PAUSA", "BAJA").contains(caso(id).estado) && !com.jlprime.api.bot.Agente.CORTESIA.matcher((String) x.get("textos")).matches();
            if (avisado != null && (!espera || avisado.before(desde))) { jdbc.update("update alerta set resuelta = true where id = ?", x.get("olvido_id")); jdbc.update("update piloto_caso set olvido_id = null where id = ?", id); avisado = null; }
            if (!espera || avisado != null || Horario.minutos(Horario.reloj(desde.toInstant()), ya) < 30) continue; String n = (String) x.get("contacto");
            jdbc.update("update piloto_caso set olvido_id = ? where id = ?", canalizador.olvido((n == null ? "Un cliente" : n) + " (termina en " + x.get("fin") + ") escribió a las " + desde.toInstant().atZone(Horario.ZONA).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm 'del' dd/MM")) + switch ((String) x.get("estado")) { case "PAUSA" -> " y Centurionsito está detenido en esa conversación: nadie le ha contestado."; case "BAJA" -> " después de pedir que no le escribieran. Centurionsito no le contesta: decidan si alguien lo hace."; default -> " y la persona que lo atiende no le ha contestado."; } + " Revísenlo en Omnicanal."), id);
        }
    }
    /** Lo que falla en una conversación no detiene las demás; si falla Zernio completo, sí. */
    private void uno(Caso c, Runnable paso) {
        try { paso.run(); }
        catch (Zernio.Error e) { if (e.codigo != 400 && e.codigo != 404) throw e; aparte(c, e.getMessage()); }
        catch (RuntimeException e) { LOG.error("Asistente: falló una conversación: {}", e.getClass().getSimpleName(), sinDatos(e)); aparte(c, "Error interno (" + e.getClass().getSimpleName() + ")"); }
    }
    private void aparte(Caso c, String que) { jdbc.update("update piloto_caso set por_leer = false where id = ?", c.id); evento(c.id, "ERROR", que); detener(c.id, "PAUSA", "Se detuvo por un error: " + que); }
    private void descubrir() {
        String desde = jdbc.queryForObject("select coalesce(cambios_desde, to_char(abierto_desde at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')) from piloto_control", String.class), cursor = null;
        for (int i = 0; i < 10; i++) {
            JsonNode r = zernio.cambios(permiso.cuenta(), desde, cursor); r.path("data").forEach(this::conocer); String sigue = r.at("/sync/nextUpdatedSince").asString(""); if (!sigue.isBlank()) jdbc.update("update piloto_control set cambios_desde = ?", sigue);
            cursor = r.at("/pagination/nextCursor").asString(""); if (!r.at("/pagination/hasMore").asBoolean(false) || cursor.isBlank()) return;
        }
    }
    private void conocer(JsonNode x) {
        String id = x.path("id").asString(""), t = permiso.participante(x), visto = x.path("updatedAt").asString("") + "|" + x.path("updatedTime").asString(""); if (id.isEmpty() || t == null || x.path("contactBlocked").asBoolean(false)) return;
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from asesor where right(regexp_replace(telefono, '\\D', '', 'g'), 10) = right(?, 10) or whatsapp = right(?, 10))", Boolean.class, t, t)) && !t.equals(permiso.telefono()) || List.of(jdbc.queryForObject("select valor from ajuste where clave = 'telefonos_equipo'", String.class).split("[,\\s]+")).contains(t.substring(Math.max(0, t.length() - 10)))) return;       // el equipo no es cliente
        jdbc.update("insert into piloto_caso(conversacion_id, telefono, estado, origen, desde, creado_en, por_leer, visto) select ?, ?, 'IA', ?::jsonb, abierto_desde, ?, true, ? from piloto_control on conflict (conversacion_id) do update set por_leer = piloto_caso.por_leer or piloto_caso.visto is distinct from excluded.visto, visto = excluded.visto", id, t, json.writeValueAsString(origen(x)), ts(reloj.ahora()), visto);
        contacto(jdbc.query("select * from piloto_caso where conversacion_id = ?", this::fila, id).getFirst(), x);
    }
    /** Si alguna vez contestó una persona y nadie devolvió la conversación, sigue siendo suya. */
    private void yaLaLleva(Caso c) {
        if (!dePrueba(c) && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_mensaje m join piloto_caso c on c.id = m.caso_id where c.id = ? and c.estado in ('IA','ENTREGADO') and m.autor = 'PERSONA' and (c.devuelta_en is null or m.en > c.devuelta_en))", Boolean.class, c.id))) detener(c.id, "HUMANO", "Ya la atendía una persona");
    }

    private static final Map<String, String> HITOS = Map.of("ASESOR_DETERMINADO", "Le toca, falta comprobarlo en 21Online", "ASIGNACION_CONFIRMADA", "21Online ya lo muestra con quien toca; empieza su plazo", "PLAZO_VENCIDO", "Venció el plazo de respuesta; ahora le toca", "REASIGNACION_PENDIENTE", "Falta pasarlo en el Pipeline de 21Online", "REASIGNACION_CONFIRMADA", "21Online ya muestra el cambio; empieza su plazo");
    /** Lleva la entrega a 21Online. Se apoya en la base: tras un reinicio sigue donde iba. */
    private void canalizar(Caso c) {
        if (!c.estado.equals("ENTREGADO") || !vigente(c) || !modo().equals("RESPONDE") || !permiso.envia() || !cerrado().isEmpty()) return;
        var habia = canalizador.de(c).orElse(null); canalizador.preparar(c, opciones(c)); String antes = canalizador.etapa(c), aviso = canalizador.avanzar(c, c.telefono), ahora = canalizador.etapa(c);
        var hay = canalizador.de(c).orElse(null); for (String h : Canalizador.hitos(habia, hay)) evento(c.id, h, HITOS.get(h) + ": " + hay.quien());
        String nota = canalizador.de(c).map(e -> notas.sola(c, opciones(c), e.creada())).orElse(null); if (nota != null) evento(c.id, "NOTA_21ONLINE", nota); // el resumen ya está disponible para la asesora
        if (aviso != null) evento(c.id, "PLAZO", aviso);
        if (!antes.equals(ahora)) evento(c.id, ahora, canalizador.situacion(c).replace('\n', '.')); if (aviso != null && dePrueba(c)) poner(c, "DIAGNOSTICO", "🧪 " + aviso, null, null);
    }
    /** Hay algo por contestar o por enviar en este momento. */
    private boolean toca(Caso c) { return !seleccion.pendientes(c).isEmpty() || c.espera != null && (c.noAntes == null || !reloj.ahora().isBefore(c.noAntes)) || Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_envio where caso_id = ? and estado in ('PENDIENTE','ENVIANDO') and no_antes <= ?)", Boolean.class, c.id, ts(reloj.ahora()))); }
    /** Trae lo nuevo. Vuelve a comprobar la conversación cada minuto, y cada mensaje por separado. */
    private void leer(Caso c) {
        if (!todos() && reloj.ahora().isAfter(verConversacion)) { contacto(c, permiso.conversacion(c.conversacion).datos()); verConversacion = reloj.ahora().plusSeconds(60); }
        var ms = new ArrayList<JsonNode>(); zernio.mensajes(c.conversacion, permiso.cuenta()).path("data").forEach(ms::add); Collections.reverse(ms);
        // Si hubo más de lo que cabe en una lectura, pudo contestar una persona sin que se viera.
        if (ms.size() >= 50) { JsonNode m = ms.getFirst(); if (cuando(m, reloj.ahora()).isAfter(c.desde) && jdbc.queryForObject("select count(*) from piloto_mensaje where caso_id = ? and externo_id = ?", Long.class, c.id, m.path("id").asString("")) == 0) detener(c.id, "PAUSA", "Hay demasiados mensajes sin revisar"); }
        for (JsonNode m : ms) entra(c, m);
    }
    /** El nombre que muestra WhatsApp. No es un dato confirmado: por eso va aparte del perfil. */
    private void contacto(Caso c, JsonNode v) { String n = Filtro.sinContacto(v.path("participantName").asString("")).replace("[teléfono]", "").replaceAll("[\\p{Cntrl}<>{}\\[\\]]", " ").strip(); if (n.length() > 60) n = n.substring(0, 60); if (n.matches(".*\\p{L}.*") && !n.equals(c.contacto)) jdbc.update("update piloto_caso set contacto = ? where id = ?", n, c.id); }
    private Instant abierto() { Timestamp t = jdbc.queryForObject("select abierto_desde from piloto_control", Timestamp.class); return t == null ? Instant.EPOCH : t.toInstant(); }
    private static Instant cuando(JsonNode m, Instant si) { for (String k : List.of("sentAt", "createdAt")) try { return OffsetDateTime.parse(m.path(k).asString("")).toInstant(); } catch (java.time.DateTimeException e) { } return si; }
    private void entra(Caso c, JsonNode m) {
        String id = m.path("id").asString(""), entrega = m.path("deliveryStatus").asString(null), via = m.path("sentVia").asString(null), dir = m.path("direction").asString(""); if (id.isEmpty()) return;
        if (entrega != null && jdbc.update("update piloto_mensaje set entrega = ? where caso_id = ? and externo_id = ? and entrega is distinct from ?", entrega, c.id, id, entrega) > 0 && entrega.equals("failed")) evento(c.id, "NO_LLEGO", "WhatsApp no entregó un mensaje");
        if (jdbc.queryForObject("select count(*) from piloto_mensaje where caso_id = ? and externo_id = ?", Long.class, c.id, id) > 0 || !List.of("incoming", "outgoing").contains(dir)) return;
        Instant en = cuando(m, reloj.ahora()); boolean viejo = en.isBefore(c.desde) || !dePrueba(c) && en.isBefore(abierto()); String texto = m.path("message").asString("").strip(); if (texto.equalsIgnoreCase("[Unsupported message]")) texto = "[Mensaje sin texto]";       // así avisa WhatsApp de lo que no sabe mostrar
        if (dir.equals("incoming")) {
            if (!permiso.de(c.telefono, m, c.conversacion)) { if (!viejo) detener(c.id, "PAUSA", dePrueba(c) ? "Llegó un mensaje de alguien que no es el teléfono autorizado" : "Llegó un mensaje de otro teléfono"); return; }
            if (texto.isEmpty()) texto = viejo || !dePrueba(c) && !caso(c.id).puedeHablar() ? "[Archivo]" : adjunto(m); else if (!m.path("attachments").isEmpty()) texto += " " + tipo(m.path("attachments").get(0));
            String dijo = dePrueba(c) ? comoOrden(texto) : texto; boolean orden = dePrueba(c) && dijo.startsWith("/"); tx.executeWithoutResult(s -> { guardar(c.id, id, orden ? "COMANDO" : "CLIENTE", dijo, via, en); if (viejo) return; if (orden) comando(c.id, dijo, en); else escribio(c.id, dijo); });
            if (!dePrueba(c)) try { cual.anota("wa:" + id, c.conversacion, c.telefono.substring(c.telefono.length() - 10), m.path("message").asString(""), com.jlprime.api.asignacion.Canales.meta(m, null), "WhatsApp", en, reloj.ahora()); } catch (RuntimeException e) { LOG.warn("Sin anotar qué propiedad pidió: {}", e.getClass().getSimpleName()); } return;
        }
        if (!m.path("conversationId").asString("").equals(c.conversacion)) return;
        if (jdbc.queryForObject("select count(*) from piloto_envio where caso_id = ? and ? = any(externos)", Long.class, c.id, id) > 0) return;
        // Se cortó o se canceló a medio envío y sí había salido: es mío.
        List<Long> cortado = jdbc.queryForList("select id from piloto_envio where caso_id = ? and estado in ('ENVIANDO','PENDIENTE','CANCELADO','FALLIDO') and intentos > 0 and btrim(texto) = ? order by id limit 1", Long.class, c.id, texto);
        if (!cortado.isEmpty()) { salio(c, envio(cortado.getFirst()), List.of(id), "ENVIADO", en); return; }
        boolean automatico = automatico(c, m, texto, via);
        String dijo = texto.isEmpty() ? "[Archivo]" : texto;
        tx.executeWithoutResult(s -> {
        guardar(c.id, id, automatico ? "SISTEMA" : "PERSONA", dijo, via, en);
        if (!viejo && !automatico) detener(c.id, "HUMANO", "Contestó una persona desde la bandeja" + (via == null ? "" : " (" + via + ")"));       // sin prueba de quién fue, también se calla
        });
    }
    private String adjunto(JsonNode m) {
        for (JsonNode a : m.path("attachments")) {
            String t = a.path("type").asString("");
            if (t.equals("audio")) { try { if (openai.motivo(false) == null) { String dijo = openai.transcribir(zernio.audio(a.path("url").asString(""))); if (dijo != null && !dijo.isBlank()) return "🎤 " + dijo; } } catch (RuntimeException e) { LOG.warn("Piloto: no se pudo leer una nota de voz ({})", e.getClass().getSimpleName()); } return "[Nota de voz]"; }
            return tipo(a);
        }
        return "[Mensaje sin texto]";
    }
    private static String tipo(JsonNode a) { return switch (a.path("type").asString("")) { case "image" -> "[Imagen]"; case "video" -> "[Video]"; case "audio" -> "[Nota de voz]"; default -> "[Archivo]"; }; }
    private void escribio(long id, String texto) {
        // «Baja» a secas, después de preguntarle por plantas, es una planta.
        boolean planta = texto.strip().matches("(?iu)(la |en )?baja[\\s.!]*") && jdbc.queryForList("select texto from piloto_mensaje where caso_id = ? and autor in ('BOT','PERSONA') order by en desc, id desc limit 1", String.class, id).stream().anyMatch(t -> Lectura.plano(t).matches("(?s).*\\b(plantas?|pisos?|niveles)\\b.*"));
        if (!planta && Lectura.de(texto).baja()) { jdbc.update("update piloto_caso set estado = 'BAJA', motivo = 'Pidió no recibir mensajes', espera_desde = null where id = ?", id); cancelar(id, "El cliente pidió BAJA"); evento(id, "BAJA", "Pidió no recibir mensajes"); Caso c = caso(id); if (!dePrueba(c)) canalizador.baja(c); return; }
        jdbc.update("update piloto_caso set espera_desde = coalesce(espera_desde, ?), no_antes = ?, fallos = 0 where id = ? and estado in ('IA','ENTREGADO')", ts(reloj.ahora()), ts(reloj.ahora().plusSeconds(2)), id);      // espera por si sigue escribiendo
    }
    /** En el ensayo el cliente, o el asesor, se escriben desde Salvia. Nada sale. */
    public void ensayar(String escrito, boolean persona) {
        String texto = persona ? escrito : comoOrden(escrito);
        Caso c = caso(true).orElseThrow(() -> new IllegalArgumentException("Primero inicie un ensayo")); if (paro()) throw new IllegalArgumentException("Está puesto el paro de emergencia");
        boolean orden = !persona && texto.startsWith("/"); Instant ya = reloj.ahora(); guardar(c.id, ENSAYO + ":" + UUID.randomUUID(), persona ? "PERSONA" : orden ? "COMANDO" : "CLIENTE", texto, "ensayo", ya);
        if (orden) tx.executeWithoutResult(s -> comando(c.id, texto, ya)); else if (persona) detener(c.id, "HUMANO", "Contestó una persona (ensayo)"); else escribio(c.id, texto);
    }

    // ---------- Pensar y contestar ----------
    private void atender(Caso c) {
        recoge(c); enviar(c); c = caso(c.id);
        if (c.espera == null || !c.puedeHablar() || pendientes(c.id) || c.noAntes != null && reloj.ahora().isBefore(c.noAntes)) return;
        long visto = ultimo(c.id); Turno t = null; String no = openai.motivo(c.simulado);
        if (no == null && turnosHoy(c.id) >= 60) no = "Se alcanzó el máximo de respuestas de hoy";
        if (no == null) try { t = ia.pensar(c, historia(c), opciones(c)); }
        catch (OpenAi.Error e) { no = e.getMessage(); if (e.reintentar && c.fallos < 2) { jdbc.update("update piloto_caso set fallos = fallos + 1, no_antes = ? where id = ?", ts(reloj.ahora().plusSeconds(8)), c.id); return; } }
        catch (RuntimeException e) { LOG.error("Piloto: el turno falló: {}", e.getClass().getSimpleName(), sinDatos(e)); no = "Error interno"; if (c.fallos < 2) { jdbc.update("update piloto_caso set fallos = fallos + 1, no_antes = ? where id = ?", ts(reloj.ahora().plusSeconds(8)), c.id); return; } }
        if (!apartar()) return;
        if (!c.simulado) { if (!cerrado().isEmpty()) return; leer(c); }       // pudo contestar una persona mientras pensaba
        Caso ya = caso(c.id); if (!ya.puedeHablar() || paro() || ya.prueba != c.prueba) return;       // con /reiniciar, lo pensado ya no aplica
        if (t != null && ultimo(c.id) > visto && c.fallos < 2) { jdbc.update("update piloto_caso set fallos = fallos + 1 where id = ?", c.id); return; }       // escribió otra vez: se contesta todo junto
        if (t == null && jdbc.queryForObject("select count(*) from piloto_evento where caso_id = ? and tipo = 'SIN_IA' and en >= ?", Long.class, c.id, ts(reloj.hoy().isAfter(c.desde) ? reloj.hoy() : c.desde)) > 0) { jdbc.update("update piloto_caso set no_antes = ?, fallos = 0 where id = ?", ts(reloj.ahora().plusSeconds(600)), c.id); if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_evento where caso_id = ? and tipo = 'CALLADO' and en >= ?)", Boolean.class, c.id, ts(c.espera)))) evento(c.id, "CALLADO", "Escribió otra vez y todavía no se le contesta: " + no); return; }       // sigue esperando: se retoma cuando vuelva la IA
        if (t == null) { evento(c.id, "SIN_IA", no); t = new Turno("Gracias por su mensaje. En este momento tengo una demora para consultar la información; dejé registrada su solicitud para que un asesor le dé seguimiento por este medio.", List.of(), List.of(), 0, List.of(), List.of(), null, c.estado.equals("ENTREGADO") ? null : "OTRO: Quedó un mensaje sin contestar; revise lo último que escribió"); }
        Turno listo = t; tx.executeWithoutResult(s -> encolar(ya, listo)); enviar(caso(c.id));
    }
    private long ultimo(long caso) { return jdbc.queryForObject("select coalesce(max(id), 0) from piloto_mensaje where caso_id = ? and autor = 'CLIENTE'", Long.class, caso); }
    private long turnosHoy(long caso) { return jdbc.queryForObject("select count(*) from piloto_evento where caso_id = ? and tipo = 'RESPUESTA' and en >= ?", Long.class, caso, ts(reloj.hoy())); }
    private boolean pendientes(long caso) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_envio where caso_id = ? and estado in ('PENDIENTE','ENVIANDO'))", Boolean.class, caso)); }
    public List<Mensaje> historia(Caso c) { return jdbc.query("select id, autor, texto, en from piloto_mensaje where caso_id = ? and en >= ? and autor not in ('COMANDO','DIAGNOSTICO') and (? or via is distinct from 'borrador') order by en, id", (r, i) -> new Mensaje(r.getLong(1), r.getString(2), r.getString(3), en(r, "en")), c.id, ts(c.desde), !modo().equals("RESPONDE")); }
    public List<Map<String, Object>> opciones(Caso c) { return jdbc.queryForList("select o.ronda, o.numero, row_number() over (partition by o.ronda order by o.numero) lugar, p.id propiedad_id, split_part(p.clave, '--', 1) clave, p.titulo, p.zona, o.estado, o.motivo from piloto_opcion o join propiedad p on p.id = o.propiedad_id where o.caso_id = ? and o.prueba = ? and exists (select 1 from piloto_envio e where e.caso_id = o.caso_id and e.prueba = o.prueba and (e.tipo = 'FICHA' and e.propiedad_id = o.propiedad_id or e.tipo = 'SELECCION' and e.ronda = o.ronda) and e.estado not in ('CANCELADO','FALLIDO')) order by o.numero", c.id, c.prueba); }
    private void encolar(Caso c, Turno t) {
        if (t.seleccion.isEmpty()) poner(c, "TEXTO", t.mensaje + (c.saludado ? "" : aviso), null, null);
        else { borraRonda(c, t.ronda); var ns = t.seleccion.stream().map(p -> opcion(c, p, t.ronda)).toList(); poner(c, "SELECCION", Seleccion.mensaje(t.mensaje, t.seleccion, ns, seleccion.crear(c, t.ronda)) + (c.saludado ? "" : aviso), null, null, t.ronda); }
        for (Propiedad p : t.opciones) {
            int n = opcion(c, p, 0);
            // Con foto se ve de inmediato; el PDF sale cuando le interesa. Sin foto, va el PDF desde el principio.
            poner(c, "FICHA", Recomendador.mensaje(p, n), p, ficha.foto(p));
        }
        for (String[] f : t.fotos) poner(c, "IMAGEN", f[2], propiedades.findById(Long.valueOf(f[0])).orElseThrow(), f[1]);
        for (Propiedad p : t.pdfs) if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_envio where caso_id = ? and prueba = ? and propiedad_id = ? and tipo = 'FICHA' and url is null and estado not in ('CANCELADO','FALLIDO'))", Boolean.class, c.id, c.prueba, p.id))) poner(c, "FICHA", "Ficha en PDF · " + Filtro.sinContacto(p.titulo) + "\nClave " + Recomendador.clave(p) + ". Sujeta a disponibilidad.", p, null);
        if (t.cierre != null && !t.cierre.isBlank()) poner(c, "TEXTO", t.cierre, null, null);
        if (t.entrega != null) { jdbc.update("update piloto_caso set estado = 'ENTREGADO', motivo = ?, resumen = ? where id = ? and estado in ('IA','ENTREGADO')", t.entrega, Conversador.resumen(caso(c.id), t.entrega, opciones(c)), c.id); evento(c.id, "ENTREGA", t.entrega); if (!c.estado.equals("ENTREGADO") && dePrueba(c)) poner(c, "DIAGNOSTICO", simulador.diagnostico(caso(c.id), opciones(c), canalizador.situacion(caso(c.id))), null, null); }
        else if (c.estado.equals("ENTREGADO")) jdbc.update("update piloto_caso set resumen = ? where id = ?", Conversador.resumen(caso(c.id), c.motivo, opciones(c)), c.id);       // cambió la visita o un dato después de entregar
        jdbc.update("update piloto_caso set espera_desde = null, fallos = 0 where id = ?", c.id); evento(c.id, "RESPUESTA", t.opciones.isEmpty() && t.seleccion.isEmpty() ? "Contestó" : "Contestó con propiedades: " + (t.opciones.size() + t.seleccion.size()));
    }
    /** El número con que el cliente la conoce: seguido entre rondas y siempre el mismo. */
    private int opcion(Caso c, Propiedad p, int ronda) {
        Integer hay = jdbc.query("select numero from piloto_opcion where caso_id = ? and prueba = ? and propiedad_id = ?", r -> r.next() ? (Integer) r.getInt(1) : null, c.id, c.prueba, p.id);
        int n = hay != null ? hay : jdbc.queryForObject("select coalesce(max(numero), 0) + 1 from piloto_opcion where caso_id = ? and prueba = ?", Integer.class, c.id, c.prueba);
        if (hay == null) jdbc.update("insert into piloto_opcion(caso_id, prueba, ronda, numero, propiedad_id, precio, en) values (?,?,?,?,?,?,?)", c.id, c.prueba, ronda, n, p.id, p.precio, ts(reloj.ahora()));
        else jdbc.update("update piloto_opcion set ronda = greatest(ronda, ?), precio = ? where caso_id = ? and prueba = ? and numero = ?", ronda, p.precio, c.id, c.prueba, n);
        return n;
    }
    /** Lo que marcó en la página cuenta como si lo hubiera escrito, pero no abre la ventana de 24 horas de WhatsApp. */
    private void recoge(Caso c) {
        for (var p : seleccion.pendientes(c)) tx.executeWithoutResult(s -> {
            if (!seleccion.aplicada(p)) return; var r = p.r();
            for (var o : opciones(c)) {
                int n = ((Number) o.get("numero")).intValue(); if (((Number) o.get("ronda")).intValue() != p.ronda()) continue; String que = r.favoritas().contains(n) ? "FAVORITA" : r.descartadas().contains(n) ? "DESCARTADA" : "MOSTRADA";
                jdbc.update("update piloto_opcion set estado = ?, motivo = case when ? = 'DESCARTADA' then coalesce(?, motivo) else motivo end where caso_id = ? and prueba = ? and numero = ?", que, que, r.nada() ? r.comentario() : null, c.id, c.prueba, n); ia.confirma(c.id, String.valueOf(o.get("clave")), que.equals("FAVORITA"));
            }
            guardar(c.id, "seleccion:" + p.id() + ":" + p.envio(), "CLIENTE", p.texto(), "seleccion", reloj.ahora()); evento(c.id, "SELECCION", r.nada() ? "Ninguna le convenció" : "Marcó sus favoritas en la página"); escribio(c.id, p.texto());
            if (!dePrueba(c) && (!c.puedeHablar() || !ventana(c.id))) canalizador.marco(c, p.texto());       // Centurionsito ya no puede contestarle: que alguien lo sepa
        });
    }
    private void poner(Caso c, String tipo, String texto, Propiedad p, String url) { poner(c, tipo, texto, p, url, null); }
    private void poner(Caso c, String tipo, String texto, Propiedad p, String url, Integer ronda) {
        jdbc.update("insert into piloto_envio(caso_id, prueba, tipo, texto, propiedad_id, precio, url, llave, no_antes, creado_en, ronda) values (?,?,?,?,?,?,?,?,?,?,?)", c.id, c.prueba, tipo, texto, p == null ? null : p.id, p == null ? null : p.precio, url, "piloto-" + UUID.randomUUID(), ts(reloj.ahora()), ts(reloj.ahora()), ronda);
    }
    private Envio envio(long id) { return jdbc.query("select * from piloto_envio where id = ?", this::sobre, id).getFirst(); }
    private Envio sobre(ResultSet r, int i) throws SQLException { return new Envio(r.getLong("id"), r.getString("tipo"), r.getString("texto"), (Long) r.getObject("propiedad_id"), r.getBigDecimal("precio"), r.getString("url"), r.getString("llave"), r.getString("estado"), r.getInt("intentos"), en(r, "creado_en"), en(r, "enviado_en"), (Integer) r.getObject("ronda")); }

    /** Uno por uno, en orden. Antes de cada uno se vuelve a leer la conversación. */
    private void enviar(Caso c) {
        for (int i = 0; i < 20; i++) {
            Envio e = jdbc.query("select * from piloto_envio where caso_id = ? and estado in ('PENDIENTE','ENVIANDO') order by id limit 1", this::sobre, c.id).stream().findFirst().orElse(null); if (e == null || !apartar()) return;
            if (Boolean.TRUE.equals(jdbc.queryForObject("select no_antes > ? from piloto_envio where id = ?", Boolean.class, ts(reloj.ahora()), e.id))) return;
            byte[] pdf = e.tipo.equals("FICHA") && e.url == null && !c.simulado && !e.estado.equals("ENVIANDO") ? hoja(c, e) : null;       // tarda: se hace antes de la última lectura
            if (!c.simulado && i > 0) try { Thread.sleep(pausa); } catch (InterruptedException x) { Thread.currentThread().interrupt(); return; }
            if (!c.simulado && (i > 0 || e.tipo.equals("FICHA"))) leer(c);
            e = envio(e.id); if (!List.of("PENDIENTE", "ENVIANDO").contains(e.estado)) continue;
            if (e.estado.equals("ENVIANDO")) {        // no se sabe si salió: repetirlo podría duplicarlo, así que solo se espera a verlo en la conversación
                if (e.enviado != null && e.enviado.isAfter(reloj.ahora().minusSeconds(90))) return;
                jdbc.update("update piloto_envio set estado = 'FALLIDO' where id = ?", e.id); evento(c.id, "NO_SALIO", "No se pudo comprobar si salió un mensaje"); detener(c.id, "PAUSA", "No se pudo comprobar si salió un mensaje: revise la conversación en 21Online"); return;
            }
            String no = impedimento(caso(c.id), e); if (no != null) { jdbc.update("update piloto_envio set estado = 'CANCELADO', error = ? where id = ?", no, e.id); evento(c.id, "NO_SALIO", no); if (no.equals(VENCIO) && ventana(c.id) && !e.tipo.equals("DIAGNOSTICO")) { deshacer(c, e, no); return; } continue; }
            if (e.tipo.equals("SELECCION") && (no = cambio(c, e)) != null) { deshacer(c, e, no); return; }
            if (c.simulado || !permiso.envia() || !modo().equals("RESPONDE")) { salio(c, e, List.of(), c.simulado ? "SIMULADO" : "BORRADOR", reloj.ahora()); continue; }
            if (jdbc.update("update piloto_envio set estado = 'ENVIANDO', intentos = intentos + 1, enviado_en = ? where id = ? and estado = 'PENDIENTE'", ts(reloj.ahora()), e.id) == 0) continue;
            try {
                List<String> ids = manda(c, e, pdf); salio(c, e, ids, "ENVIADO", reloj.ahora());
                if (ids.isEmpty()) { detener(c.id, "PAUSA", "Zernio no dio el identificador del mensaje: no se podría distinguir de uno de una persona"); return; }
            } catch (Zernio.Error x) {
                if (x.dudoso()) { jdbc.update("update piloto_envio set error = ?, no_antes = ? where id = ?", x.getMessage(), ts(reloj.ahora().plusSeconds(4)), e.id); evento(c.id, "DUDOSO", x.getMessage() + ": se espera a ver si salió"); return; }
                if (x.codigo == 429 && e.intentos < 4) { jdbc.update("update piloto_envio set estado = 'PENDIENTE', error = ?, no_antes = ? where id = ? and estado = 'ENVIANDO'", x.getMessage(), ts(reloj.ahora().plusSeconds(30)), e.id); evento(c.id, "REINTENTO", x.getMessage()); return; }
                if (e.tipo.equals("FICHA") && e.url != null && List.of(400, 413, 415, 422).contains(x.codigo)) { jdbc.update("update piloto_envio set estado = 'PENDIENTE', url = null, llave = ?, error = ? where id = ? and estado = 'ENVIANDO'", "piloto-" + UUID.randomUUID(), x.getMessage(), e.id); jdbc.update("update piloto_envio set estado = 'CANCELADO', error = 'Ya va en PDF' where caso_id = ? and propiedad_id = ? and tipo = 'FICHA' and url is null and estado = 'PENDIENTE' and id <> ?", c.id, e.propiedad, e.id); evento(c.id, "SIN_FOTO", x.getMessage() + ": no aceptó la foto y va en PDF"); continue; }
                jdbc.update("update piloto_envio set estado = 'FALLIDO', error = ? where id = ?", x.getMessage(), e.id); evento(c.id, "NO_SALIO", x.getMessage());
                if (x.codigo == 401 || x.codigo == 403 || x.reintentar) { detener(c.id, "PAUSA", "No se pudo enviar: " + x.getMessage()); return; }
            }
        }
    }
    private byte[] hoja(Caso c, Envio e) { Propiedad p = propiedades.findById(e.propiedad).orElseThrow(); unPdf.lock(); try { return ficha.pdf(p); } catch (RuntimeException x) { evento(c.id, "SIN_FICHA", "No se pudo hacer el PDF de " + p.clave + ": va solo el texto con la liga"); return null; } finally { unPdf.unlock(); } }
    private List<String> manda(Caso c, Envio e, byte[] pdf) {
        if (List.of("TEXTO", "SELECCION", "DIAGNOSTICO").contains(e.tipo)) return zernio.texto(c.conversacion, permiso.cuenta(), e.texto, e.llave);
        if (e.tipo.equals("IMAGEN") || e.url != null) return zernio.imagen(c.conversacion, permiso.cuenta(), e.url, e.texto, e.llave);
        if (pdf == null) return zernio.texto(c.conversacion, permiso.cuenta(), e.texto, e.llave);
        return zernio.pdf(c.conversacion, permiso.cuenta(), pdf, Ficha.nombre(propiedades.findById(e.propiedad).orElseThrow()), e.texto, e.llave);
    }
    private void salio(Caso c, Envio e, List<String> ids, String estado, Instant en) {
        tx.executeWithoutResult(s -> {
            jdbc.update("update piloto_envio set estado = ?, externos = ?, error = null, enviado_en = ? where id = ?", ps -> { ps.setString(1, estado); ps.setArray(2, ps.getConnection().createArrayOf("text", ids.toArray())); ps.setTimestamp(3, ts(reloj.ahora())); ps.setLong(4, e.id); });
            guardar(c.id, ids.isEmpty() ? "envio:" + e.id : ids.getFirst(), e.tipo.equals("DIAGNOSTICO") ? "DIAGNOSTICO" : "BOT", (e.tipo.equals("IMAGEN") || e.url != null ? "📷 " : e.tipo.equals("FICHA") ? "📄 " : "") + e.texto, estado.toLowerCase(), en);
            if (e.texto.contains(aviso)) jdbc.update("update piloto_caso set saludado = true where id = ? and prueba = (select prueba from piloto_envio where id = ?)", c.id, e.id);
        });
    }
    /** Una propiedad de la selección se vendió o cambió de precio antes de salir. */
    private String cambio(Caso c, Envio e) {
        for (var o : jdbc.queryForList("select propiedad_id, precio from piloto_opcion where caso_id = ? and prueba = (select prueba from piloto_envio where id = ?) and ronda = ?", c.id, e.id, e.ronda)) { Propiedad p = propiedades.findById(((Number) o.get("propiedad_id")).longValue()).orElseThrow(); String no = Recomendador.impedimento(p); if (no != null) return p.clave + ": " + no; if (p.precio.compareTo((BigDecimal) o.get("precio")) != 0) return p.clave + ": cambió de precio"; }
        return null;
    }
    /** La ronda no salió: se borra completa y se vuelve a elegir, para que la cantidad anunciada sea la que se manda. */
    private void deshacer(Caso c, Envio e, String no) {
        tx.executeWithoutResult(s -> {
            jdbc.update("update piloto_envio set estado = 'CANCELADO', error = ? where caso_id = ? and estado = 'PENDIENTE' and id >= ?", no, c.id, e.id); if (e.ronda != null) borraRonda(c, e.ronda);
            jdbc.update("update piloto_caso set espera_desde = ?, no_antes = ? where id = ? and estado in ('IA','ENTREGADO')", ts(reloj.ahora()), ts(reloj.ahora()), c.id); evento(c.id, "NO_SALIO", no + ": se vuelve a pensar la respuesta");
        });
    }
    /** Lo que quedó de una ronda que no llegó al cliente. */
    private void borraRonda(Caso c, int ronda) {
        jdbc.update("delete from piloto_seleccion where caso_id = ? and prueba = ? and ronda = ?", c.id, c.prueba, ronda);
        jdbc.update("update piloto_opcion o set ronda = 0 where caso_id = ? and prueba = ? and ronda = ? and exists (select 1 from piloto_envio f where f.caso_id = o.caso_id and f.prueba = o.prueba and f.propiedad_id = o.propiedad_id and f.tipo = 'FICHA' and f.estado not in ('CANCELADO','FALLIDO'))", c.id, c.prueba, ronda);
        jdbc.update("delete from piloto_opcion where caso_id = ? and prueba = ? and ronda = ?", c.id, c.prueba, ronda);
    }
    /** Frases que solo existen en los textos para Dirección. */
    private static final java.util.regex.Pattern INTERNO = java.util.regex.Pattern.compile("(?iu)🧪|prueba interna|asesor propuesto|disponibilidad: pendiente|no contestó en \\d+ minutos|pipeline|21online|nuevo prospecto atendido|por canalizar|motivo de canalización|cómo se decidió|nivel de interés:|folio jlp-");
    /** WhatsApp solo deja escribir libremente dentro de las 24 horas de su último mensaje. */
    private boolean ventana(long caso) { Timestamp u = jdbc.queryForObject("select max(en) from piloto_mensaje where caso_id = ? and autor in ('CLIENTE','COMANDO') and via is distinct from 'seleccion'", Timestamp.class, caso); return u != null && !u.toInstant().isBefore(reloj.ahora().minus(Duration.ofHours(23))); }
    private static final String VENCIO = "Venció antes de salir";
    /** Última puerta. Lo que falte o esté en duda cancela el envío. */
    private String impedimento(Caso c, Envio e) {
        if (paro()) return "Paro de emergencia"; if (!c.puedeHablar()) return c.motivo == null ? "La conversación no está con Centurionsito" : c.motivo;
        if (!c.simulado) { List<String> f = cerrado(); if (!f.isEmpty()) return "El piloto está cerrado: " + String.join(", ", f); if (!vigente(c)) return "No es el teléfono autorizado"; }
        if (!dePrueba(c) && (e.tipo.equals("DIAGNOSTICO") || INTERNO.matcher(e.texto).find())) return "Diagnóstico interno: nunca sale a un cliente";
        if (e.creado.isBefore(reloj.ahora().minus(Duration.ofMinutes(15)))) return VENCIO;
        if (!ventana(c.id)) return "Pasaron 24 horas desde su último mensaje";
        if (e.propiedad != null) {
            Propiedad p = propiedades.findById(e.propiedad).orElseThrow(); String no = Recomendador.impedimento(p); if (no != null) return p.clave + ": " + no; if (p.precio.compareTo(e.precio) != 0) return p.clave + ": cambió de precio";
            if (e.tipo.equals("FICHA")) return null;      // el texto lo armó el sistema con la ficha
        }
        return null;
    }

    // ---------- Registro ----------
    private void guardar(long caso, String externo, String autor, String texto, String via, Instant en) { jdbc.update("insert into piloto_mensaje(caso_id, externo_id, autor, texto, via, en) values (?,?,?,?,?,?) on conflict (caso_id, externo_id) do nothing", caso, externo, autor, texto, via, ts(en)); }
    void evento(Long caso, String tipo, String detalle) { jdbc.update("insert into piloto_evento(caso_id, tipo, detalle, en) values (?,?,?,?)", caso, tipo, detalle, ts(reloj.ahora())); if (List.of("NO_SALIO", "SIN_FICHA", "SIN_FOTO", "DUDOSO", "ERROR_ASIGNACION").contains(tipo)) LOG.warn("Piloto: {}", tipo); }
    static Timestamp ts(Instant i) { return Timestamp.from(i); }
    private static Instant en(ResultSet r, String k) throws SQLException { Timestamp t = r.getTimestamp(k); return t == null ? null : t.toInstant(); }
    private Map<String, Object> mapa(String s) { return s == null ? null : json.readValue(s, new tools.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() { }); }
}
