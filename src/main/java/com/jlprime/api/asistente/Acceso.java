package com.jlprime.api.asistente;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Una persona autorizada. «permisos» son sus excepciones al rol: true da, false niega. */
public record Acceso(Long id, String nombre, String apellidos, String telefono, String correo, String puesto, String departamento, String oficina, Long usuarioId, Long asesorId, String rol, Map<String, Boolean> permisos, String estado,
                     LocalDate inicia, LocalDate vence, LocalTime desdeHora, LocalTime hastaHora, List<Integer> dias, Integer limiteDia, Integer limiteMes, BigDecimal presupuestoMesUsd, boolean prueba, String notas) {
    public String completo() { return (nombre + " " + (apellidos == null ? "" : apellidos)).strip(); }
}
