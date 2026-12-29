package com.jlprime.api.asignacion;

import org.springframework.stereotype.Component;

/** «Fuentes de leads» de 21Online, vista desde Salvia: solo lo que su soporte confirmó que recibe. La dirección, el formato y las respuestas no están documentados. */
public interface FuenteLeads21 {
    /** origen: el mismo en cada intento, por si 21Online llega a aceptarlo contra repetidos. */
    record Solicitud(String origen, String nombre, String telefono, String correo, String mensaje, String operacion, String propiedad) { }
    /** 21Online contestó que NO la guardó. Cualquier otra falla deja en duda si la recibió. */
    class Rechazo extends RuntimeException { public Rechazo(String m) { super(m); } }
    /** Por qué no se puede usar; null si está lista. */
    String falta();
    void mandar(Solicitud s);

    /** Lo único que hay hoy. Se reemplaza cuando 21Online entregue la documentación y Dirección lo autorice. */
    @Component class SinDocumentar implements FuenteLeads21 {
        static final String FALTA = "Falta la documentación técnica de Fuentes de leads";
        @Override public String falta() { return FALTA; }
        @Override public void mandar(Solicitud s) { throw new Rechazo(FALTA); }
    }
}
