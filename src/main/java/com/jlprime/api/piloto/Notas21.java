package com.jlprime.api.piloto;

import com.jlprime.api.c21.*;
import com.jlprime.api.reparto.Reloj;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Deja el resumen comercial en el historial del prospecto en 21Online, por su API oficial. El cliente no lo ve y ahí sale como «API externa». */
@Component
public class Notas21 {
    static final String PERMISO = "leads:notes"; private static final int VERSIONES = 3; private static final Duration QUIETO = Duration.ofMinutes(2), OTRA_VEZ = Duration.ofMinutes(3), VIGENCIA = Duration.ofHours(6);
    private final JdbcTemplate jdbc; private final Lat21 lat; private final Simulador simulador; private final Reloj reloj; private final Map<Long, Instant> espera = new ConcurrentHashMap<>();
    public Notas21(JdbcTemplate jdbc, Lat21 lat, Simulador simulador, Reloj reloj) { this.jdbc = jdbc; this.lat = lat; this.simulador = simulador; this.reloj = reloj; }

    public boolean solas() { return Boolean.TRUE.equals(jdbc.queryForObject("select notas from piloto_control", Boolean.class)); }
    public void solas(boolean si) { if (si && !lat.permite(PERMISO)) throw new IllegalArgumentException("La credencial de 21Online no tiene el permiso " + PERMISO); jdbc.update("update piloto_control set notas = ?", si); }
    public boolean permitidas() { return lat.permite(PERMISO); }
    List<Map<String, Object>> de(Piloto.Caso c) { return jdbc.queryForList("select id, parte, estado, detalle, quien, en from piloto_nota21 where caso_id = ? and prueba = ? order by id", c.id(), c.prueba()); }

    /** Al entregar, cuando el cliente deja de escribir. Si después cambia algo, va otra versión, con un tope. */
    String sola(Piloto.Caso c, List<Map<String, Object>> opciones, Instant entregado) {
        Instant ya = reloj.ahora(); if (c.simulado() || !solas() || !permitidas() || entregado.isBefore(ya.minus(VIGENCIA)) || ya.isBefore(espera.getOrDefault(c.id(), Instant.EPOCH))) return null;
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select max(en) < ? from piloto_mensaje where caso_id = ?", Boolean.class, Piloto.ts(ya.minus(QUIETO)), c.id()))) return null;
        if (jdbc.queryForObject("select count(distinct huella) from piloto_nota21 where caso_id = ? and prueba = ?", Integer.class, c.id(), c.prueba()) >= VERSIONES || enviada(c, simulador.nota(c, opciones))) return null;
        espera.put(c.id(), ya.plus(OTRA_VEZ));
        try { return manda(c, opciones, "sistema"); } catch (IllegalArgumentException | Cliente21.Error e) { return null; }        // lo vuelve a intentar; lo que se rechazó consta en la entrega
    }
    private boolean enviada(Piloto.Caso c, String nota) { return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from piloto_nota21 where caso_id = ? and prueba = ? and huella = md5(?))", Boolean.class, c.id(), c.prueba(), nota)); }

    /** Cada parte se anota antes de mandarla y nunca se repite: es mejor que falte una a que salga doble. */
    public String manda(Piloto.Caso c, List<Map<String, Object>> opciones, String quien) {
        if (c.simulado()) throw new IllegalArgumentException("El ensayo no sale de Salvia"); if (!permitidas()) throw new IllegalArgumentException("La credencial de 21Online no tiene el permiso " + PERMISO);
        String nota = simulador.nota(c, opciones); if (enviada(c, nota)) throw new IllegalArgumentException("Ese resumen ya se mandó a 21Online");
        String prospecto = prospecto(c.telefono()); int version = jdbc.queryForObject("select count(distinct huella) + 1 from piloto_nota21 where caso_id = ? and prueba = ?", Integer.class, c.id(), c.prueba());
        List<String> partes = Canalizador.partes(nota, "Folio JLP-" + c.id() + "." + c.prueba() + "." + version);
        for (int i = 0; i < partes.size(); i++) {
            if (jdbc.update("insert into piloto_nota21(caso_id, prueba, huella, parte, prospecto, texto, quien, en) values (?, ?, md5(?), ?, ?, ?, ?, ?) on conflict do nothing", c.id(), c.prueba(), nota, i + 1, prospecto, partes.get(i), quien, Piloto.ts(reloj.ahora())) == 0) throw new IllegalArgumentException("Ese resumen ya se está mandando");
            String mal = null; try { lat.nota(prospecto, partes.get(i)); } catch (Cliente21.Error e) { mal = e.getMessage(); }
            jdbc.update("update piloto_nota21 set estado = ?, detalle = ? where caso_id = ? and prueba = ? and huella = md5(?) and parte = ?", mal == null ? "ENVIADA" : "RECHAZADA", mal, c.id(), c.prueba(), nota, i + 1);
            if (mal != null) throw new IllegalArgumentException("21Online no guardó la nota " + (i + 1) + " de " + partes.size() + ": " + mal);
        }
        return "Resumen guardado en el historial del prospecto en 21Online (" + partes.size() + (partes.size() == 1 ? " nota)" : " notas)");
    }
    /** Directo de 21Online: la copia de Salvia puede tardar en conocer a un cliente nuevo. */
    private String prospecto(String telefono) {
        String diez = telefono.substring(Math.max(0, telefono.length() - 10)), llave = null, entro = "";
        for (JsonNode x : lat.leer(Lat21.RAIZ + "Lead?phone=" + diez + "&top=25").path("value")) {
            boolean suyo = false; for (JsonNode p : x.path("Phones")) { String n = p.path("number").asString("").replaceAll("\\D", ""); suyo |= n.length() >= 10 && n.length() <= 13 && n.endsWith(diez); }
            String en = x.path("OriginalEntryTimestamp").asString(""); if (suyo && !x.path("LeadKey").asString("").isEmpty() && en.compareTo(entro) >= 0) { llave = x.path("LeadKey").asString(""); entro = en; }
        }
        if (llave == null) throw new IllegalArgumentException("Todavía no aparece su expediente en 21Online"); return llave;
    }
}
