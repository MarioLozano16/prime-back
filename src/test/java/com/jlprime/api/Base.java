package com.jlprime.api;

import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.canal.*;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/** PostgreSQL 17 real y aislado, reloj de prueba y personas ficticias. Nada sale a internet. */
@SpringBootTest(properties = {"jlprime.tareas=false", "jlprime.jwt-secret=solo-para-pruebas-0123456789-0123456789", "jlprime.bootstrap-token=codigo-de-prueba", "jlprime.cookie-secure=false", "jlprime.oficina-ficticia=true", "jlprime.corte-historico=2020-01-01T00:00:00Z",
        "jlprime.whatsapp.enabled=true", "jlprime.whatsapp.token=falso", "jlprime.whatsapp.phone-id=100", "jlprime.whatsapp.verify-token=verifica", "jlprime.whatsapp.app-secret=secreto", "jlprime.whatsapp.version=v0"})
@AutoConfigureMockMvc
public abstract class Base {
    static final EmbeddedPostgres PG;
    static { try { PG = EmbeddedPostgres.builder().setPGStartupWait(java.time.Duration.ofSeconds(60)).start(); } catch (IOException e) { throw new IllegalStateException(e); } }
    @DynamicPropertySource static void base(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> PG.getJdbcUrl("postgres", "postgres")); r.add("spring.datasource.username", () -> "postgres"); r.add("spring.datasource.password", () -> "postgres");
    }
    static class RelojFijo extends Reloj { volatile Instant t = Instant.now(); @Override public Instant ahora() { return t; } }
    @TestConfiguration static class Prueba { @Bean @Primary RelojFijo relojFijo() { return new RelojFijo(); } }

    @Autowired RelojFijo reloj; @Autowired Motor motor; @Autowired Citas citas; @Autowired Coordinador bot; @Autowired Buzon buzon; @Autowired Recepcion recepcion; @Autowired JdbcTemplate jdbc; @Autowired MockMvc web;
    @Autowired Repos.Leads leads; @Autowired Repos.Asesores asesores; @Autowired Repos.Guardias guardias; @Autowired Repos.Propiedades propiedades; @Autowired Repos.Salidas salidas; @Autowired Repos.Faltas faltas;
    @Autowired Repos.Clientes clientes; @Autowired Repos.Alertas alertas; @Autowired Repos.Mensajes mensajes; @Autowired Repos.Citas citasRepo;
    @MockitoSpyBean Whatsapp wa; @MockitoSpyBean com.jlprime.api.bot.OpenAi ia;
    final List<Salida> enviados = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach void limpiar() {
        jdbc.execute("truncate precio_confirmado, robot_operacion, supervision_campana, asesor, usuario, cliente, propiedad, entrada, auditoria, consumo, reporte, sincronizacion, espejo21, espejo21_cambio, espejo21_estado, espejo21_suceso, c21_consumo, c21_consumo_detalle, zernio_evento, asignacion, anuncio, entrada21, televisor, televisor_solicitud, canal_lectura, canal_conversacion, ficha_canal, agenda21 restart identity cascade");
        jdbc.update("update c21_cupo set minuto = null, van = 0, pausa_hasta = null, pausa_motivo = null");
        jdbc.update("update ajuste set valor='si' where clave='bot_activo'"); jdbc.update("update piloto_control set fichas_desde = null, canales_desde = now()");
        jdbc.update("update ajuste set valor='-' where clave in ('reportes_telefonos','telefonos_equipo','alertas_tecnicas_telefonos')"); jdbc.update("update ajuste set valor='si' where clave='alertas_tecnicas'");
        jdbc.update("update ajuste set valor='personal' where clave='guardia_telefono'");
        jdbc.update("update ajuste set valor='no' where clave in ('oficina_tarde','faltas_institucionales')"); jdbc.update("update ajuste set valor='12' where clave='cartera_meses'");
        enviados.clear();
        org.mockito.Mockito.doAnswer(i -> { enviados.add(i.getArgument(0)); return "wamid." + UUID.randomUUID(); }).when(wa).enviar(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doNothing().when(wa).leido(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean());
        a("2026-12-16T10:00");                                   // miércoles
    }
    void a(String local) { reloj.t = LocalDateTime.parse(local).atZone(Horario.ZONA).toInstant(); }
    void pasan(int min) { reloj.t = reloj.t.plusSeconds(min * 60L); }
    void envia() { while (buzon.uno()) { } }
    /** Avanza minuto a minuto, como en la vida real. */
    void corre(int min) { for (int i = 0; i < min; i++) { pasan(1); motor.vuelta(); envia(); } }
    Asesor asesor(String nombre, String tel) { Asesor x = new Asesor(); x.nombre = nombre; x.telefono = tel; return asesores.save(x); }
    void guardia(Asesor x, String dia) { Guardia g = new Guardia(); g.asesorId = x.id; g.fecha = LocalDate.parse(dia); g.inicio = LocalTime.of(9, 0); g.fin = LocalTime.of(17, 45); guardias.save(g); }
    Propiedad propiedad(String clave, Asesor cap) {
        Propiedad p = new Propiedad(); p.clave = clave; p.titulo = "Casa de prueba"; p.operacion = "VENTA"; p.tipo = "Casa"; p.zona = "Burgos, Temixco"; p.precio = new java.math.BigDecimal(3000000); p.captadorId = cap == null ? null : cap.id;
        return propiedades.save(p);
    }
    Lead llega(String tel, String texto, String clave) { return bot.llega(new Coordinador.Llegada("WHATSAPP", "Cliente " + tel.substring(7), tel, null, texto, clave, null)); }
    Lead ver(Lead l) { return leads.findById(l.id).orElseThrow(); }
    String de(Lead l) { Long id = ver(l).asesorId; return id == null ? null : asesores.findById(id).orElseThrow().nombre; }
}
