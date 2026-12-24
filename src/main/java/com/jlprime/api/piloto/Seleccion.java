package com.jlprime.api.piloto;

import com.jlprime.api.Config;
import com.jlprime.api.c21.Cloudinary;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** Las opciones de una ronda, en una página sin cuenta. La llave del enlace es el único permiso: solo muestra lo público y solo guarda lo que el cliente marque; lo aplica el piloto. */
@RestController @RequestMapping("/api/v1/seleccion")
public class Seleccion {
    static final Duration VIGENCIA = Duration.ofDays(15); private static final int ENVIOS = 10; private static final SecureRandom AZAR = new SecureRandom();
    private final JdbcTemplate jdbc; private final Repos.Propiedades propiedades; private final Cloudinary fotos; private final Ficha ficha; private final Reloj reloj; private final Permiso permiso; private final String sitio; private final ObjectMapper json = new ObjectMapper();
    public Seleccion(JdbcTemplate jdbc, Repos.Propiedades propiedades, Cloudinary fotos, Ficha ficha, Reloj reloj, Permiso permiso, Config cfg) { this.jdbc = jdbc; this.propiedades = propiedades; this.fotos = fotos; this.ficha = ficha; this.reloj = reloj; this.permiso = permiso; this.sitio = cfg.frontendUrl().replaceAll("/+$", ""); }
    public record Respuesta(@Size(max = 3) List<Integer> favoritas, @Size(max = 3) List<Integer> descartadas, Boolean ninguna, @Size(max = 500) String comentario) { boolean nada() { return Boolean.TRUE.equals(ninguna); } }
    private record Fila(long id, long caso, int prueba, int ronda, String respuesta, int envios, boolean abierta) { }
    private record Opcion(int numero, String estado, Propiedad p) { }

    /** Prepara la página de la ronda y devuelve su enlace. */
    String crear(Piloto.Caso c, int ronda) {
        byte[] b = new byte[24]; AZAR.nextBytes(b); String llave = Base64.getUrlEncoder().withoutPadding().encodeToString(b); Instant ya = reloj.ahora();
        jdbc.update("insert into piloto_seleccion(caso_id, prueba, ronda, llave, vence_en, creado_en) values (?,?,?,?,?,?)", c.id(), c.prueba(), ronda, llave, Piloto.ts(ya.plus(VIGENCIA)), Piloto.ts(ya)); return sitio + "/seleccion/" + llave;
    }
    /** El mensaje que la presenta. Lo arma el sistema con la ficha: la cantidad y los precios siempre coinciden con la página. */
    static String mensaje(String presenta, List<Propiedad> ps, List<Integer> numeros, String liga) {
        var b = new StringBuilder(presenta.strip()); String cuantas = switch (ps.size()) { case 1 -> "la propiedad"; case 2 -> "las dos propiedades"; default -> "las tres propiedades"; };
        for (int i = 0; i < ps.size(); i++) b.append("\n\n*").append(numeros.get(i)).append(". ").append(Recomendador.lugar(ps.get(i))).append("*\n").append(Recomendador.precio(ps.get(i)));
        return b.append("\n\nPuede consultar las fotografías y la ficha de cada propiedad sin necesidad de registrarse.\n\n*Ver ").append(cuantas).append("* ↗\n").append(liga).append("\n\nSeleccione las que más le interesen o marque «Ninguna me convenció».\n\nTambién puede responder directamente por aquí con los números de sus favoritas.").toString();
    }

    private Fila fila(String llave) {
        if (!llave.matches("[A-Za-z0-9_-]{32}")) throw new NoSuchElementException();
        return jdbc.query("select s.*, c.prueba = s.prueba and c.estado <> 'BAJA' abierta from piloto_seleccion s join piloto_caso c on c.id = s.caso_id where s.llave = ? and s.vence_en > ? and (c.simulado or c.telefono = ?)", (r, i) -> new Fila(r.getLong("id"), r.getLong("caso_id"), r.getInt("prueba"), r.getInt("ronda"), r.getString("respuesta"), r.getInt("envios"), r.getBoolean("abierta")), llave, Piloto.ts(reloj.ahora()), permiso.telefono()).stream().findFirst().orElseThrow();
    }
    private List<Opcion> opciones(Fila f) { return jdbc.query("select numero, estado, propiedad_id from piloto_opcion where caso_id = ? and prueba = ? and ronda = ? order by numero", (r, i) -> new Opcion(r.getInt(1), r.getString(2), propiedades.findById(r.getLong(3)).orElseThrow()), f.caso, f.prueba, f.ronda); }

    @GetMapping("/{llave}") public ResponseEntity<Map<String, Object>> ver(@PathVariable String llave) {
        Fila f = fila(llave); var m = new LinkedHashMap<String, Object>(); Respuesta r = f.respuesta == null ? null : json.readValue(f.respuesta, Respuesta.class);
        m.put("ronda", f.ronda); m.put("abierta", f.abierta && f.envios < ENVIOS); m.put("respondida", r != null); m.put("comentario", r == null ? null : r.comentario);
        m.put("propiedades", opciones(f).stream().map(o -> {
            var x = new LinkedHashMap<String, Object>(); Propiedad p = o.p; boolean hay = Recomendador.impedimento(p) == null; x.put("numero", o.numero); x.put("titulo", Recomendador.nombre(p)); x.put("disponible", hay); if (!hay) return x;
            x.put("precio", Recomendador.precio(p)); x.put("medidas", Recomendador.medidas(p)); x.put("destaca", Recomendador.destaca(p, List.of())); x.put("considerar", Recomendador.considerar(p)); x.put("clave", Recomendador.clave(p)); x.put("fotos", fotos.paraEnviar(p.id, 40));
            x.put("marca", r == null ? o.estado.equals("MOSTRADA") ? null : o.estado : r.nada() || lista(r.descartadas).contains(o.numero) ? "DESCARTADA" : lista(r.favoritas).contains(o.numero) ? "FAVORITA" : null); return x;
        }).toList());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(m);
    }
    /** Solo se anota. Quien la aplica es el piloto, en su hilo y con todos sus candados. */
    @PostMapping("/{llave}") public void responder(@PathVariable String llave, @Valid @RequestBody Respuesta x) {
        Fila f = fila(llave); if (!f.abierta || f.envios >= ENVIOS) throw new IllegalStateException("Esta selección ya se cerró. Puede seguir por WhatsApp");
        Set<Integer> si = new TreeSet<>(lista(x.favoritas)), no = new TreeSet<>(lista(x.descartadas)); List<Opcion> os = opciones(f); List<Integer> hay = os.stream().map(Opcion::numero).toList();
        if (Stream.concat(si.stream(), no.stream()).anyMatch(n -> !hay.contains(n)) || si.stream().anyMatch(no::contains) || x.nada() && !si.isEmpty()) throw new IllegalArgumentException("La selección no coincide con las propiedades: recargue la página");
        if (si.isEmpty() && no.isEmpty() && !x.nada()) throw new IllegalArgumentException("Marque al menos una propiedad o «Ninguna me convenció»");
        if (os.stream().anyMatch(o -> si.contains(o.numero) && Recomendador.impedimento(o.p) != null)) throw new IllegalStateException("Una de las propiedades ya no está disponible: recargue la página");
        String c = x.comentario == null || x.comentario.isBlank() ? null : x.comentario.strip();
        if (jdbc.update("update piloto_seleccion set respuesta = ?::jsonb, envios = envios + 1, respondida_en = ?, aplicada_en = null where id = ? and envios = ?", json.writeValueAsString(new Respuesta(List.copyOf(si), x.nada() ? hay : List.copyOf(no), x.nada(), c)), Piloto.ts(reloj.ahora()), f.id, f.envios) == 0) throw new IllegalStateException("Ya se había enviado: recargue la página");
    }
    /** De una en una: hacer la hoja ocupa memoria. */
    @GetMapping("/{llave}/fichas/{numero}") public ResponseEntity<byte[]> hoja(@PathVariable String llave, @PathVariable int numero) {
        Propiedad p = opciones(fila(llave)).stream().filter(o -> o.numero == numero && Recomendador.impedimento(o.p) == null).findFirst().orElseThrow().p; byte[] b; synchronized (this) { b = ficha.pdf(p); }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Content-Disposition", "attachment; filename=\"" + Ficha.nombre(p) + "\"").cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePrivate()).body(b);
    }
    static List<Integer> lista(List<Integer> x) { return x == null ? List.of() : x.stream().filter(Objects::nonNull).toList(); }

    /** Lo que marcó y falta aplicar, en palabras del cliente. */
    record Pendiente(long id, int ronda, Respuesta r, int envio) {
        String texto() {
            var b = new StringBuilder("Desde la página de selección. "); if (r.nada()) b.append("Ninguna me convenció."); else { if (!r.favoritas.isEmpty()) b.append("Me interesan: ").append(numeros(r.favoritas)).append(". "); if (!r.descartadas.isEmpty()) b.append("Descarto: ").append(numeros(r.descartadas)).append("."); }
            if (r.comentario != null) b.append(" Comentario: ").append(r.comentario); return b.toString().strip();
        }
        private static String numeros(List<Integer> x) { return String.join(", ", x.stream().map(String::valueOf).toList()); }
    }
    List<Pendiente> pendientes(Piloto.Caso c) { return jdbc.query("select id, ronda, respuesta, envios from piloto_seleccion where caso_id = ? and prueba = ? and respondida_en is not null and aplicada_en is null order by ronda", (r, i) -> new Pendiente(r.getLong(1), r.getInt(2), json.readValue(r.getString(3), Respuesta.class), r.getInt(4)), c.id(), c.prueba()); }
    /** Si volvió a contestar mientras tanto, esa respuesta queda para la siguiente vuelta. */
    boolean aplicada(Pendiente p) { return jdbc.update("update piloto_seleccion set aplicada_en = ? where id = ? and envios = ? and aplicada_en is null", Piloto.ts(reloj.ahora()), p.id, p.envio) > 0; }
}
