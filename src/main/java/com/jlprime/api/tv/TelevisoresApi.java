package com.jlprime.api.tv;

import com.jlprime.api.modelo.Usuario;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Gestión de televisiones, solo para Dirección y Administración. La demostración no puede vincular nada a datos reales. */
@RestController @RequestMapping("/api/v1/televisiones") @PreAuthorize("hasAnyRole('ADMIN','DIRECCION') and !principal.prueba")
public class TelevisoresApi {
    private final Televisores tv; private final Pantalla pantalla; private final Ambiente ambiente; public TelevisoresApi(Televisores tv, Pantalla pantalla, Ambiente ambiente) { this.ambiente = ambiente; this.tv = tv; this.pantalla = pantalla; }
    public record Codigo(@NotBlank @Size(max = 20) String codigo) { }
    public record Autoriza(@NotBlank @Size(max = 20) String codigo, @NotBlank @Size(max = 60) String nombre, @Size(max = 80) String ubicacion) { }
    public record Ficha(@NotBlank @Size(max = 60) String nombre, @Size(max = 80) String ubicacion) { }

    public record Cambio(@Min(0) int version, @NotNull @Valid Ambiente.Ajustes ajustes) { }

    @GetMapping("/ambiente") public Map<String, Object> ambiente() { return ambiente.ver(); }
    @GetMapping("/ambiente/{anio}") public List<Ambiente.Dia> calendario(@PathVariable int anio) { if (anio < 2026 || anio > 2099) throw new IllegalArgumentException("Elijan un año entre 2026 y 2099"); return ambiente.anio(anio); }
    @PutMapping("/ambiente") public Map<String, Object> ambientar(@Valid @RequestBody Cambio x, @AuthenticationPrincipal Usuario u) { return ambiente.guardar(u, x.version, x.ajustes); }
    @GetMapping public Map<String, Object> todas() { return Map.of("alDia", pantalla.enVivo(), "televisiones", tv.todas()); }
    @PostMapping("/solicitud") public Map<String, Object> buscar(@Valid @RequestBody Codigo x, @AuthenticationPrincipal Usuario u) { return tv.buscar(u, x.codigo); }
    @PostMapping("/autorizar") public Map<String, Object> autorizar(@Valid @RequestBody Autoriza x, @AuthenticationPrincipal Usuario u) { return Map.of("id", tv.autorizar(u, x.codigo, x.nombre, x.ubicacion)); }
    @PostMapping("/rechazar") public void rechazar(@Valid @RequestBody Codigo x, @AuthenticationPrincipal Usuario u) { tv.rechazar(u, x.codigo); }
    @PutMapping("/{id}") public void cambiar(@PathVariable UUID id, @Valid @RequestBody Ficha x, @AuthenticationPrincipal Usuario u) { tv.cambiar(u, id, x.nombre, x.ubicacion); }
    @PostMapping("/{id}/{accion:suspender|reactivar|desvincular|actualizar|recargar}") public void hacer(@PathVariable UUID id, @PathVariable String accion, @AuthenticationPrincipal Usuario u) { tv.hacer(u, id, accion); }
    @GetMapping("/{id}/historial") public List<Map<String, Object>> historial(@PathVariable UUID id) { return tv.historial(id); }
}
