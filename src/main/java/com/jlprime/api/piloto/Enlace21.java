package com.jlprime.api.piloto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * El robot vive en otro servidor sin puertos abiertos: él pregunta aquí si hay trabajo y aquí deja la respuesta.
 * Nada se guarda: si Salvia o el robot se reinician, quien pidió recibe que no se sabe y vuelve a comprobar en 21Online antes de repetir.
 */
@RestController
@RequestMapping("/api/webhooks/robot")
public class Enlace21 {
    private static final Duration ESCUCHA = Duration.ofSeconds(25), VIVO = Duration.ofSeconds(70);
    public record Trabajo(String id, String ruta, String cuerpo) { }
    public record Respuesta(String id, int codigo, String cuerpo) { }
    private final String secreto; private final BlockingQueue<Trabajo> cola = new LinkedBlockingQueue<>(50); private final Map<String, CompletableFuture<Respuesta>> esperan = new ConcurrentHashMap<>(); private volatile Instant visto; private volatile String quien; private final com.jlprime.api.asignacion.Control control;
    public Enlace21(@Value("${jlprime.robot.secreto:}") String secreto, com.jlprime.api.asignacion.Control control) { this.secreto = secreto.strip(); this.control = control; }

    public boolean configurado() { return secreto.length() >= 32; }
    public Instant visto() { return visto; }
    public boolean conectado() { return visto != null && visto.isAfter(Instant.now().minus(VIVO)); }
    private boolean pasa(String h) { return configurado() && h != null && MessageDigest.isEqual(("Bearer " + secreto).getBytes(StandardCharsets.UTF_8), h.getBytes(StandardCharsets.UTF_8)); }

    /** Un solo robot a la vez: otro servidor no recibe trabajo hasta que el anterior deje de preguntar. */
    private synchronized boolean toma(String robot) { if (conectado() && !robot.equals(quien)) return false; quien = robot; visto = Instant.now(); return true; }

    @PostMapping("/trabajo") public ResponseEntity<Trabajo> trabajo(@RequestHeader(value = "Authorization", required = false) String h, @RequestHeader(value = "X-Robot", defaultValue = "") String robot) throws InterruptedException {
        if (!pasa(h)) return ResponseEntity.status(401).build(); if (!toma(robot)) return ResponseEntity.status(409).build(); Trabajo t = cola.poll(ESCUCHA.toSeconds(), TimeUnit.SECONDS); visto = Instant.now();
        String paro = control.detenido() ? "si" : "no"; return t == null ? ResponseEntity.noContent().header("X-Robot-Paro", paro).build() : ResponseEntity.ok().header("X-Robot-Paro", paro).body(t);
    }
    @PostMapping("/respuesta") public ResponseEntity<Void> respuesta(@RequestHeader(value = "Authorization", required = false) String h, @RequestBody Respuesta r) {
        if (!pasa(h)) return ResponseEntity.status(401).build(); var f = r.id == null ? null : esperan.remove(r.id); if (f != null) f.complete(r); return f == null ? ResponseEntity.notFound().build() : ResponseEntity.noContent().build();
    }
    /** Lo que el robot no alcanzó a tomar se retira y consta que no se hizo; lo que sí tomó y no contestó queda en duda. */
    Respuesta manda(String ruta, String cuerpo, Duration plazo) {
        if (!conectado()) throw new Destino21.Error("El robot no está conectado", true, true);
        var t = new Trabajo(UUID.randomUUID().toString(), ruta, cuerpo); var f = new CompletableFuture<Respuesta>(); esperan.put(t.id, f);
        try { if (!cola.offer(t)) throw new Destino21.Error("El robot tiene demasiado pendiente", true, true); return f.get(plazo.toMillis(), TimeUnit.MILLISECONDS); }
        catch (TimeoutException e) { boolean nada = cola.remove(t); throw new Destino21.Error("El robot no contestó a tiempo", true, nada); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Destino21.Error("Se interrumpió", true, cola.remove(t)); }
        catch (ExecutionException e) { throw new IllegalStateException(e); } finally { esperan.remove(t.id); }
    }
}
