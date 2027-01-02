package com.jlprime.api.modelo;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.transaction.annotation.Transactional;

public interface Repos {
    interface Asesores extends JpaRepository<Asesor, Long> { @Query("select a from Asesor a where a.telefono = ?1 or a.whatsapp = ?1 order by a.id limit 1") Optional<Asesor> findByTelefono(String t); }
    interface Usuarios extends JpaRepository<Usuario, Long> { Optional<Usuario> findByCorreo(String c); long countByPruebaFalse();
        @Transactional @Modifying @Query("update Usuario u set u.fallos = u.fallos + 1 where u.id = ?1 and (u.bloqueadoHasta is null or u.bloqueadoHasta <= ?2)") int fallo(Long id, Instant ahora);
        @Transactional @Modifying @Query("update Usuario u set u.fallos = 0, u.bloqueadoHasta = ?2 where u.id = ?1 and u.fallos >= 6") int bloquea(Long id, Instant hasta);
        @Transactional @Modifying @Query("update Usuario u set u.fallos = 0, u.bloqueadoHasta = null where u.id = ?1 and u.activo = true and u.clave = ?2 and (u.bloqueadoHasta is null or u.bloqueadoHasta <= ?3)") int entro(Long id, String clave, Instant ahora);
    }
    interface Sesiones extends JpaRepository<Sesion, UUID> {
        Optional<Sesion> findByHuella(String h);
        @Modifying @Query("update Sesion s set s.revocada = true where s.id = ?1 and s.revocada = false") int gasta(UUID id);
        @Modifying @Query("update Sesion s set s.revocada = true where s.usuarioId = ?1") void revocarDe(Long usuario);
        @Modifying @Query("delete from Sesion s where s.venceEn < ?1") void limpiar(Instant antes);
    }
    interface Guardias extends JpaRepository<Guardia, Long> {
        List<Guardia> findByFechaOrderByInicioAscIdAsc(LocalDate f);
        List<Guardia> findByFechaBetweenOrderByFechaAscInicioAscIdAsc(LocalDate a, LocalDate b);
    }
    interface Propiedades extends JpaRepository<Propiedad, Long> {
        Optional<Propiedad> findByClaveIgnoreCase(String c);
        /** Como la escribe un cliente o la trae un enlace: 630595 es la misma que 630595--656, y que la GI con que se anuncia. */
        @Query(value = "select * from propiedad where lower(clave) = lower(?1) or lower(split_part(clave, '--', 1)) = lower(?1) or id = (select k.propiedad_id from propiedad_clave k where k.clave = lower(?1)) order by lower(clave) = lower(?1) desc, lower(split_part(clave, '--', 1)) = lower(?1) desc, estado = 'ACTIVA' desc, id limit 1", nativeQuery = true)
        Optional<Propiedad> porClave(String c);
        @Query("select p from Propiedad p where p.estado = 'ACTIVA' and p.prueba = ?4 and p.operacion = ?1 and p.precio between ?2 and ?3 order by p.actualizadaEn desc")
        List<Propiedad> opciones(String operacion, BigDecimal min, BigDecimal max, boolean prueba, Pageable n);
    }
    interface Clientes extends JpaRepository<Cliente, Long> {
        Optional<Cliente> findByTelefono(String t); Optional<Cliente> findByFacebookId(String f); Optional<Cliente> findByInstagramId(String i);
        Optional<Cliente> findByCorreoIgnoreCase(String c);
    }
    interface Leads extends JpaRepository<Lead, Long> {
        @Query("select count(l) from Lead l join Cliente c on c.id = l.clienteId where not c.prueba and l.llegoEn > ?1") long llegaronDesde(Instant t);
        @Query("select l from Lead l where l.clienteId = ?1 and l.etapa not in ('GANADO','PERDIDO')") Optional<Lead> abierto(Long cliente);
        /** Quién lo atendió aquí por última vez, por cliente o por teléfono a 10 dígitos. Lo que solo se trajo de 21Online no cuenta: de eso se encarga Relaciones, que busca por teléfono; sin teléfono, es lo único que hay. */
        @Query(value = "select l.asesor_id from lead l join cliente c on c.id = l.cliente_id where (c.id = ?1 or right(regexp_replace(c.telefono, '\\D', '', 'g'), 10) = ?2) and c.prueba = ?3 and l.id <> ?4 and l.asesor_id is not null and l.atendido_en is not null and (l.importado_en is null or l.aceptado_en is not null or c.telefono is null) and l.llego_en >= ?5 order by l.id desc limit 1", nativeQuery = true)
        Optional<Long> loAtendio(long cliente, String telefono, boolean prueba, long menos, Instant desde);
        @Query("select l from Lead l where l.reparto in ('PENDIENTE','AVISADO','ACEPTADO','MANUAL') and l.etapa not in ('GANADO','PERDIDO','OTRO') order by l.llegoEn, l.id")
        List<Lead> enReparto();
        @Query("select count(l) from Lead l where l.asesorId = ?1 and l.etapa not in ('GANADO','PERDIDO')") long abiertosDe(Long asesor);
        @Query("select l from Lead l join Cliente c on c.id = l.clienteId where c.prueba = ?1 order by l.llegoEn desc") List<Lead> recientes(boolean prueba, Pageable p);
        /** Los de ese día, también los traídos de 21Online que nadie ha movido aquí. */
        @Query("select l from Lead l join Cliente c on c.id = l.clienteId where c.prueba = ?1 and l.llegoEn >= ?2 order by l.llegoEn desc") List<Lead> recibidos(boolean prueba, java.time.Instant desde);
        @Query("select l from Lead l join Cliente c on c.id = l.clienteId where l.propiedadId = ?1 and c.prueba = ?2 order by l.llegoEn desc limit 200") List<Lead> dePropiedad(Long propiedad, boolean prueba);
        /** Lo que se mueve aquí: lo traído de 21Online cuenta cuando escribe o espera a alguien. */
        @Query("select l from Lead l join Cliente c on c.id = l.clienteId where c.prueba = ?1 and (l.externoId is null or l.reparto <> 'ATENDIDO' or exists (select 1 from Mensaje m where m.leadId = l.id)) order by l.llegoEn desc") List<Lead> vivos(boolean prueba, Pageable p);
        List<Lead> findByAsesorIdOrderByLlegoEnDesc(Long a, Pageable p);
        @Query("select l.etapa, count(l) from Lead l join Cliente c on c.id = l.clienteId where c.prueba = ?1 group by l.etapa") List<Object[]> porEtapa(boolean prueba);
        List<Lead> findByEtapaIn(Collection<String> etapas);
    }
    interface Eventos extends JpaRepository<LeadEvento, Long> {
        List<LeadEvento> findByLeadIdOrderByIdAsc(Long lead);
        @Query("select e.asesorId from LeadEvento e where e.leadId = ?1 and e.tipo = 'ASIGNADO' and e.id > coalesce((select max(r.id) from LeadEvento r where r.leadId = ?1 and r.tipo = 'AL_REPARTO'), 0)")
        List<Long> yaPasaron(Long lead);
    }
    interface Faltas extends JpaRepository<Falta, Long> {
        List<Falta> findByAsesorIdAndFechaAndQuitadaFalseOrderByIdAsc(Long a, LocalDate f); List<Falta> findByFechaAndQuitadaFalseOrderByIdAsc(LocalDate f);
    }
    interface Salidas extends JpaRepository<Salida, Long> {
        @Query(value = "select * from salida where estado = 'PENDIENTE' and no_antes <= ?1 order by id limit 1 for update skip locked", nativeQuery = true)
        Optional<Salida> siguiente(Instant ahora);
        Optional<Salida> findByWaId(String w); Optional<Salida> findFirstByParaAndTelefonoAndAsesorIdIsNotNullOrderByIdDesc(String para, String telefono);
        /** El eco de algo que mandó este sistema. */
        @Query("select count(s) > 0 from Salida s where s.telefono = ?1 and (s.waId = ?2 or s.creadaEn > ?4 and locate(?3, s.cuerpo) > 0)") boolean nuestra(String destino, String id, String texto, Instant desde);
        List<Salida> findByEstado(String e); List<Salida> findByReporteId(Long r); List<Salida> findByReporteIdIn(java.util.Collection<Long> r);
        @Modifying @Query("update Salida s set s.estado = 'CANCELADA', s.error = ?2 where s.leadId = ?1 and s.para = 'CLIENTE' and s.automatica = true and s.estado = 'PENDIENTE'")
        void cancelarAutomaticas(Long lead, String motivo);
    }
    interface Mensajes extends JpaRepository<Mensaje, Long> {
        List<Mensaje> findByClienteIdOrderByEnAscIdAsc(Long c);
        boolean existsByLeadIdAndAutorAndEnAfter(Long lead, String autor, Instant en);
        boolean existsByLeadIdAndAutor(Long lead, String autor);
        interface Ultimo { Long getLead(); String getTexto(); String getAutor(); Instant getEn(); long getPendientes(); }
        /** El último mensaje de cada caso y cuántos del cliente siguen sin respuesta. */
        @Query(value = "select m.lead_id lead, m.texto texto, m.autor autor, m.en en, (select count(*) from mensaje x where x.lead_id = m.lead_id and x.autor = 'CLIENTE' and x.id > coalesce((select max(y.id) from mensaje y where y.lead_id = m.lead_id and y.autor <> 'CLIENTE'), 0)) pendientes from mensaje m where m.id in (select max(z.id) from mensaje z where z.lead_id in (?1) group by z.lead_id)", nativeQuery = true)
        List<Ultimo> ultimos(Collection<Long> leads);
    }
    interface Entradas extends JpaRepository<Entrada, Long> {
        boolean existsByExterno(String e);
        @Query(value = "select estado from entrada where id = ?1 for update", nativeQuery = true) Optional<String> toma(Long id);
        @Query("select e from Entrada e where e.estado = 'PENDIENTE' and (e.noAntes is null or e.noAntes <= ?1) order by e.id") List<Entrada> siguientes(Instant ahora, Pageable n);
    }
    interface Citas extends JpaRepository<Cita, Long> {
        List<Cita> findByInicioBetweenOrderByInicioAsc(Instant a, Instant b);
        List<Cita> findByLeadIdOrderByInicioAsc(Long l);
    }
    interface Alertas extends JpaRepository<Alerta, Long> {
        List<Alerta> findByResueltaFalseOrderByUrgenteDescEnDesc();
        boolean existsByLeadIdAndTipoAndResueltaFalse(Long l, String t); boolean existsByLeadIdAndTipoAndEnGreaterThanEqual(Long l, String t, Instant desde);
    }
    interface Turnos extends JpaRepository<Turno, Long> {
        Optional<Turno> findByLeadIdAndEstado(Long lead, String estado);
        List<Turno> findTop50ByLeadIdOrderByIdDesc(Long lead);
        /** Aparta el turno por dos minutos: si la app se cae, otro intento lo retoma. */
        @Query(value = "update turno set intentos = intentos + 1, no_antes = cast(?1 as timestamptz) + interval '2 minutes' where id in (select id from turno where estado = 'PENDIENTE' and no_antes <= ?1 order by no_antes limit ?2 for update skip locked) returning *", nativeQuery = true)
        List<Turno> apartar(Instant ahora, int n);
    }
    interface Acciones extends JpaRepository<Accion, Long> { List<Accion> findByTurnoIdInOrderByIdAsc(Collection<Long> turnos); }
    interface Seguimientos extends JpaRepository<Seguimiento, Long> {
        List<Seguimiento> findByLeadIdOrderByParaElAsc(Long lead);
        List<Seguimiento> findTop50ByEstadoAndParaElLessThanEqualOrderByIdAsc(String estado, Instant t);
    }
    interface Reportes extends JpaRepository<Reporte, Long> { List<Reporte> findTop60ByOrderByIdDesc(); boolean existsByTipoAndDia(String tipo, LocalDate dia); }
    interface Ajustes extends JpaRepository<Ajuste, String> { }
    interface Prompts extends JpaRepository<Prompt, Long> {
        List<Prompt> findAllByOrderByClaveAscVersionDesc();
        Optional<Prompt> findByClaveAndPublicadoTrue(String c);
        Optional<Prompt> findFirstByClaveOrderByVersionDesc(String c);
    }
    interface Auditorias extends JpaRepository<Auditoria, Long> { List<Auditoria> findTop200ByOrderByIdDesc(); }
}
