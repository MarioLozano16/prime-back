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
    private final Motor motor; private final Citas citas; private final Buzon buzon; private final Recepcion recepcion; private final Repos.Sesiones sesiones; private final Reloj reloj; private final Agente agente; private final Reportes reportes; private final Whatsapp wa; private final Portal portal; private final Cloudinary fotos; private final Anterior anterior; private final com.jlprime.api.piloto.Piloto piloto; private final Espejo21 espejo; private final Aplicador21 aplicador; private final com.jlprime.api.asignacion.Supervision supervision;
    private final com.jlprime.api.calidad.Calidad calidad; private final com.jlprime.api.tv.Pantalla tv; private final com.jlprime.api.asignacion.Campana campana; private final Datos datos;
    public Tareas(Motor motor, Citas citas, Buzon buzon, Recepcion recepcion, Repos.Sesiones sesiones, Reloj reloj, Agente agente, Reportes reportes, Whatsapp wa, Portal portal, Cloudinary fotos, Anterior anterior, com.jlprime.api.piloto.Piloto piloto, Espejo21 espejo, Aplicador21 aplicador, com.jlprime.api.asignacion.Supervision supervision, com.jlprime.api.calidad.Calidad calidad, com.jlprime.api.tv.Pantalla tv, com.jlprime.api.asignacion.Campana campana, Datos datos) { this.datos = datos; this.campana = campana; this.tv = tv; this.calidad = calidad; this.supervision = supervision; this.aplicador = aplicador; this.espejo = espejo; this.piloto = piloto; this.anterior = anterior; this.portal = portal; this.fotos = fotos; this.wa = wa; this.agente = agente; this.reportes = reportes; this.motor = motor; this.citas = citas; this.buzon = buzon; this.recepcion = recepcion; this.sesiones = sesiones; this.reloj = reloj; }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class) public void alArrancar() { Thread.startVirtualThread(() -> { buzon.llave(); wa.plantillas(); }); }
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000) public void llave() { buzon.llave(); wa.plantillas(); avisos.captadores(); }
    /** Fichas del asistente comercial al WhatsApp de los asesores. */
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.piloto.Avisos avisos;
    @Scheduled(fixedDelay = 15_000, initialDelay = 40_000) public void fichas() { avisos.vuelta(); }
    @Scheduled(fixedDelay = 20_000, initialDelay = 5_000) public void reparto() { motor.vuelta(); latido = reloj.ahora(); }
    private volatile java.time.Instant latido;
    /** La última vuelta completa del reparto: si se detiene, las tareas dejaron de correr. */
    public java.time.Instant latido() { return latido; }
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000) public void citas() { citas.vuelta(); }
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 240_000) public void supervisaCitas() { citas.supervisar(); }
    // Entrada, IA y salida por separado y seguido: el cliente está esperando.
    @Scheduled(fixedDelay = 500, initialDelay = 5_000) public void entrada() { recepcion.vuelta(); }
    @Scheduled(fixedDelay = 500, initialDelay = 5_000) public void salida() { for (int i = 0; i < 20 && buzon.uno(); i++) { } }
    @Scheduled(fixedDelay = 500, initialDelay = 6_000) public void agente() { agente.atender(); }
    /** En su propio hilo: mientras piensa o envía no detiene lo demás. */
    @Scheduled(fixedDelay = 1_000, initialDelay = 20_000) public void piloto() { Thread.startVirtualThread(piloto::vuelta); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000) public void seguimientos() { agente.seguimientos(); agente.vigilar(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 55_000) public void olvidos() { buzon.alArrancar(); piloto.anotarPendientes(); piloto.olvidos(); }
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.web.Prioridades prioridades;
    /** Con lo último que se leyó de 21Online: sin consultas nuevas a su API y sin WhatsApp. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 90_000) public void prioridades() { prioridades.vuelta(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 50_000) public void alertas() { reportes.alertas(); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000) public void reportes() { reportes.vuelta(); }
    /** Se asoma cada cinco minutos y solo lee lo que ya toca: la frecuencia de cada cosa la decide Espejo21. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 30_000) public void espejo() { espejo.vuelta(); aplicador.vuelta(); }
    /** Apagada de fábrica: sin encenderla en Control de asignaciones no lee ni compara nada. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 120_000) public void asignaciones() { supervision.vuelta(); }
    /** El robot de 21Online. Una página puede tardar minutos: no comparte turno con nada. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 135_000) public void robot() { supervision.robot(); }
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.asignacion.Canales canales;
    /** Instagram, Messenger y formularios: solo lectura. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 100_000) public void canales() { canales.vuelta(); }
    /** Los 14 días de observación del reparto: aparte, para que una falla al comparar no deje sin informes. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 150_000) public void campana() { campana.vuelta(); }
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.asignacion.Guardias21 guardias21;
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.c21.Calendario21 calendario21;
    /** Sin permiso no lee nada: Guardias21 lo revisa. */
    @Scheduled(fixedDelay = 1_800_000, initialDelay = 180_000) public void guardias21() { guardias21.vuelta(); }
    /** Solo los calendarios que un asesor compartió con su enlace. */
    @Scheduled(fixedDelay = 900_000, initialDelay = 200_000) public void calendarios() { calendario21.vuelta(); }
    @org.springframework.beans.factory.annotation.Autowired private com.jlprime.api.c21.GoogleAgenda google;
    /** En su propio turno: si Google tarda no detiene lo demás. Sin cuenta de servicio no hace nada. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 210_000) public void google() { google.vuelta(); }
    /** Solo lee si hay una televisión mirando y ya le toca. */
    @Scheduled(fixedDelay = 10_000, initialDelay = 75_000) public void tv() { tv.vuelta(); }
    /** Cuando ya terminó la primera lectura de 21Online. */
    @Scheduled(fixedDelay = 6 * 3_600_000, initialDelay = 1_200_000) public void calidad() { calidad.revisar("Salvia"); }
    @Scheduled(fixedDelay = 600_000, initialDelay = 40_000) public void sitio() { portal.vuelta(); }
    @org.springframework.beans.factory.annotation.Value("${jlprime.c21.fuentes-antiguas:false}") private boolean antiguas;
    /** La API anterior está apagada. Encenderla pide un permiso de Dirección y deja constancia. */
    @Scheduled(fixedDelay = 120_000, initialDelay = 45_000) public void anterior() { if (antiguas) { datos.alertaDelDia("API_ANTERIOR", "La API anterior de 21Online está encendida en el servidor. La fuente oficial es la nueva: apáguenla si ya no hace falta"); anterior.vuelta(); } }
    @Scheduled(fixedDelay = 5_000, initialDelay = 50_000) public void fotos() { fotos.vuelta(); }
    @Transactional @Scheduled(fixedDelay = 6 * 3_600_000, initialDelay = 60_000) public void limpieza() { sesiones.limpiar(reloj.ahora()); }
}
