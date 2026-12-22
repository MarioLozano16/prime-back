package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Prompt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String clave, contenido, autor;
    public int version;
    public boolean publicado;
    public Instant en;
}
