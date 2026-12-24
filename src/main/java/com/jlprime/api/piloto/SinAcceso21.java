package com.jlprime.api.piloto;

import com.jlprime.api.modelo.Asesor;
import java.util.List;
import org.springframework.stereotype.Component;

/** Hoy no hay conexión autorizada para asignar en 21Online: la plataforma nueva no ha habilitado su API y la anterior no deja elegir ni cambiar al asesor. Se reemplaza al tener acceso. */
@Component
public class SinAcceso21 implements Destino21 {
    static final String FALTA = "21Online todavía no habilita la conexión para asignar";
    @Override public String falta() { return FALTA; }
    @Override public List<Expediente> buscar(String telefono) { throw new Error(FALTA, false); }
    @Override public void anotar(String expediente, String nota) { throw new Error(FALTA, false); }
    @Override public void recordar(String expediente, Asesor asesor, String texto) { throw new Error(FALTA, false); }
    @Override public void asignar(String expediente, Asesor asesor) { throw new Error(FALTA, false); }
    @Override public Aviso aviso(String expediente, Asesor asesor) { return Aviso.SIN_DATO; }
}
