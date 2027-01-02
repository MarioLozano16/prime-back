package com.jlprime.api.seguridad;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@Transactional
public class Acceso {
    private static final Duration CORTA = Duration.ofMinutes(10), LARGA = Duration.ofDays(14);
    private static final SecureRandom AZAR = new SecureRandom();
    private final Repos.Usuarios usuarios; private final Repos.Sesiones sesiones; private final PasswordEncoder claves; private final JwtEncoder jwt;
    private final Config cfg; private final Datos d; private final String falsa; private final Ficticios ficticios;
    public Acceso(Repos.Usuarios usuarios, Repos.Sesiones sesiones, PasswordEncoder claves, JwtEncoder jwt, Config cfg, Datos d, Ficticios ficticios) {
        this.ficticios = ficticios;
        this.usuarios = usuarios; this.sesiones = sesiones; this.claves = claves; this.jwt = jwt; this.cfg = cfg; this.d = d; this.falsa = claves.encode("x");
    }
    public record Entrar(@NotBlank @Size(max = 200) String correo, @NotBlank @Size(max = 72) String clave) { }
    public record Primero(@NotBlank String codigo, @NotBlank @Email String correo, @NotBlank @Size(max = 120) String nombre, @Size(min = 12, max = 72) String clave) { }
    public record Cambio(@NotBlank String actual, @Size(min = 12, max = 72) String nueva) { }
    public record Yo(Long id, String nombre, String correo, String rol, Long asesorId, boolean debeCambiar, boolean demo) {
        static Yo de(Usuario u) { return new Yo(u.id, u.nombre, u.correo, u.rol, u.asesorId, u.debeCambiar, u.prueba); }
    }

    /** Entrega la cookie XSRF y dice si falta crear al primer administrador. */
    @GetMapping("/inicio") public Map<String, Object> inicio(CsrfToken t) {
        t.getToken();
        return Map.of("primerAdmin", usuarios.countByPruebaFalse() == 0 && !cfg.bootstrapToken().isBlank(), "demo", cfg.oficinaFicticia());
    }
    @GetMapping("/yo") public ResponseEntity<Yo> yo(@AuthenticationPrincipal Usuario u) { return u == null ? ResponseEntity.status(401).build() : ResponseEntity.ok(Yo.de(u)); }

    private static final java.util.concurrent.Semaphore TURNOS = new java.util.concurrent.Semaphore(2);
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED) @PostMapping("/entrar") public ResponseEntity<Object> entrar(@Valid @RequestBody Entrar x, HttpServletResponse p) {
        // Revisar una contraseña es caro a propósito: se hace sin ocupar la base y de dos en dos, para que una ráfaga de intentos no detenga a los demás.
        Usuario u = usuarios.findByCorreo(x.correo.strip().toLowerCase()).orElse(null); boolean coincide;
        try { if (!TURNOS.tryAcquire(3, java.util.concurrent.TimeUnit.SECONDS)) return ResponseEntity.status(429).body(Map.of("error", "Hay demasiados intentos de entrada. Espera un momento y vuelve a intentar.")); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return ResponseEntity.status(503).build(); }
        try { coincide = claves.matches(x.clave, u == null ? falsa : u.clave); } finally { TURNOS.release(); }
        Instant ahora = d.reloj.ahora();
        boolean bloqueado = u != null && u.bloqueadoHasta != null && u.bloqueadoHasta.isAfter(ahora);
        boolean ok = coincide && u != null && u.activo && !bloqueado && (u.prueba || usuarios.entro(u.id, u.clave, ahora) == 1);       // si mientras tanto lo dieron de baja o cambió su contraseña, no entra
        if (!ok) {
            // Solo se tocan estas dos columnas: guardar todo el usuario podía deshacer una baja hecha en ese instante.
            if (u != null && !bloqueado && usuarios.fallo(u.id, ahora) == 1 && usuarios.bloquea(u.id, ahora.plusSeconds(900)) == 1) d.auditar(u, "ACCESO_BLOQUEADO", "usuario", "6 intentos fallidos");
            return ResponseEntity.status(401).body(Map.of("error", "Correo o contraseña incorrectos. Tras 6 intentos se bloquea 15 minutos."));
        }
        if (u.prueba) return ResponseEntity.status(401).build();
        nueva(u, p);
        return ResponseEntity.ok(Yo.de(u));
    }
    public record Demo(@NotNull @Pattern(regexp = "ADMIN|DIRECCION|OFICINA|ASESOR|CONSULTA|MARKETING") String rol) { }
    /** Entrada sin contraseña y cambio de rol. Solo abre la oficina ficticia (ver Seguridad.Filtro). */
    @PostMapping("/demo") public ResponseEntity<Object> demo(@Valid @RequestBody Demo x, HttpServletResponse p) {
        if (!cfg.oficinaFicticia()) return ResponseEntity.status(403).body(Map.of("error", "La demostración está apagada"));
        Usuario u = ficticios.usuario(x.rol);
        nueva(u, p);
        return ResponseEntity.ok(Yo.de(u));
    }
    /** Solo una vez: exige el código temporal y que no exista ningún usuario. */
    @PostMapping("/primer-admin") public ResponseEntity<Object> primero(@Valid @RequestBody Primero x, HttpServletResponse p) {
        d.cerrojo();
        boolean codigo = !cfg.bootstrapToken().isBlank() && MessageDigest.isEqual(x.codigo.getBytes(StandardCharsets.UTF_8), cfg.bootstrapToken().getBytes(StandardCharsets.UTF_8));
        if (!codigo || usuarios.countByPruebaFalse() > 0) return ResponseEntity.status(403).body(Map.of("error", "El código no es válido o ya se usó"));
        Usuario u = new Usuario();
        u.correo = x.correo.strip().toLowerCase(); u.nombre = x.nombre.strip(); u.rol = "ADMIN"; u.clave = claves.encode(x.clave);
        usuarios.saveAndFlush(u);
        d.auditar(u, "PRIMER_ADMIN", "usuario", "");
        nueva(u, p);
        return ResponseEntity.ok(Yo.de(u));
    }
    @PostMapping("/refrescar") public ResponseEntity<Void> refrescar(HttpServletRequest q, HttpServletResponse p) {
        String viejo = Seguridad.cookie(q, Seguridad.REFRESCO);
        Sesion s = viejo == null ? null : sesiones.findByHuella(huella(viejo)).orElse(null);
        if (s == null) { borrar(p); return ResponseEntity.status(401).build(); }
        Usuario u = usuarios.findById(s.usuarioId).orElseThrow();
        if (s.revocada && u.prueba) { borrar(p); return ResponseEntity.status(401).build(); }   // la demostración la comparten varias personas
        if (s.revocada) {                                        // alguien usó un refresco ya cambiado: se cierran todas
            sesiones.revocarDe(u.id); borrar(p); d.auditar(u, "SESION_REUSADA", "usuario", "Se cerraron todas las sesiones");
            return ResponseEntity.status(401).build();
        }
        if (s.venceEn.isBefore(d.reloj.ahora()) || !u.activo) { borrar(p); return ResponseEntity.status(401).build(); }
        if (sesiones.gasta(s.id) == 0) { borrar(p); return ResponseEntity.status(401).build(); }       // dos a la vez con el mismo: solo uno
        nueva(u, p);
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/salir") public ResponseEntity<Void> salir(HttpServletRequest q, HttpServletResponse p) {
        String c = Seguridad.cookie(q, Seguridad.REFRESCO);
        if (c != null) sesiones.findByHuella(huella(c)).ifPresent(s -> s.revocada = true);
        borrar(p);
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/clave") public ResponseEntity<Object> clave(@AuthenticationPrincipal Usuario yo, @Valid @RequestBody Cambio x, HttpServletResponse p) {
        if (yo == null) return ResponseEntity.status(401).build();
        if (yo.prueba) return ResponseEntity.status(403).body(Map.of("error", "La demostración no tiene contraseña"));
        Usuario u = usuarios.findById(yo.id).orElseThrow();
        if (!claves.matches(x.actual, u.clave)) return ResponseEntity.badRequest().body(Map.of("error", "La contraseña actual no es correcta"));
        if (x.actual.equals(x.nueva)) return ResponseEntity.badRequest().body(Map.of("error", "La contraseña nueva debe ser distinta"));
        u.clave = claves.encode(x.nueva); u.debeCambiar = false;
        usuarios.flush();
        sesiones.revocarDe(u.id);
        d.auditar(u, "CAMBIO_CLAVE", "usuario", "");
        nueva(u, p);
        return ResponseEntity.ok(Yo.de(u));
    }

    private void nueva(Usuario u, HttpServletResponse p) {
        byte[] b = new byte[32]; AZAR.nextBytes(b);
        String refresco = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        Instant ahora = d.reloj.ahora();
        Sesion s = new Sesion();
        s.id = UUID.randomUUID(); s.usuarioId = u.id; s.huella = huella(refresco); s.venceEn = ahora.plus(LARGA);
        sesiones.save(s);
        String t = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), JwtClaimsSet.builder().issuer("jlprime").subject(u.id.toString()).id(s.id.toString()).issuedAt(ahora).expiresAt(ahora.plus(CORTA)).build())).getTokenValue();
        poner(p, Seguridad.SESION, t, "/", CORTA); poner(p, Seguridad.REFRESCO, refresco, "/api/v1/auth", LARGA);
    }
    private void borrar(HttpServletResponse p) { poner(p, Seguridad.SESION, "", "/", Duration.ZERO); poner(p, Seguridad.REFRESCO, "", "/api/v1/auth", Duration.ZERO); }
    private void poner(HttpServletResponse p, String nombre, String valor, String ruta, Duration vida) {
        p.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(nombre, valor).httpOnly(true).secure(cfg.cookieSecure()).sameSite("Lax").path(ruta).maxAge(vida).build().toString());
    }
    public static String huella(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
