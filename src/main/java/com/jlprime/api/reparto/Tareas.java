package com.jlprime.api.reparto;

import com.jlprime.api.bot.*;
import com.jlprime.api.c21.*;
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
    private final Motor motor; private final Citas citas; private final Buzon buzon; private final Recepcion recepcion; private final Repos.Sesiones sesiones; private final Reloj reloj; private final Agente agente; private final Reportes reportes; private final Sincronizador c21; private final Whatsapp wa; private final Portal portal; private final Cloudinary fotos; private final Anterior anterior; private final com.jlprime.api.piloto.Piloto piloto; private final Espejo21 espejo; private final Aplicador21 aplicador; private final com.jlprime.api.asignacion.Supervision supervision;
    private final com.jlprime.api.calidad.Calidad calidad; private final com.jlprime.api.tv.Pantalla tv; private final com.jlprime.api.asignacion.Campana campana;
    public Tareas(Motor motor, Citas citas, Buzon buzon, Recepcion recepcion, Repos.Sesiones sesiones, Reloj reloj, Agente agente, Reportes reportes, Sincronizador c21, Whatsapp wa, Portal portal, Cloudinary fotos, Anterior anterior, com.jlprime.api.piloto.Piloto piloto, Espejo21 espejo, Aplicador21 aplicador, com.jlprime.api.asignacion.Supervision supervision, com.jlprime.api.calidad.Calidad calidad, com.jlprime.api.tv.Pantalla tv, com.jlprime.api.asignacion.Campana campana) { this.campana = campana; this.tv = tv; this.calidad = calidad; this.supervision = supervision; this.aplicador = aplicador; this.espejo = espejo; this.piloto = piloto; this.anterior = anterior; this.portal = portal; this.fotos = fotos; this.c21 = c21; this.wa = wa; this.agente = agente; this.reportes = reportes; this.motor = motor; this.citas = citas; this.buzon = buzon; this.recepcion = recepcion; this.sesiones = sesiones; this.reloj = reloj; }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class) public void alArrancar() { Thread.startVirtualThread(() -> { buzon.llave(); wa.plantillas(); }); }
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000) public void llave() { buzon.llave(); }
    @Scheduled(fixedDelay = 20_000, initialDelay = 5_000) public void reparto() { motor.vuelta(); latido = reloj.ahora(); }
    private volatile java.time.Instant latido;
    /** La última vuelta completa del reparto: si se detiene, las tareas dejaron de correr. */
    public java.time.Instant latido() { return latido; }
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000) public void citas() { citas.vuelta(); }
    // Entrada, IA y salida por separado y seguido: el cliente está esperando.
    @Scheduled(fixedDelay = 500, initialDelay = 5_000) public void entrada() { recepcion.vuelta(); }
    @Scheduled(fixedDelay = 500, initialDelay = 5_000) public void salida() { for (int i = 0; i < 20 && buzon.uno(); i++) { } }
    @Scheduled(fixedDelay = 500, initialDelay = 6_000) public void agente() { agente.atender(); }
    /** En su propio hilo: mientras piensa o envía no detiene lo demás. */
    @Scheduled(fixedDelay = 1_000, initialDelay = 20_000) public void piloto() { Thread.startVirtualThread(piloto::vuelta); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000) public void seguimientos() { agente.seguimientos(); agente.vigilar(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 50_000) public void alertas() { reportes.alertas(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000) public void reportes() { reportes.vuelta(); }
    @Scheduled(fixedDelay = 900_000, initialDelay = 90_000) public void inventario() { c21.vuelta(); }
    @Scheduled(fixedDelay = 900_000, initialDelay = 30_000) public void espejo() { espejo.vuelta(); aplicador.vuelta(); }
    /** Apagada de fábrica: sin encenderla en Control de asignaciones no lee ni compara nada. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 120_000) public void asignaciones() { supervision.vuelta(); }
    /** Los 14 días de observación del reparto: aparte, para que una falla al comparar no deje sin informes. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 150_000) public void campana() { campana.vuelta(); }
    /** Solo lee si hay una televisión mirando y ya le toca. */
    @Scheduled(fixedDelay = 10_000, initialDelay = 75_000) public void tv() { tv.vuelta(); }
    /** Cuando ya terminó la primera lectura de 21Online. */
    @Scheduled(fixedDelay = 6 * 3_600_000, initialDelay = 1_200_000) public void calidad() { calidad.revisar("Salvia"); }
    @Scheduled(fixedDelay = 600_000, initialDelay = 40_000) public void sitio() { portal.vuelta(); }
    @Scheduled(fixedDelay = 120_000, initialDelay = 45_000) public void anterior() { anterior.vuelta(); }
    @Scheduled(fixedDelay = 5_000, initialDelay = 50_000) public void fotos() { fotos.vuelta(); }
    @Transactional @Scheduled(fixedDelay = 6 * 3_600_000, initialDelay = 60_000) public void limpieza() { sesiones.limpiar(reloj.ahora()); }
}
