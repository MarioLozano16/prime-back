package com.jlprime.api;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Todas las rutas, también las que se agreguen después: sin sesión no responde ninguna, y ninguna que cambie algo se queda sin decir quién puede. */
class RutasTest extends Base {
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapa;
    /** Se protegen de otra forma: firma, llave del robot, vínculo de la televisión, enlace del cliente o la propia entrada. */
    private static final String ABIERTAS = "/api/webhooks/.*|/api/v1/webhooks/.*|/api/v1/auth/.*|/api/v1/seleccion/.*|/api/v1/tv(/.*)?|/error.*|/actuator.*";

    record Ruta(HttpMethod metodo, String ruta, HandlerMethod quien) { }
    List<Ruta> rutas() {
        var xs = new ArrayList<Ruta>(); mapa.getHandlerMethods().forEach((i, h) -> { for (String p : i.getPatternValues()) if (!p.matches(ABIERTAS)) for (var m : i.getMethodsCondition().getMethods()) xs.add(new Ruta(m.asHttpMethod(), p, h)); }); return xs;
    }
    @Test void sinSesionNingunaResponde() throws Exception {
        var mal = new ArrayList<String>(); for (Ruta r : rutas()) { int s = web.perform(request(r.metodo, r.ruta.replaceAll("\\{[^}]*}+", "1")).with(csrf())).andReturn().getResponse().getStatus(); if (s != 401) mal.add(s + " " + r.metodo + " " + r.ruta); }
        assertThat(rutas()).hasSizeGreaterThan(100); assertThat(mal).isEmpty();
    }
    @Test void lasQueCambianAlgoDicenQuienPuede() {
        assertThat(rutas().stream().filter(r -> r.metodo != HttpMethod.GET && !AnnotatedElementUtils.hasAnnotation(r.quien.getMethod(), PreAuthorize.class) && !AnnotatedElementUtils.hasAnnotation(r.quien.getBeanType(), PreAuthorize.class)).map(r -> r.metodo + " " + r.ruta).sorted().toList()).as("el pase de 30 segundos lo pide cualquiera con sesión").containsExactly("POST /api/v1/en-vivo/pase");
    }
}
