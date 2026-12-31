package com.jlprime.api.piloto;

import com.jlprime.api.modelo.Asesor;
import java.time.*;
import java.util.List;

/** Lo que hace falta de 21Online para entregar un cliente. Quien lo cumpla debe ser una conexión oficial de servidor a servidor. */
public interface Destino21 {
    /** El prospecto como está ahora en 21Online. «atiende» es verdadero si una persona ya lo aceptó o habló con él. */
    record Expediente(String id, String telefono, Long asesorId, String responsable, boolean atiende, List<String> notas) { }
    enum Aviso { SIN_DATO, ENVIADO, CONFIRMADO }
    /** nada: consta que no se cambió nada allá, así que repetir o cancelar es seguro. */
    class Error extends RuntimeException { public final boolean reintentar, nada; public Error(String m, boolean reintentar) { this(m, reintentar, false); } public Error(String m, boolean reintentar, boolean nada) { super(m); this.reintentar = reintentar; this.nada = nada; } }
    /** Por qué no se puede usar; null si está lista. */
    String falta();
    List<Expediente> buscar(String telefono);
    void anotar(String expediente, String nota);
    /** Recordatorio para el asesor dentro de 21Online. Nunca a su teléfono personal ni al cliente. */
    void recordar(String expediente, Asesor asesor, String texto);
    void asignar(String expediente, Asesor asesor);
    /** La llave de quien tiene al prospecto; null si no tiene asesor. Sirve también para quien no dejó teléfono. */
    default String responsable(String prospecto) { throw new Error(falta(), false); }
    default void reasignar(String prospecto, String de, String a) { throw new Error(falta(), false); }
    // Lo demás que haría el robot. Mientras una conexión no lo cumpla, no existe.
    /** miembro es la llave del asesor en 21Online. */
    record Turno(String miembro, LocalDate fecha, LocalTime inicio, LocalTime fin, boolean activo) { }
    record CitaAlla(String id, String miembro, String prospecto, Instant inicio, Instant fin, boolean cancelada) { }
    default List<Turno> turnos(LocalDate desde, LocalDate hasta) { throw new Error(falta(), false); }
    default void turno(Turno t) { throw new Error(falta(), false); }
    /** Quién tiene la conversación de Omnicanal de ese prospecto; null si nadie. */
    default String conversacion(String prospecto) { throw new Error(falta(), false); }
    default void transferir(String prospecto, String miembro) { throw new Error(falta(), false); }
    default String etapa(String prospecto) { throw new Error(falta(), false); }
    default void etapa(String prospecto, String etapa) { throw new Error(falta(), false); }
    /** La agenda de todo el equipo ese día, por la llave de cada asesor. */
    default java.util.Map<String, List<CitaAlla>> agenda(LocalDate dia) { throw new Error(falta(), false); }
    default List<CitaAlla> citas(String miembro, LocalDate dia) { throw new Error(falta(), false); }
    /** Con id, la mueve; sin id, la crea. */
    default void agendar(CitaAlla c) { throw new Error(falta(), false); }
    default void cancelar(String cita, String miembro) { throw new Error(falta(), false); }
    /** La sesión que una persona abrió en su computadora, cifrada. No se guarda en Salvia. */
    default void sesion(String archivo, String clave) { throw new Error(falta(), false); }
    /** Cómo está el servicio, sin datos de nadie. */
    default java.util.Map<String, Object> estado() { return java.util.Map.of(); }
    /** Lo que 21Online diga del aviso a la asesora. Pedirlo no es haberlo recibido. */
    Aviso aviso(String expediente, Asesor asesor);
}
