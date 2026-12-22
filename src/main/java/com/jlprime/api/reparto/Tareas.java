package com.jlprime.api.reparto;

import com.jlprime.api.canal.*;
import com.jlprime.api.modelo.Repos;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Lo que corre solo. */
@Component
@ConditionalOnProperty(name = "jlprime.tareas", matchIfMissing = true)
public class Tareas {
    private final Motor motor; private final Citas citas; private final Buzon buzon; private final Recepcion recepcion; private final Repos.Sesiones sesiones; private final Reloj reloj;
    public Tareas(Motor motor, Citas citas, Buzon buzon, Recepcion recepcion, Repos.Sesiones sesiones, Reloj reloj) { this.motor = motor; this.citas = citas; this.buzon = buzon; this.recepcion = recepcion; this.sesiones = sesiones; this.reloj = reloj; }
    @Scheduled(fixedDelay = 20_000, initialDelay = 5_000) public void reparto() { motor.vuelta(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000) public void citas() { citas.vuelta(); }
    @Scheduled(fixedDelay = 2_000, initialDelay = 5_000) public void mensajes() { recepcion.vuelta(); for (int i = 0; i < 20 && buzon.uno(); i++) { } }
    @Transactional @Scheduled(fixedDelay = 6 * 3_600_000, initialDelay = 60_000) public void limpieza() { sesiones.limpiar(reloj.ahora()); }
}
