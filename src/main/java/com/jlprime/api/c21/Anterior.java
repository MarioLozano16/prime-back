package com.jlprime.api.c21;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Reloj;
import java.time.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * API oficial de la plataforma anterior de 21Online (/api/docs). De ahí salen descripción y fotos, solo de propiedades activas que ya tenemos.
 * Precio y estado NO: esa plataforma tiene en promoción muchas que la nueva ya canceló.
 */
@Component
public class Anterior {
    private static final Logger LOG = LoggerFactory.getLogger(Anterior.class); private static final int LOTE = 20; private static final Duration CADA = Duration.ofHours(6);
    private final Config.C21 cfg; private final Cliente21 cliente; private final Repos.Propiedades propiedades; private final Cloudinary fotos; private final Importador importador; private final TransactionTemplate tx; private final Reloj reloj;
    private final Set<Long> vistas = new HashSet<>(); private Instant limpia = Instant.EPOCH, hasta = Instant.EPOCH;
    public Anterior(Config cfg, Cliente21 cliente, Repos.Propiedades propiedades, Cloudinary fotos, Importador importador, TransactionTemplate tx, Reloj reloj) {
        this.cfg = cfg.c21(); this.cliente = cliente; this.propiedades = propiedades; this.fotos = fotos; this.importador = importador; this.tx = tx; this.reloj = reloj;
    }
    public void vuelta() { if (cfg.faltan().isEmpty() && !reloj.ahora().isBefore(hasta)) completar(cliente); }
    public void completar(Cliente21 api) {
        Instant inicio = reloj.ahora(); if (inicio.isAfter(limpia.plus(CADA))) { vistas.clear(); limpia = inicio; }
        List<Propiedad> ps = propiedades.findAll().stream().filter(p -> !p.prueba && p.estado.equals("ACTIVA") && p.clave.matches("\\d{4,9}--\\d+") && !vistas.contains(p.id)).toList(); if (ps.isEmpty()) return;
        int halladas = 0, conFotos = 0; Set<String> raras = new TreeSet<>();
        try {
            for (int i = 0; i < ps.size(); i += LOTE) {
                Map<String, Propiedad> lote = new HashMap<>(); Map<String, String> q = new LinkedHashMap<>();
                for (Propiedad p : ps.subList(i, Math.min(ps.size(), i + LOTE))) { q.put("id[" + lote.size() + "]", p.clave.replaceAll("--.*", "")); lote.put(p.clave, p); }
                JsonNode r = api.leer("/api/propiedades", q);
                for (JsonNode x : r.isArray() ? r : r.path("hydra:member")) {
                    Propiedad p = lote.get(x.path("clave").asString("")); if (p == null) continue;       // solo las que se pidieron
                    halladas++; if (guardar(p.id, x, raras)) conFotos++;
                }
                lote.values().forEach(p -> vistas.add(p.id));
            }
            String m = ps.size() + " consultadas, " + halladas + " encontradas, " + conFotos + " con fotos"; LOG.info("21Online, fotos y descripción: {}{}", m, raras.isEmpty() ? "" : ". Rutas de foto sin dirección completa: " + raras); importador.anotar("FOTOS", inicio, true, m);
        } catch (RuntimeException e) {
            hasta = reloj.ahora().plus(Duration.ofMinutes(30)); String m = e instanceof Cliente21.Error ? e.getMessage() : e.getClass().getSimpleName(); LOG.error("21Online, fotos y descripción: {}", m); importador.anotar("FOTOS", inicio, false, m);
        }
    }
    private boolean guardar(Long id, JsonNode x, Set<String> raras) {
        List<JsonNode> fs = new ArrayList<>(); x.path("fotos").forEach(fs::add); fs.sort(Comparator.comparingInt(f -> f.path("orden").asInt(999)));
        List<String> urls = new ArrayList<>();
        for (JsonNode f : fs) { String u = f.path("path").asString(""); if (u.startsWith("https://")) { if (!urls.contains(u)) urls.add(u); } else raras.add(u.replaceAll("[0-9a-fA-F]{8,}", "H").replaceAll("\\d+", "N")); }
        String d = Portal.limpio(x.path("descripcion").asString("")); List<String> mas = new ArrayList<>();
        if (x.path("alberca").asBoolean(false)) mas.add("Con alberca."); if (x.path("mascotas").asBoolean(false)) mas.add("Acepta mascotas."); if (x.path("aceptaCreditos").asBoolean(false)) mas.add("Acepta créditos.");
        String texto = (d + "\n" + String.join(" ", mas)).strip(), desc = texto.substring(0, Math.min(4000, texto.length()));
        tx.executeWithoutResult(t -> {
            Propiedad p = propiedades.findById(id).orElseThrow(); if (!desc.isEmpty()) p.descripcion = desc; p.precioOculto = x.path("ocultarPrecioInternet").asBoolean(false); propiedades.saveAndFlush(p);
            if (!urls.isEmpty()) fotos.registrar(id, urls);
        });
        return !urls.isEmpty();
    }
}
