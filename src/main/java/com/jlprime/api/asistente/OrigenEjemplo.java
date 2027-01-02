package com.jlprime.api.asistente;

import com.jlprime.api.modelo.Propiedad;
import com.jlprime.api.reparto.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Datos inventados para el simulador. Viven solo en memoria: no tocan la base ni se mezclan con lo real. */
public class OrigenEjemplo implements Origen {
    private final Reloj reloj; private final List<Casa> casas = new ArrayList<>();
    public OrigenEjemplo(Reloj reloj) {
        this.reloj = reloj; LocalDate hoy = reloj.mx().toLocalDate();
        casa(1, "900101", "Casa", "VENTA", "Burgos, Temixco", 3800000, 3, "2.5", 220, 250, 2, true, true, "ACTIVA", "Casa de dos niveles con alberca propia y jardín amplio. Vigilancia las 24 horas.", 1L, true, hoy.minusDays(3));
        casa(2, "900102", "Casa", "VENTA", "Burgos, Temixco", 4200000, 4, "3", 260, 300, 2, false, false, "ACTIVA", "Casa familiar de un solo nivel, sin alberca, con jardín y espacio para alberca.", 2L, true, hoy.minusDays(20));
        casa(3, "900103", "Casa en condominio", "VENTA", "Sumiya, Jiutepec", 5600000, 3, "3.5", 280, 320, 3, null, true, "ACTIVA", "Residencia en condominio con acabados de lujo y roof garden.", 1L, true, hoy.minusDays(45));
        casa(4, "900104", "Departamento", "RENTA", "Vista Hermosa, Cuernavaca", 14500, 2, "2", 95, null, 1, null, false, "ACTIVA", "Departamento amueblado cerca de comercios. Alberca en área común. Se aceptan mascotas.", 2L, true, hoy.minusDays(6));
        casa(5, "900105", "Terreno", "VENTA", "Huitzilac", 1200000, null, null, null, 800, null, null, false, "ACTIVA", "Terreno arbolado con uso de suelo habitacional.", null, false, hoy.minusDays(60));
        casa(6, "900106", "Casa", "VENTA", "Delicias, Cuernavaca", 3600000, 3, "2", 190, 210, 2, true, true, "PENDIENTE", "Casa con alberca y terraza.", 1L, true, hoy.minusDays(90));
        casa(7, "900107", "Casa", "RENTA", "Burgos, Temixco", 22000, 3, "2.5", 200, 240, 2, true, false, "ACTIVA", "Casa amueblada con alberca y jardín.", 2L, true, hoy.minusDays(2));
        casa(8, "900108", "Casa", "VENTA", "Tabachines, Cuernavaca", 6900000, 5, "4.5", 420, 600, 4, true, true, "BORRADOR", "Residencia con alberca climatizada.", 1L, false, hoy);
    }
    private void casa(long id, String clave, String tipo, String op, String zona, long precio, Integer rec, String ban, Integer con, Integer ter, Integer caj, Boolean alberca, Boolean exclusiva, String estado, String texto, Long captador, boolean enlace, LocalDate alta) {
        Propiedad p = new Propiedad(); p.id = -id; p.clave = clave; p.tipo = tipo; p.operacion = op; p.zona = zona; p.titulo = tipo + " en " + op.toLowerCase() + " en " + zona.split(",")[0]; p.precio = BigDecimal.valueOf(precio); p.recamaras = rec; p.banos = ban == null ? null : new BigDecimal(ban); p.estado = estado; p.descripcion = texto; p.captadorId = captador; p.prueba = true;
        p.fichaUrl = enlace ? "https://ejemplo.invalid/propiedades/" + clave : null; p.superficieM2 = con == null ? null : BigDecimal.valueOf(con);
        casas.add(new Casa(p, captador == null ? null : captador == 1 ? "Ana Ejemplo" : "Beto Ejemplo", con == null ? null : BigDecimal.valueOf(con), ter == null ? null : BigDecimal.valueOf(ter), caj, alberca, exclusiva, "Calle Ejemplo " + id, alta));
    }
    @Override public boolean ficticio() { return true; }
    @Override public List<Casa> casas() { return casas; }
    @Override public List<String> fotos(Casa c, int n) { return c.p().fichaUrl == null ? List.of() : java.util.stream.IntStream.rangeClosed(1, Math.min(n, 2)).mapToObj(i -> "https://ejemplo.invalid/fotos/" + c.p().clave + "-" + i + ".jpg").toList(); }
    @Override public List<Persona> asesores() { return List.of(new Persona(1L, "Ana Ejemplo", "Asesora", "5500000001", "ana@ejemplo.invalid", "ACTIVO", true), new Persona(2L, "Beto Ejemplo", "Asesor", "5500000002", "beto@ejemplo.invalid", "PAUSA", true)); }
    @Override public List<Turno> guardias(LocalDate a, LocalDate b) { LocalDate hoy = reloj.mx().toLocalDate(); return hoy.isBefore(a) || hoy.isAfter(b) ? List.of() : List.of(new Turno("Ana Ejemplo", hoy, LocalTime.of(9, 0), LocalTime.of(17, 45))); }
    @Override public List<Turno> guardiasDe(Long asesor, LocalDate a, LocalDate b) { return asesor == 1 ? guardias(a, b) : List.of(); }
    @Override public String gi(Casa c) { return c.p().clave.equals("900101") ? "GI-9000001" : null; }
    @Override public String whatsapp() { return "525500000000"; }
    @Override public List<Visita> citas(Long asesor, Instant a, Instant b) { Instant t = reloj.mx().toLocalDate().plusDays(1).atTime(11, 0).atZone(Horario.ZONA).toInstant(); return t.isBefore(a) || t.isAfter(b) || asesor != null && asesor != 1 ? List.of() : List.of(new Visita(t, "Cliente Ejemplo Uno", "Casa en venta en Burgos", "Burgos", "CONFIRMADA", "Ana Ejemplo")); }
    @Override public List<Prospecto> prospectos(Long asesor, Instant desde, int max) {
        Instant ya = reloj.ahora(); return java.util.stream.Stream.of(new Prospecto(1L, "Cliente Ejemplo Uno", "VISITA", "COMPRADOR", "Burgos", BigDecimal.valueOf(4000000), "Ana Ejemplo", ya.minusSeconds(3600), "Busca casa con alberca"), new Prospecto(2L, "Cliente Ejemplo Dos", "NUEVO", "ARRENDATARIO", "Cuernavaca", BigDecimal.valueOf(15000), "Beto Ejemplo", ya.minusSeconds(200_000), null))
            .filter(x -> (asesor == null || x.asesor().startsWith(asesor == 1 ? "Ana" : asesor == 2 ? "Beto" : "-")) && (desde == null || !x.llego().isBefore(desde))).limit(max).toList();
    }
    @Override public List<Paso> historial(Long id) { return List.of(new Paso("NOTA: Prefiere llamadas por la tarde", reloj.ahora().minusSeconds(1800), "Ana Ejemplo")); }
    @Override public Map<String, Object> cifras(Long asesor, Instant desde) { int n = prospectos(asesor, null, 10).size(); Map<String, Object> m = new LinkedHashMap<>(); m.put("prospectos_nuevos", (long) prospectos(asesor, desde, 10).size()); m.put("prospectos_abiertos", (long) n); m.put("ganados", 0L); m.put("perdidos", 0L); m.put("sin_asesor", 0L); m.put("citas", (long) citas(asesor, desde, Instant.MAX).size()); m.put("citas_confirmadas", (long) citas(asesor, desde, Instant.MAX).size()); return m; }
    @Override public List<Movimiento> movimientos(String que, Instant desde) { Instant t = reloj.ahora().minusSeconds(86_400); return !que.equals("PRECIO") || t.isBefore(desde) ? List.of() : List.of(new Movimiento("900101", "PRECIO", "3950000.00", "3800000.00", t)); }
    @Override public Instant movimientosDesde() { return reloj.ahora().minus(Duration.ofDays(90)); }
    @Override public Instant actualizado() { return reloj.ahora().minusSeconds(600); }
}
