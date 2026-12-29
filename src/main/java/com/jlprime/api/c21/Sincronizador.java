package com.jlprime.api.c21;

import com.jlprime.api.Config;
import com.jlprime.api.reparto.Reloj;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Trae de 21Online solo lo que cambió. Si algo falla no aplica nada y la siguiente vuelta empieza en el mismo punto. */
@Component
public class Sincronizador {
    private static final int PAGINAS_MAX = 500; private static final Duration TRASLAPE = Duration.ofMinutes(10);
    private final Config.C21 cfg; private final Importador importador; private final Reloj reloj; private final Fuente21 fuente; private final Espejo21 espejo; private final Aplicador21 aplicador;
    public Sincronizador(Config cfg, Importador importador, Reloj reloj, ObjectProvider<Fuente21> fuente, Espejo21 espejo, Aplicador21 aplicador) { this.aplicador = aplicador; this.espejo = espejo; this.cfg = cfg.c21(); this.importador = importador; this.reloj = reloj; this.fuente = fuente.getIfAvailable(); }

    public Map<String, Object> estado(boolean conDatos) {
        List<String> faltan = new ArrayList<>(cfg.faltan());
        Map<String, Object> m = new LinkedHashMap<>(); m.put("listo", faltan.isEmpty()); m.put("faltan", faltan); m.put("ultima", conDatos ? importador.ultima(null).orElse(null) : null); m.put("espejo", conDatos ? espejo.estado() : List.of()); m.put("aplicado", conDatos ? aplicador.estado() : Map.of());
        return m;
    }
    public void vuelta() { if (cfg.faltan().isEmpty() && fuente != null) sincronizar(fuente); }
    public void sincronizar(Fuente21 f) {
        Instant inicio = reloj.ahora(), desde = importador.ultima("API").map(u -> u.cuando().minus(TRASLAPE)).orElse(null);
        try {
            Map<String, Map<String, String>> filas = new LinkedHashMap<>(); String pagina = null; int n = 0;
            do {
                if (++n > PAGINAS_MAX) throw new Cliente21.Error("Demasiadas páginas");
                Fuente21.Pagina p = f.propiedades(desde, pagina); p.filas().forEach(x -> filas.put(x.getOrDefault("id", ""), x));      // si una cambió entre páginas, vale la última
                if (p.siguiente() != null && p.siguiente().equals(pagina)) throw new Cliente21.Error("La paginación no avanza");
                pagina = p.siguiente();
            } while (pagina != null);
            if (filas.isEmpty()) importador.anotar("API", inicio, true, "Sin cambios"); else importador.aplicar(List.copyOf(filas.values()), null, "API", inicio, null);
        } catch (RuntimeException e) {
            String m = e instanceof Cliente21.Error || e instanceof IllegalArgumentException ? e.getMessage() : e.getClass().getSimpleName();
            LoggerFactory.getLogger(Sincronizador.class).error("21Online: {}", m); importador.anotar("API", inicio, false, m);
        }
    }
}
