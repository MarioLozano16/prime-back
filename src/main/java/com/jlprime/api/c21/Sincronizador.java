package com.jlprime.api.c21;

import com.jlprime.api.Config;
import java.util.*;
import org.springframework.stereotype.Component;

/** Cómo está la conexión oficial con 21Online, para Ajustes. */
@Component
public class Sincronizador {
    private final String oficina; private final Lat21 lat; private final Importador importador; private final Espejo21 espejo; private final Aplicador21 aplicador;
    public Sincronizador(Config cfg, Lat21 lat, Importador importador, Espejo21 espejo, Aplicador21 aplicador) { this.oficina = cfg.c21().officeId(); this.lat = lat; this.importador = importador; this.espejo = espejo; this.aplicador = aplicador; }

    public Map<String, Object> estado(boolean conDatos) {
        List<String> faltan = new ArrayList<>(); if (!lat.configurada()) faltan.addAll(List.of("C21_LAT_CLIENT_ID", "C21_LAT_CLIENT_SECRET")); if (Config.vacio(oficina)) faltan.add("C21_OFFICE_ID");
        Map<String, Object> m = new LinkedHashMap<>(); m.put("listo", faltan.isEmpty()); m.put("faltan", faltan); m.put("ultima", conDatos ? importador.ultima(null).orElse(null) : null); m.put("espejo", conDatos ? espejo.estado() : List.of()); m.put("aplicado", conDatos ? aplicador.estado() : Map.of()); return m;
    }
}
