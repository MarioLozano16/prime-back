package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Cliente {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String nombre, telefono, correo, facebookId, instagramId, ultimoCanal = "WHATSAPP";
    /** A dónde se le escribe por ese canal. */
    public String destino(String canal) { return canal.equals("FACEBOOK") ? facebookId : canal.equals("INSTAGRAM") ? instagramId : telefono; }
    public boolean baja, prueba, pruebaIa;
    public Instant ultimoEntranteEn, creadoEn = Instant.now();
}
