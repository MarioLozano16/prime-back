package com.jlprime.api.seguridad;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

/** Sin base de datos: solo las reglas de cuándo crea la cuenta. */
class RecuperacionTest {
    static final String CLAVE = "clave-de-prueba-123";
    final Repos.Usuarios usuarios = mock(Repos.Usuarios.class); final Datos d = mock(Datos.class); final BCryptPasswordEncoder claves = new BCryptPasswordEncoder(4);
    void arranca(String correo, String rol, String clave) { new Recuperacion(usuarios, claves, d, TransactionOperations.withoutTransaction(), correo, "Persona", rol, clave).alArrancar(); }

    @Test void creaUnaCuentaDeDireccionConClaveTemporalYLoAnota() {
        when(usuarios.findByCorreo("nueva@ejemplo.test")).thenReturn(Optional.empty()); arranca(" Nueva@Ejemplo.test ", "", CLAVE);
        var c = ArgumentCaptor.forClass(Usuario.class); verify(usuarios).saveAndFlush(c.capture()); Usuario u = c.getValue();
        assertThat(u.correo).isEqualTo("nueva@ejemplo.test"); assertThat(u.rol).isEqualTo("DIRECCION"); assertThat(u.debeCambiar).isTrue(); assertThat(u.activo).isTrue(); assertThat(u.prueba).isFalse(); assertThat(claves.matches(CLAVE, u.clave)).isTrue();
        verify(d).auditar(null, "RECUPERA_ACCESO", "nueva@ejemplo.test", "DIRECCION");
    }
    @Test void nuncaTocaUnaCuentaQueYaExiste() { when(usuarios.findByCorreo(any())).thenReturn(Optional.of(new Usuario())); arranca("ya@ejemplo.test", "ADMIN", CLAVE); nada(); }
    @Test void sinVariablesNoHaceNada() { arranca("", "", ""); nada(); verifyNoInteractions(d); }
    @Test void rechazaClaveCortaRolAjenoYCorreoMalo() { arranca("a@ejemplo.test", "", "corta"); arranca("a@ejemplo.test", "ASESOR", CLAVE); arranca("malo", "", CLAVE); nada(); }
    @Test void unErrorNoDetieneElArranque() { when(usuarios.findByCorreo(any())).thenThrow(new IllegalStateException("x")); assertThatCode(() -> arranca("a@ejemplo.test", "", CLAVE)).doesNotThrowAnyException(); }
    /** Con las variables de Render y el application.yml real, Spring la arma y la dispara. */
    @Test void springLaArmaConLasVariablesDeRender() throws Exception {
        when(usuarios.findByCorreo(any())).thenReturn(Optional.empty());
        try (var c = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            var ps = c.getEnvironment().getPropertySources(); ps.addFirst(new org.springframework.core.env.MapPropertySource("render", java.util.Map.of("JLPRIME_RECUPERA_CORREO", "nueva@ejemplo.test", "JLPRIME_RECUPERA_ROL", "ADMIN", "JLPRIME_RECUPERA_CLAVE", CLAVE)));
            new org.springframework.boot.env.YamlPropertySourceLoader().load("app", new org.springframework.core.io.ClassPathResource("application.yml")).forEach(ps::addLast);
            c.registerBean(Repos.Usuarios.class, () -> usuarios); c.registerBean(Datos.class, () -> d); c.registerBean(org.springframework.security.crypto.password.PasswordEncoder.class, () -> claves); c.registerBean(org.springframework.transaction.PlatformTransactionManager.class, () -> mock(org.springframework.transaction.PlatformTransactionManager.class));
            c.register(Recuperacion.class); c.refresh(); c.getBean(Recuperacion.class).alArrancar();
        }
        var q = ArgumentCaptor.forClass(Usuario.class); verify(usuarios).saveAndFlush(q.capture()); assertThat(q.getValue().rol).isEqualTo("ADMIN"); assertThat(q.getValue().nombre).isEqualTo("nueva@ejemplo.test");
    }
    private void nada() { verify(usuarios, never()).saveAndFlush(any()); }
}
