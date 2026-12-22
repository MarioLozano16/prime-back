package com.jlprime.api.web;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Datos;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.*;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/** Aviso en vivo: solo dice «cambió algo»; los datos se piden por la API con los permisos de cada quien. */
@Configuration
@EnableWebSocket
@RestController
public class EnVivo extends TextWebSocketHandler implements WebSocketConfigurer, HandshakeInterceptor {
    private final Set<WebSocketSession> abiertas = ConcurrentHashMap.newKeySet();
    private final Map<String, Instant> pases = new ConcurrentHashMap<>();
    private final Config cfg;
    public EnVivo(Config cfg) { this.cfg = cfg; }

    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry r) { r.addHandler(this, "/ws").addInterceptors(this).setAllowedOrigins(cfg.allowedOrigins()); }
    /** Pase de un solo uso y 30 segundos: en la dirección nunca viaja un token permanente. */
    @PostMapping("/api/v1/en-vivo/pase") public Map<String, String> pase(@AuthenticationPrincipal Usuario u) {
        pases.values().removeIf(t -> t.isBefore(Instant.now()));
        String p = UUID.randomUUID().toString(); pases.put(p, Instant.now().plusSeconds(30));
        return Map.of("pase", p);
    }
    @Override public boolean beforeHandshake(ServerHttpRequest q, ServerHttpResponse p, WebSocketHandler h, Map<String, Object> a) {
        String pase = UriComponentsBuilder.fromUri(q.getURI()).build().getQueryParams().getFirst("pase");
        Instant t = pase == null ? null : pases.remove(pase);
        return t != null && t.isAfter(Instant.now());
    }
    @Override public void afterHandshake(ServerHttpRequest q, ServerHttpResponse p, WebSocketHandler h, Exception e) { }
    @Override public void afterConnectionEstablished(WebSocketSession s) { abiertas.add(new ConcurrentWebSocketSessionDecorator(s, 5000, 8192)); }
    @Override public void afterConnectionClosed(WebSocketSession s, CloseStatus c) { abiertas.removeIf(x -> x.getId().equals(s.getId())); }
    private void todos(String m) {
        for (WebSocketSession s : abiertas) try { s.sendMessage(new TextMessage(m)); } catch (IOException | RuntimeException e) { abiertas.remove(s); }
    }
    @TransactionalEventListener public void cambio(Datos.Cambio c) { todos("cambio"); }
    @Scheduled(fixedDelay = 25_000) public void latido() { todos("latido"); }
}
