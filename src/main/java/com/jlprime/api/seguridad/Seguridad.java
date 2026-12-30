package com.jlprime.api.seguridad;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
public class Seguridad {
    public static final String SESION = "jl_sesion", REFRESCO = "jl_refresco";

    static SecretKey llave(Config c) {
        if (c.jwtSecret() == null || c.jwtSecret().length() < 32) throw new IllegalStateException("JLPRIME_JWT_SECRET debe tener al menos 32 caracteres");
        return new SecretKeySpec(c.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
    @Bean JwtEncoder jwtEncoder(Config c) { return new NimbusJwtEncoder(new ImmutableSecret<>(llave(c))); }
    @Bean JwtDecoder jwtDecoder(Config c) {
        var d = NimbusJwtDecoder.withSecretKey(llave(c)).macAlgorithm(MacAlgorithm.HS256).build();
        d.setJwtValidator(JwtValidators.createDefaultWithIssuer("jlprime"));
        return d;
    }
    @Bean PasswordEncoder claves() { return new BCryptPasswordEncoder(12); }

    @Bean SecurityFilterChain filtros(HttpSecurity http, JwtDecoder jwt, Repos.Usuarios usuarios, Repos.Sesiones sesiones, Reloj reloj, Config cfg) throws Exception {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.asList(cfg.allowedOrigins())); cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE")); cors.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN"));
        if (cors.getAllowedOrigins().contains("*")) throw new IllegalStateException("JLPRIME_ALLOWED_ORIGINS no admite comodines");
        UrlBasedCorsConfigurationSource origenes = new UrlBasedCorsConfigurationSource(); origenes.registerCorsConfiguration("/api/**", cors);
        return http
            .cors(c -> c.configurationSource(origenes))
            .csrf(c -> c.spa().ignoringRequestMatchers("/api/webhooks/**", "/api/v1/webhooks/**"))      // el webhook se protege con la firma de Meta
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health/**", "/api/webhooks/**", "/api/v1/webhooks/**", "/api/v1/auth/**", "/api/v1/seleccion/**", "/api/v1/tv/**", "/ws", "/error").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/propiedades", "/api/v1/propiedades/**").authenticated()
                .requestMatchers("/api/**").access(AuthorizationManagers.allOf(AuthenticatedAuthorizationManager.authenticated(), AuthorizationManagers.not(AuthorityAuthorizationManager.hasRole("MARKETING"))))      // Marketing: lo de arriba y nada más
                .anyRequest().denyAll())
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .addFilterBefore(new Filtro(jwt, usuarios, sesiones, reloj, cfg.oficinaFicticia()), UsernamePasswordAuthenticationFilter.class)
            .build();
    }

    public static String cookie(HttpServletRequest r, String nombre) {
        if (r.getCookies() != null) for (Cookie c : r.getCookies()) if (c.getName().equals(nombre)) return c.getValue();
        return null;
    }
    static class Filtro extends OncePerRequestFilter {
        private final JwtDecoder jwt; private final Repos.Usuarios usuarios; private final Repos.Sesiones sesiones; private final Reloj reloj; private final boolean demo;
        /** Lo único que la demostración puede escribir; cada ruta comprueba además que el cliente sea ficticio. */
        private static final java.util.regex.Pattern DEMO = java.util.regex.Pattern.compile("/api/v1/(auth/.*|leads/\\d+(/.*)?|pruebas(/.*)?|citas(/.*)?|alertas/\\d+/resolver|inteligencia/consultas|en-vivo/pase)");
        Filtro(JwtDecoder jwt, Repos.Usuarios usuarios, Repos.Sesiones sesiones, Reloj reloj, boolean demo) { this.demo = demo; this.jwt = jwt; this.usuarios = usuarios; this.sesiones = sesiones; this.reloj = reloj; }
        @Override protected void doFilterInternal(HttpServletRequest q, HttpServletResponse p, FilterChain f) throws ServletException, IOException {
            String c = cookie(q, SESION);
            if (c != null) try {
                Jwt t = jwt.decode(c);
                Usuario u = usuarios.findById(Long.valueOf(t.getSubject())).orElse(null);
                Sesion s = sesiones.findById(UUID.fromString(t.getId())).orElse(null);
                if (u != null && u.activo && (demo || !u.prueba) && s != null && !s.revocada && s.usuarioId.equals(u.id) && s.venceEn.isAfter(reloj.ahora())) {
                    if (u.prueba && !q.getMethod().equals("GET") && !DEMO.matcher(q.getRequestURI()).matches()) {
                        p.setStatus(403); p.setContentType("application/json;charset=UTF-8"); p.getWriter().write("{\"error\":\"En la demostración esto es solo de lectura\"}"); return;
                    }
                    // Con clave temporal solo se puede cambiar la clave.
                    var permisos = u.debeCambiar ? List.<SimpleGrantedAuthority>of() : List.of(new SimpleGrantedAuthority("ROLE_" + u.rol));
                    if (u.debeCambiar && !q.getRequestURI().startsWith("/api/v1/auth/")) { p.sendError(403); return; }
                    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(u, null, permisos));
                }
            } catch (JwtException | IllegalArgumentException e) { /* cookie vencida o ajena: sigue como anónimo */ }
            f.doFilter(q, p);
        }
    }
}
