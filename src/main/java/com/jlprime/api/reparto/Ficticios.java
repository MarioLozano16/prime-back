package com.jlprime.api.reparto;

import com.jlprime.api.Config;
import com.jlprime.api.modelo.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Oficina inventada para probar: sus personas y propiedades llevan prueba=true y nunca se mezclan con lo real. */
@Service
@Transactional
public class Ficticios {
    private final Repos.Asesores asesores; private final Repos.Guardias guardias; private final Repos.Propiedades propiedades; private final Repos.Clientes clientes; private final Repos.Leads leads;
    private final Repos.Mensajes mensajes; private final Repos.Usuarios usuarios; private final Citas citas; private final PasswordEncoder claves; private final Datos d; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Config cfg;
    public Ficticios(Repos.Asesores asesores, Repos.Guardias guardias, Repos.Propiedades propiedades, Repos.Clientes clientes, Repos.Leads leads, Repos.Mensajes mensajes, Repos.Usuarios usuarios, Citas citas,
                     PasswordEncoder claves, Datos d, JdbcTemplate jdbc, TransactionTemplate tx, Config cfg) {
        this.tx = tx; this.cfg = cfg;
        this.asesores = asesores; this.guardias = guardias; this.propiedades = propiedades; this.clientes = clientes; this.leads = leads; this.mensajes = mensajes; this.usuarios = usuarios; this.citas = citas;
        this.claves = claves; this.d = d; this.jdbc = jdbc;
    }
    /** Ningún número de México empieza con cero: estos teléfonos no pueden ser de nadie. */
    public static String telefono(int n) { return "%010d".formatted(n); }
    private List<Asesor> gente() { return asesores.findAll().stream().filter(a -> a.prueba).sorted(Comparator.comparing(a -> a.id)).toList(); }
    public boolean preparado() { return !gente().isEmpty(); }

    /** Se puede repetir: solo crea lo que falte. */
    public void preparar() {
        if (apagada()) throw new IllegalArgumentException("Los datos ficticios están apagados");
        d.cerrojo();
        if (!preparado()) {
            for (String n : List.of("Ana Prueba", "Bruno Prueba", "Carla Prueba")) { Asesor a = new Asesor(); a.nombre = n; a.prueba = true; asesores.save(a); }
            Asesor cap = gente().getFirst();
            propiedad("DEMO-101", "Casa con alberca en Burgos", "VENTA", "Casa", "Burgos, Temixco", 3_200_000, "3 recámaras, 2.5 baños, alberca, jardín, 2 autos. Acepta mascotas.", cap);
            propiedad("DEMO-102", "Departamento en Vista Hermosa", "VENTA", "Departamento", "Vista Hermosa, Cuernavaca", 2_450_000, "2 recámaras, 2 baños, elevador, 1 auto.", null);
            propiedad("DEMO-103", "Casa en condominio en Jiutepec", "RENTA", "Casa", "Jiutepec", 14_500, "2 recámaras, patio, vigilancia. Acepta mascotas.", null);
            propiedad("DEMO-104", "Terreno en Tepoztlán", "VENTA", "Terreno", "Tepoztlán", 1_900_000, "600 m², todos los servicios.", null);
        }
        LocalDate hoy = d.reloj.mx().toLocalDate();
        if (!Horario.cerrado(hoy)) for (Asesor a : gente().subList(1, 3)) if (guardias.findByFechaOrderByInicioAscIdAsc(hoy).stream().noneMatch(g -> g.asesorId.equals(a.id))) {
            Guardia g = new Guardia(); g.asesorId = a.id; g.fecha = hoy; g.inicio = LocalTime.of(9, 0); g.fin = LocalTime.of(17, 45); guardias.save(g);
        }
        if (clientes.findByTelefono(telefono(101)).isEmpty()) {
            List<Asesor> a = gente();
            muestra(101, "Laura Ficticia", "COMPRADOR", "CONTACTADO", "Burgos", 3_000_000, "TIBIO", a.get(0), "Busco casa en Burgos, hasta 3 millones");
            Lead v = muestra(102, "Mario Ejemplo", "COMPRADOR", "CALIFICADO", "Vista Hermosa", 2_500_000, "CALIENTE", a.get(1), "Me interesa el departamento de Vista Hermosa");
            muestra(103, "Sofía Inventada", "VENDEDOR", "PROPUESTA", "Delicias", 4_100_000, "TIBIO", a.get(2), "Quiero vender mi casa en Delicias");
            muestra(104, "Pedro Supuesto", "ARRENDATARIO", "GANADO", "Jiutepec", 14_000, "CALIENTE", a.get(1), "Busco renta en Jiutepec");
            LocalDate dia = hoy.plusDays(1); while (Citas.feriado(dia)) dia = dia.plusDays(1);
            citas.proponer(v.id, dia.atTime(12, 0).atZone(Horario.ZONA).toInstant(), "Vista Hermosa (ficticio)");
        }
    }
    private void propiedad(String clave, String titulo, String op, String tipo, String zona, long precio, String car, Asesor cap) {
        if (propiedades.findByClaveIgnoreCase(clave).isPresent()) return;
        Propiedad p = new Propiedad(); p.clave = clave; p.titulo = titulo; p.operacion = op; p.tipo = tipo; p.zona = zona; p.precio = BigDecimal.valueOf(precio); p.caracteristicas = car; p.captadorId = cap == null ? null : cap.id; p.prueba = true;
        propiedades.save(p);
    }
    public Cliente cliente(int n, String nombre) {
        if (apagada()) throw new IllegalArgumentException("Los datos ficticios están apagados");
        return clientes.findByTelefono(telefono(n)).orElseGet(() -> { Cliente c = new Cliente(); c.nombre = nombre; c.telefono = telefono(n); c.prueba = true; return clientes.save(c); });
    }
    private Lead muestra(int n, String nombre, String tipo, String etapa, String zona, long presupuesto, String temperatura, Asesor a, String dijo) {
        Cliente c = cliente(n, nombre); Instant t = d.reloj.ahora().minusSeconds(3600L * (n - 98)); c.ultimoEntranteEn = t;
        Lead l = new Lead(); l.clienteId = c.id; l.canal = "WHATSAPP"; l.tipo = tipo; l.etapa = etapa; l.zona = zona; l.presupuesto = BigDecimal.valueOf(presupuesto); l.temperatura = temperatura; l.asesorId = a.id; l.reparto = "ATENDIDO"; l.nivel = "GUARDIA";
        l.llegoEn = l.asignadoEn = l.etapaEn = t; l.atendidoEn = t.plusSeconds(420); l.saludado = true; l = leads.save(l);
        d.evento(l, "LLEGO", "Llegó por WHATSAPP", "cliente"); d.evento(l, "ASIGNADO", "GUARDIA · " + a.nombre, "sistema");
        for (String[] m : new String[][]{{"CLIENTE", dijo}, {"PERSONA", "Con gusto le ayudo. Soy " + a.nombre + "."}}) { Mensaje x = new Mensaje(); x.clienteId = c.id; x.leadId = l.id; x.autor = m[0]; x.texto = m[1]; x.canal = "WHATSAPP"; x.en = m[0].equals("CLIENTE") ? t : t.plusSeconds(420); mensajes.save(x); }
        return l;
    }
    public boolean apagada() { return !cfg.oficinaFicticia(); }
    /** En producción no queda nada inventado. Si algo real dependiera de un dato ficticio, la base lo impide y no se borra nada. */
    @Transactional(propagation = Propagation.NEVER) @EventListener(ApplicationReadyEvent.class) public void alArrancar() {
        if (!apagada()) return;
        try { Map<String, Integer> n = tx.execute(t -> quitar()); if (!n.isEmpty()) LOG.info("Datos ficticios borrados: {}", n); }
        catch (RuntimeException e) { LOG.error("No se borraron los datos ficticios ({})", e.getClass().getSimpleName()); }
    }
    private static final Logger LOG = LoggerFactory.getLogger(Ficticios.class);
    public Map<String, Integer> quitar() {
        Map<String, Integer> n = new LinkedHashMap<>(); n.put("clientes", borrar()); String de = "asesor_id in (select id from asesor where prueba)", u = "usuario_id in (select id from usuario where prueba)";
        jdbc.update("delete from sesion where " + u); jdbc.update("delete from propuesta where " + u); n.put("usuarios", jdbc.update("delete from usuario where prueba"));
        n.put("propiedades", jdbc.update("delete from propiedad where prueba")); n.put("guardias", jdbc.update("delete from guardia where " + de)); n.put("asesores", jdbc.update("delete from asesor where prueba"));
        n.values().removeIf(x -> x == 0); if (!n.isEmpty()) d.auditar(null, "FICTICIOS_BORRADOS", "datos de demostración", n.toString()); return n;
    }
    /** Borra las conversaciones inventadas; deja asesores y propiedades listos para volver a probar. */
    public int borrar() {
        d.cerrojo();
        String l = "lead_id in (select l.id from lead l join cliente c on c.id = l.cliente_id where c.prueba)";
        for (String t : List.of("accion", "turno", "seguimiento", "mensaje", "salida", "falta", "alerta", "cita", "lead_evento")) jdbc.update("delete from " + t + " where " + l);
        jdbc.update("delete from lead where cliente_id in (select id from cliente where prueba)");
        for (String t : List.of("mensaje", "salida")) jdbc.update("delete from " + t + " where cliente_id in (select id from cliente where prueba)");
        int n = jdbc.update("delete from cliente where prueba");
        jdbc.update("update asesor set estado = 'ACTIVO', pausado_el = null where prueba"); return n;
    }
    /** Usuario sin contraseña utilizable: solo se entra por el botón de demostración. */
    public Usuario usuario(String rol) {
        preparar();
        String correo = "demo-" + rol.toLowerCase() + "@demo.invalid";
        return usuarios.findByCorreo(correo).orElseGet(() -> {
            Usuario u = new Usuario(); u.correo = correo; u.nombre = "Demostración"; u.rol = rol; u.prueba = true; u.clave = claves.encode(UUID.randomUUID().toString());
            if (rol.equals("ASESOR")) u.asesorId = gente().get(1).id;
            return usuarios.saveAndFlush(u);
        });
    }
}
