package com.jlprime.api.piloto;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Solo Dirección, y nunca la cuenta de demostración. Un asesor lee nada más sus prospectos. */
@RestController @RequestMapping("/api/v1/piloto") @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
public class PilotoApi {
    private final Piloto piloto; private final Canalizador canalizador; private final Permiso permiso; private final Zernio zernio; private final JdbcTemplate jdbc; private final Datos d; private final Repos.Propiedades propiedades; private final Ficha ficha; private final Simulador simulador; private final Notas21 notas; private final Repos.Asesores asesores; private final Avisos avisos;
    public PilotoApi(Piloto piloto, Canalizador canalizador, Permiso permiso, Zernio zernio, JdbcTemplate jdbc, Datos d, Repos.Propiedades propiedades, Ficha ficha, Simulador simulador, Notas21 notas, Repos.Asesores asesores, Avisos avisos) { this.avisos = avisos; this.notas = notas; this.simulador = simulador; this.asesores = asesores; this.piloto = piloto; this.canalizador = canalizador; this.permiso = permiso; this.zernio = zernio; this.jdbc = jdbc; this.d = d; this.propiedades = propiedades; this.ficha = ficha; }
    public record Modo(@NotBlank String modo) { }
    public record Alcance(@NotBlank String alcance) { }
    public record Paro(boolean paro) { }
    public record Dice(@NotBlank @Size(max = 3000) String texto, boolean persona) { }

    @GetMapping public Map<String, Object> ver() {
        var m = new LinkedHashMap<String, Object>(); String t = permiso.telefono();
        m.put("modo", piloto.modo()); m.put("alcance", piloto.alcance()); m.put("paro", piloto.paro()); m.put("paroFijo", permiso.paroFijo()); m.put("faltan", permiso.faltan()); m.put("envia", permiso.envia()); m.put("error", piloto.error()); m.put("telefono", t == null ? null : t.substring(t.length() - 4)); m.put("conLlave", permiso.conLlave());
        m.put("consumoHoy", jdbc.queryForObject("select coalesce(sum(costo_usd), 0) from consumo where uso = 'piloto' and en >= ?", java.math.BigDecimal.class, Piloto.ts(d.reloj.hoy())));
        m.put("inventario", jdbc.queryForMap("select count(*) filter (where estado = 'ACTIVA') activas, max(actualizada_en) actualizado from propiedad where not prueba"));
        m.put("notas", Map.of("solas", notas.solas(), "permitidas", notas.permitidas())); m.put("caso", piloto.caso(false).map(this::caso).orElse(null)); m.put("ensayo", piloto.caso(true).map(this::caso).orElse(null));
        m.put("eventos", jdbc.queryForList("select tipo, detalle, en from piloto_evento where caso_id is null order by id desc limit 15")); return m;
    }
    private static final String VEN = "hasAnyRole('ADMIN','DIRECCION','ASESOR') and !principal.prueba";
    /** Dirección ve todo (null); un asesor, solo lo suyo. */
    private Asesor soy(Usuario u) { return !u.rol.equals("ASESOR") ? null : Optional.ofNullable(u.asesorId).flatMap(asesores::findById).orElseThrow(() -> new AccessDeniedException("sin asesor")); }
    /** Las conversaciones que ha visto el asistente: a quién las entregó y quién las tiene en 21Online según la última lectura. */
    @PreAuthorize(VEN) @GetMapping("/casos") public List<Map<String, Object>> casos(@AuthenticationPrincipal Usuario u) {
        Asesor yo = soy(u); return piloto.casos(null, yo).stream().map(c -> {
            var m = new LinkedHashMap<String, Object>(); m.put("id", c.id()); m.put("quien", c.perfil().get("nombre") != null ? c.perfil().get("nombre") : c.contacto()); m.put("telefono", c.telefono()); m.put("estado", c.estado()); m.put("etapa", canalizador.etapa(c)); m.put("fase", canalizador.fase(c)); m.put("motivo", c.motivo()); m.put("cita", c.cita() != null && !"CANCELADA".equals(c.cita().get("estado")));
            m.putAll(jdbc.queryForList("select texto ultimo, autor, en from piloto_mensaje where caso_id = ? and (? or autor in ('CLIENTE','BOT','PERSONA','SISTEMA') and via is distinct from 'borrador') order by en desc, id desc limit 1", c.id(), yo == null).stream().findFirst().orElse(Map.of()));
            m.putAll(asignacion(c)); m.put("nuevo", yo != null && yo.id.equals(m.remove("asesor_id")) && m.get("visto") == null); return (Map<String, Object>) m;
        }).toList();
    }
    /** Lo que decidió Salvia junto a lo que dice 21Online. «coincide» queda vacío cuando falta uno de los dos. */
    private Map<String, Object> asignacion(Piloto.Caso c) {
        var m = new HashMap<String, Object>(jdbc.queryForList("select k.asesor_id, k.quien asignado, k.visto_en visto, k.turno_en, k.avisos > 0 vencido, a.externo_id from piloto_canalizacion k left join asesor a on a.id = k.asesor_id where k.caso_id = ? and k.prueba = ?", c.id(), c.prueba()).stream().findFirst().orElse(Map.of()));
        var alla = canalizador.en21(c.telefono()); Object clave = m.remove("externo_id"); m.put("turno", m.remove("turno_en")); m.put("en21", alla.get("nombre")); m.put("paso", c.estado().equals("ENTREGADO") && m.get("asignado") != null && (clave == null || !clave.equals(alla.get("clave")))); m.put("coincide", clave == null || alla.isEmpty() ? null : clave.equals(alla.get("clave"))); return m;
    }
    @PreAuthorize(VEN) @GetMapping("/casos/{id}") public Map<String, Object> uno(@PathVariable long id, @AuthenticationPrincipal Usuario u) {
        Asesor yo = soy(u); Piloto.Caso c = piloto.casos(id, yo).stream().findFirst().orElseThrow(); if (yo != null && canalizador.visto(id, c.prueba(), yo.id)) piloto.evento(id, "VISTO", yo.nombre + " abrió el prospecto en Salvia");
        var m = caso(c); m.putAll(asignacion(c)); m.remove("asesor_id"); if (yo == null) return m;
        // Al asesor no le sirven las pruebas ni los movimientos internos.
        m.remove("eventos"); ((List<Map<String, Object>>) m.get("mensajes")).removeIf(x -> List.of("DIAGNOSTICO", "COMANDO").contains(x.get("autor")) || "borrador".equals(x.get("via"))); return m;
    }
    private Map<String, Object> caso(Piloto.Caso c) {
        var m = new LinkedHashMap<String, Object>(); m.put("id", c.id()); m.put("quien", c.perfil().get("nombre") != null ? c.perfil().get("nombre") : c.contacto()); m.put("estado", c.estado()); m.put("motivo", c.motivo()); m.put("desde", c.desde()); m.put("pensando", c.espera() != null); m.put("perfil", c.perfil()); m.put("cita", c.cita()); m.put("resumen", c.resumen()); m.put("escenario", c.escenario()); m.put("opciones", piloto.opciones(c)); m.put("etapa", canalizador.etapa(c)); m.put("fase", canalizador.fase(c)); m.put("entrega", jdbc.queryForList("select id, quien, motivo, nota, estado, detalle, comprobo, asignado_en, notificado_en, avisos, recordado_en, cardinality(relevados) relevos from piloto_canalizacion where caso_id = ? and prueba = ?", c.id(), c.prueba()).stream().findFirst().orElse(null));
        m.put("mensajes", new ArrayList<>(jdbc.queryForList("select m.id, m.autor, m.texto, m.via, m.entrega, m.en, e.tipo, e.url from piloto_mensaje m left join piloto_envio e on m.externo_id = 'envio:' || e.id where m.caso_id = ? and m.en >= ? order by m.en desc, m.id desc limit 500", c.id(), Piloto.ts(c.desde())).reversed())); if (!c.simulado()) { m.put("telefono", c.telefono()); m.put("nota", simulador.nota(c, piloto.opciones(c))); m.put("notas21", notas.de(c)); }
        m.put("porSalir", jdbc.queryForObject("select count(*) from piloto_envio where caso_id = ? and estado in ('PENDIENTE','ENVIANDO')", Long.class, c.id()));
        m.put("tiempos", jdbc.queryForMap("select extract(epoch from (select min(en) from piloto_mensaje where caso_id = ? and en >= ? and autor = 'BOT') - x.en)::int ia, extract(epoch from (select min(en) from piloto_mensaje where caso_id = ? and en >= x.en and autor = 'PERSONA') - x.en)::int persona from (select min(en) en from piloto_mensaje where caso_id = ? and en >= ? and autor = 'CLIENTE') x", c.id(), Piloto.ts(c.desde()), c.id(), c.id(), Piloto.ts(c.desde())));
        m.put("eventos", jdbc.queryForList("select tipo, detalle, en from piloto_evento where caso_id = ? and en >= ? order by id desc limit 40", c.id(), Piloto.ts(c.desde()))); return m;
    }
    /** Las cuentas de WhatsApp que alcanza la llave: sirve para elegir la correcta. No lee conversaciones. */
    @GetMapping("/cuentas") public List<Map<String, String>> cuentas() {
        if (!permiso.conLlave()) throw new IllegalArgumentException("Falta ZERNIO_API_KEY en Render"); var r = new ArrayList<Map<String, String>>();
        try { zernio.cuentas().path("data").forEach(a -> r.add(Map.of("id", a.path("id").asString(""), "perfil", a.path("profileId").asString(""), "nombre", a.path("displayName").asString(a.path("username").asString("")), "estado", a.path("status").asString("")))); } catch (Zernio.Error e) { throw new IllegalArgumentException(e.getMessage()); } return r;
    }
    @PostMapping("/modo") public void modo(@Valid @RequestBody Modo x, @AuthenticationPrincipal Usuario u) { piloto.modo(x.modo, u.nombre); d.auditar(u, "PILOTO_MODO", x.modo, ""); }
    @PostMapping("/alcance") public void alcance(@Valid @RequestBody Alcance x, @AuthenticationPrincipal Usuario u) { piloto.alcance(x.alcance, u.nombre); d.auditar(u, "PILOTO_ALCANCE", x.alcance, ""); }
    @PostMapping("/paro") public void paro(@RequestBody Paro x, @AuthenticationPrincipal Usuario u) { piloto.paro(x.paro, u.nombre); d.auditar(u, "PILOTO_PARO", x.paro ? "puesto" : "quitado", ""); }
    @PostMapping("/iniciar") public void iniciar(@RequestParam(defaultValue = "false") boolean nuevo, @AuthenticationPrincipal Usuario u) { try { if (nuevo) piloto.iniciarNuevo(u.nombre); else piloto.iniciar(false, u.nombre); } catch (Zernio.Error | IllegalStateException e) { throw new IllegalArgumentException(e.getMessage()); } d.auditar(u, "PILOTO_INICIA", "real", ""); }
    @PostMapping("/ensayo") public void ensayo(@AuthenticationPrincipal Usuario u) { piloto.iniciar(true, u.nombre); }
    @PostMapping("/ensayo/mensajes") public void dice(@Valid @RequestBody Dice x) { piloto.ensayar(x.texto.strip(), x.persona); }
    public record Comprobada(@NotBlank String estado) { }
    /** Alguien vio en 21Online que quedó asignado, o que la asesora recibió el aviso. */
    @PostMapping("/entregas/{id}/comprobar") public void comprobar(@PathVariable long id, @Valid @RequestBody Comprobada x, @AuthenticationPrincipal Usuario u) { canalizador.comprobar(id, x.estado, u.nombre); d.auditar(u, "PILOTO_ENTREGA", x.estado, String.valueOf(id)); }
    /** Deja el resumen en el historial del prospecto en 21Online. No le llega al cliente. */
    @PostMapping("/casos/{id}/nota") public Map<String, String> nota(@PathVariable long id, @AuthenticationPrincipal Usuario u) {
        Piloto.Caso c = piloto.casos(id, null).stream().findFirst().orElseThrow(); String r; try { r = notas.manda(c, piloto.opciones(c), u.nombre); } catch (com.jlprime.api.c21.Cliente21.Error e) { throw new IllegalArgumentException(e.getMessage()); }
        piloto.evento(id, "NOTA_21ONLINE", r); d.auditar(u, "PILOTO_NOTA", String.valueOf(id), ""); return Map.of("resultado", r);
    }
    public record Solas(boolean solas) { }
    @PostMapping("/notas") public void notas(@RequestBody Solas x, @AuthenticationPrincipal Usuario u) { notas.solas(x.solas); piloto.evento(null, "NOTAS", u.nombre + (x.solas ? " encendió" : " apagó") + " el envío del resumen a 21Online"); d.auditar(u, "PILOTO_NOTAS", String.valueOf(x.solas), ""); }
    /** Las fichas que recibieron los asesores por el número interno. */
    @GetMapping("/avisos") public Map<String, Object> avisos() { return avisos.ver(); }
    @PostMapping("/avisos") public void avisos(@RequestBody Solas x, @AuthenticationPrincipal Usuario u) { avisos.encender(x.solas); piloto.evento(null, "FICHAS", u.nombre + (x.solas ? " encendió" : " apagó") + " las fichas a asesores"); d.auditar(u, "PILOTO_FICHAS", String.valueOf(x.solas), ""); }
    @PostMapping("/casos/{id}/ficha") public void mandarFicha(@PathVariable long id, @AuthenticationPrincipal Usuario u) { avisos.aMano(id, u.nombre); piloto.evento(id, "FICHA", u.nombre + " mandó la ficha al WhatsApp del asesor"); d.auditar(u, "PILOTO_FICHA", String.valueOf(id), ""); }
    @PostMapping("/casos/{id}/reanudar") public void reanudar(@PathVariable long id, @AuthenticationPrincipal Usuario u) { piloto.reanudar(id, u.nombre); d.auditar(u, "PILOTO_REANUDA", String.valueOf(id), ""); }
    @PostMapping("/casos/{id}/mensajes/{mensaje}/automatico") public void automatico(@PathVariable long id, @PathVariable long mensaje, @AuthenticationPrincipal Usuario u) { piloto.automatico(id, mensaje, u.nombre); d.auditar(u, "PILOTO_AUTOMATICO", String.valueOf(id), ""); }
    @PostMapping("/casos/{id}/pausar") public void pausar(@PathVariable long id, @AuthenticationPrincipal Usuario u) { piloto.pausar(id, u.nombre); d.auditar(u, "PILOTO_PAUSA", String.valueOf(id), ""); }
    @PreAuthorize(VEN) @GetMapping("/fichas/{clave}") public ResponseEntity<byte[]> ficha(@PathVariable String clave) {
        Propiedad p = propiedades.porClave(clave).filter(x -> Recomendador.impedimento(x) == null).orElseThrow(() -> new IllegalArgumentException("Esa propiedad no se puede ofrecer"));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Content-Disposition", "inline; filename=\"" + Ficha.nombre(p) + "\"").body(ficha.pdf(p));
    }
}
