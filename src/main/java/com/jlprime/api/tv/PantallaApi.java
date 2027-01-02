package com.jlprime.api.tv;

import com.jlprime.api.Config;
import com.jlprime.api.seguridad.Seguridad;
import jakarta.servlet.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/**
 * Lo único que puede pedir una televisión. No pide sesión del CRM ni la toma en cuenta: abrir /tv con la cuenta de Dirección no vincula nada.
 * Las cookies solo viajan a /api/v1/tv, así que tampoco sirven en otra ruta.
 */
@RestController @RequestMapping("/api/v1/tv")
public class PantallaApi {
    static final String LLAVE = "jl_tv", SOLICITUD = "jl_tv_solicitud";
    private final Pantalla pantalla; private final Televisores tv; private final Config cfg; private final Piso piso; private final Ambiente ambiente; private final com.jlprime.api.reparto.Reloj reloj;
    public PantallaApi(Pantalla pantalla, Televisores tv, Config cfg, Piso piso, Ambiente ambiente, com.jlprime.api.reparto.Reloj reloj) { this.piso = piso; this.ambiente = ambiente; this.reloj = reloj; this.pantalla = pantalla; this.tv = tv; this.cfg = cfg; }

    @PostMapping("/solicitud") public ResponseEntity<Object> solicitar(HttpServletRequest q, HttpServletResponse p) {
        var n = tv.solicitar(Seguridad.cookie(q, SOLICITUD), q.getHeader(HttpHeaders.USER_AGENT)); poner(p, SOLICITUD, n.secreto(), Televisores.SOLICITUD.multipliedBy(2)); return dar(200, Map.of("codigo", n.codigo(), "segundos", n.segundos()));
    }
    @GetMapping("/solicitud") public ResponseEntity<Object> avance(HttpServletRequest q, HttpServletResponse p) {
        var a = tv.avance(Seguridad.cookie(q, SOLICITUD)); if (a.llave() != null) poner(p, LLAVE, a.llave(), Televisores.INACTIVA); return dar(200, Map.of("estado", a.estado(), "segundos", a.segundos()));
    }
    @GetMapping("/pantalla") public ResponseEntity<Object> ver(@RequestParam(defaultValue = "") String version, @RequestParam(required = false) String mide, @RequestParam(required = false) Boolean sonido, @RequestParam(required = false) Boolean completa, @RequestParam(required = false) String app, @RequestParam(required = false) String recibida, HttpServletRequest q, HttpServletResponse p) {
        var i = tv.entra(Seguridad.cookie(q, LLAVE), new Televisores.Latido(si(mide, "\\d{2,5}x\\d{2,5}"), sonido, completa, si(app, "[\\w.-]{1,20}"), recibida)).orElse(null);
        // Solo esta respuesta quiere decir «ya no está vinculada»; cualquier otra falla es de conexión.
        if (i == null) { poner(p, LLAVE, "", Duration.ZERO); return dar(401, Map.of("estado", "SIN_VINCULO")); }
        if (i.llave() != null) poner(p, LLAVE, i.llave(), Televisores.INACTIVA);
        if (i.suspendida()) return dar(200, Map.of("estado", "SUSPENDIDA"));
        var v = pantalla.ver(version); tv.mostro(i.id(), v.al()); Map<String, Object> m = new LinkedHashMap<>(); m.put("estado", "ACTIVA"); m.put("orden", i.orden()); m.put("vista", v); m.put("ahora", reloj.ahora()); poner(m, "ambiente", ambiente::hoy); poner(m, "piso", piso::ver); return dar(200, m);
    }
    /** Si la ambientación o el detalle en vivo fallan, los prospectos se siguen viendo. */
    private static void poner(Map<String, Object> m, String que, java.util.function.Supplier<?> x) { try { m.put(que, x.get()); } catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(PantallaApi.class).warn("La televisión va sin «{}»", que, e); } }
    private static String si(String t, String forma) { return t != null && t.matches(forma) ? t : null; }
    private static ResponseEntity<Object> dar(int estado, Object x) { return ResponseEntity.status(estado).cacheControl(CacheControl.noStore()).body(x); }
    private void poner(HttpServletResponse p, String nombre, String valor, Duration vida) { p.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(nombre, valor).httpOnly(true).secure(cfg.cookieSecure()).sameSite("Strict").path("/api/v1/tv").maxAge(vida).build().toString()); }
}
