package com.jlprime.api.seguridad;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;

/** Si se perdió el acceso: crea una cuenta nueva con lo que se ponga en Render. Nunca toca una que ya existe, y su clave es temporal. */
@Component
public class Recuperacion {
    private static final Logger LOG = LoggerFactory.getLogger(Recuperacion.class);
    private final Repos.Usuarios usuarios; private final PasswordEncoder claves; private final Datos d; private final TransactionOperations tx; private final String correo, nombre, rol, clave;
    @Autowired public Recuperacion(Repos.Usuarios usuarios, PasswordEncoder claves, Datos d, PlatformTransactionManager tm, @Value("${jlprime.recupera.correo:}") String correo, @Value("${jlprime.recupera.nombre:}") String nombre, @Value("${jlprime.recupera.rol:}") String rol, @Value("${jlprime.recupera.clave:}") String clave) {
        this(usuarios, claves, d, new TransactionTemplate(tm), correo, nombre, rol, clave);
    }
    Recuperacion(Repos.Usuarios usuarios, PasswordEncoder claves, Datos d, TransactionOperations tx, String correo, String nombre, String rol, String clave) {
        this.usuarios = usuarios; this.claves = claves; this.d = d; this.tx = tx; this.correo = correo.strip().toLowerCase(); this.nombre = nombre.strip(); this.rol = rol.isBlank() ? "DIRECCION" : rol.strip().toUpperCase(); this.clave = clave;
    }

    /** Un error aquí no debe impedir que la API arranque. Los registros no llevan el correo ni la clave. */
    @EventListener(ApplicationReadyEvent.class) public void alArrancar() {
        if (correo.isEmpty() && clave.isEmpty()) return;
        try { String r = tx.execute(t -> crear()); LOG.warn("Recuperación de acceso: {}. Quite de Render las variables JLPRIME_RECUPERA_*", r); }
        catch (RuntimeException e) { LOG.error("Recuperación de acceso: no se pudo crear la cuenta ({})", e.getClass().getSimpleName()); }
    }
    String crear() {
        if (!correo.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) return "falta un correo válido";
        if (clave.length() < 12 || clave.length() > 72) return "la clave debe tener de 12 a 72 caracteres";
        if (!rol.equals("DIRECCION") && !rol.equals("ADMIN")) return "el rol debe ser DIRECCION o ADMIN";
        d.cerrojo(); if (usuarios.findByCorreo(correo).isPresent()) return "ese correo ya tiene cuenta y no se cambió";
        Usuario u = new Usuario(); u.correo = correo; u.nombre = nombre.isEmpty() ? correo : nombre; u.rol = rol; u.clave = claves.encode(clave); u.debeCambiar = true;
        usuarios.saveAndFlush(u); d.auditar(null, "RECUPERA_ACCESO", correo, rol); return "cuenta creada";
    }
}
