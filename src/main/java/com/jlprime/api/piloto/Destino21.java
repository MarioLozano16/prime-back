package com.jlprime.api.piloto;

import com.jlprime.api.modelo.Asesor;
import java.util.List;

/** Lo que hace falta de 21Online para entregar un cliente. Quien lo cumpla debe ser una conexión oficial de servidor a servidor. */
public interface Destino21 {
    /** El prospecto como está ahora en 21Online. «atiende» es verdadero si una persona ya lo aceptó o habló con él. */
    record Expediente(String id, String telefono, Long asesorId, String responsable, boolean atiende, List<String> notas) { }
    enum Aviso { SIN_DATO, ENVIADO, CONFIRMADO }
    class Error extends RuntimeException { public final boolean reintentar; public Error(String m, boolean reintentar) { super(m); this.reintentar = reintentar; } }
    /** Por qué no se puede usar; null si está lista. */
    String falta();
    List<Expediente> buscar(String telefono);
    void anotar(String expediente, String nota);
    /** Recordatorio para el asesor dentro de 21Online. Nunca a su teléfono personal ni al cliente. */
    void recordar(String expediente, Asesor asesor, String texto);
    void asignar(String expediente, Asesor asesor);
    /** Lo que 21Online diga del aviso a la asesora. Pedirlo no es haberlo recibido. */
    Aviso aviso(String expediente, Asesor asesor);
}
