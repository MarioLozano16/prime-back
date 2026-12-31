package com.jlprime.api.piloto;

import com.jlprime.api.modelo.Asesor;
import java.util.List;
import org.springframework.stereotype.Component;

/** No hay conexión para asignar en 21Online: su API no lo ofrece. Hay permiso escrito para automatizar la página, pero eso pide un navegador en un servicio aparte. Quien lo reemplace implementa Destino21. */
@Component
public class SinAcceso21 implements Destino21 {
    static final String FALTA = "21Online no permite asignar desde otro sistema";
    @Override public String falta() { return FALTA; }
    @Override public List<Expediente> buscar(String telefono) { throw new Error(FALTA, false); }
    @Override public void anotar(String expediente, String nota) { throw new Error(FALTA, false); }
    @Override public void recordar(String expediente, Asesor asesor, String texto) { throw new Error(FALTA, false); }
    @Override public void asignar(String expediente, Asesor asesor) { throw new Error(FALTA, false); }
    @Override public Aviso aviso(String expediente, Asesor asesor) { return Aviso.SIN_DATO; }
}
