package com.jlprime.api.tv;

import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Lo que dibuja la televisión de la oficina. La cuenta de demostración no la ve: son datos reales. */
@RestController @PreAuthorize("hasAnyRole('ADMIN','DIRECCION','OFICINA') and !principal.prueba")
public class PantallaApi {
    private final Pantalla pantalla; public PantallaApi(Pantalla pantalla) { this.pantalla = pantalla; }
    @GetMapping("/api/v1/tv") public ResponseEntity<Pantalla.Vista> ver(@RequestParam(defaultValue = "") String version) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pantalla.ver(version)); }
}
