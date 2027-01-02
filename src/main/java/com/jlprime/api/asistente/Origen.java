package com.jlprime.api.asistente;

import com.jlprime.api.modelo.Propiedad;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** De dónde salen los datos: Salvia, o un ejemplo en memoria para el simulador. Solo tiene consultas; no hay forma de escribir. */
public interface Origen {
    /** Una propiedad y lo que 21Online agrega. Null quiere decir «no consta», nunca «no tiene». */
    record Casa(Propiedad p, String captador, BigDecimal construccion, BigDecimal terreno, Integer cajones, Boolean alberca, Boolean exclusiva, String direccion, LocalDate alta) { }
    record Persona(Long id, String nombre, String puesto, String telefono, String correo, String estado, boolean recibe) { }
    record Turno(String asesor, LocalDate fecha, LocalTime inicio, LocalTime fin) { }
    record Visita(Instant inicio, String cliente, String propiedad, String lugar, String estado, String asesor) { }
    record Prospecto(Long id, String cliente, String etapa, String tipo, String zona, BigDecimal presupuesto, String asesor, Instant llego, String resumen) { }
    record Movimiento(String clave, String que, String antes, String despues, Instant en) { }
    record Paso(String que, Instant en, String autor) { }

    boolean ficticio();
    List<Casa> casas();
    List<String> fotos(Casa c, int n);
    List<Persona> asesores();
    List<Turno> guardias(LocalDate desde, LocalDate hasta);
    /** Solo los de esa persona, por su identificador. */
    List<Turno> guardiasDe(Long asesor, LocalDate desde, LocalDate hasta);
    /** La clave GI que 21Online ya reconoció para esa propiedad; null si no hay una verificada. Una sin verificar nunca sale de aquí. */
    String gi(Casa c);
    /** El WhatsApp de la oficina para los enlaces; null si nadie lo ha puesto. */
    String whatsapp();
    /** asesor null: las de todos. */
    List<Visita> citas(Long asesor, Instant desde, Instant hasta);
    List<Prospecto> prospectos(Long asesor, Instant desde, int max);
    List<Paso> historial(Long prospecto);
    /** Cifras de prospectos y citas desde una fecha. */
    Map<String, Object> cifras(Long asesor, Instant desde);
    List<Movimiento> movimientos(String que, Instant desde);
    /** Desde cuándo se anotan los movimientos: antes de eso no se sabe, que no es lo mismo que cero. */
    Instant movimientosDesde();
    /** Última lectura correcta de 21Online; null si no consta. */
    Instant actualizado();
    /** La de los prospectos. */
    default Instant prospectosAl() { return actualizado(); }
}
