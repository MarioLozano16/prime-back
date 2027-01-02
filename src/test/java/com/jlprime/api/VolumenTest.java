package com.jlprime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

import com.jlprime.api.asignacion.Supervision;
import com.jlprime.api.c21.*;
import com.jlprime.api.calidad.Calidad;
import com.jlprime.api.coincidencia.Coincidencias;
import com.jlprime.api.web.Prioridades;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

/** Cuánto tarda y cuánta memoria pide cada vuelta con muchos prospectos ficticios. Solo corre si se pide: VOLUMEN=1000,5000,10000. */
@EnabledIfEnvironmentVariable(named = "VOLUMEN", matches = "[\\d,]+")
@org.springframework.test.context.TestPropertySource(properties = {"jlprime.c21.office-id=656", "jlprime.corte-historico=2026-12-15T00:00:00Z"})
class VolumenTest extends Base {
    @Autowired Aplicador21 aplicador; @Autowired Supervision supervision; @Autowired Calidad calidad; @Autowired Coincidencias coincidencias; @Autowired Prioridades prioridades;
    private final List<String> tiempos = new ArrayList<>();
    private void mide(String que, Runnable r) {
        System.gc(); var pozos = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getType() == java.lang.management.MemoryType.HEAP).toList(); pozos.forEach(java.lang.management.MemoryPoolMXBean::resetPeakUsage); long a = System.nanoTime(); String mal = ""; try { r.run(); } catch (Throwable e) { mal = " FALLÓ " + e; }
        tiempos.add("%s: %d ms, pico %d MB%s".formatted(que, (System.nanoTime() - a) / 1_000_000, pozos.stream().mapToLong(p -> p.getPeakUsage().getUsed()).sum() >> 20, mal));
    }
    @Test void mide() {
        Espejo21 listo = org.mockito.Mockito.mock(Espejo21.class); org.mockito.Mockito.when(listo.listo(any())).thenReturn(true);
        for (String v : System.getenv("VOLUMEN").split(",")) {
            int n = Integer.parseInt(v); limpiar(); jdbc.execute("truncate espejo21, cartera"); var hoy = java.sql.Timestamp.from(reloj.t);
            jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) select 'Member', 'm' || i, jsonb_build_object('MemberKey', 'm' || i, 'MemberFullName', 'Persona ' || chr(64 + i) || ' Ficticia', 'MemberPhone', '77700000' || (10 + i), 'MemberStatus', 'Active'), ? from generate_series(1, 20) i", hoy);
            jdbc.update("insert into espejo21(tipo, llave, datos, visto_en) select 'Property', 'GI-' || i, jsonb_build_object('ListingKey', 'GI-' || i, 'StandardStatus', 'Active', 'OperationType', 'ForSale', 'PropertySubType', 'Single Family Residence', 'SubdivisionName', 'Burgos', 'City', 'Temixco', 'ListPrice', 2000000 + i * 1000, 'ListPriceCurrency', 'MXN', 'PublicRemarks', repeat('Texto ', 200), 'ListAgentKey', 'm' || (1 + i % 20), 'ListAgentFullName', 'x') , ? from generate_series(1, 120) i", hoy);
            jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) select 'Lead', 'l' || i, jsonb_build_object('LeadKey', 'l' || i, 'FirstName', 'Cliente', 'LastName', 'Num ' || i, 'Phones', jsonb_build_array(jsonb_build_object('number', '+52777' || lpad(i::text, 7, '0'), 'isPrimary', true)), 'Emails', '[]'::jsonb, 'Stage', (array['Nuevo','Contactado','Calificado','Cerrado Perdido'])[1 + i % 4], 'AssignedMemberKey', 'm' || (1 + i % 20), 'ContactMedium', 'WhatsApp', 'InterestListingKey', 'GI-' || (1 + i % 120), 'OriginalEntryTimestamp', (?::timestamptz - i * interval '20 minutes'), 'PrivateRemarks', repeat('nota ', 60)), ?, ? from generate_series(1, ?) i", hoy, hoy, hoy, n);
            jdbc.update("insert into espejo21(tipo, llave, datos, modificado, visto_en) select 'Client', 'c' || i, jsonb_build_object('ClientKey', 'c' || i, 'PrimaryMemberKey', 'm' || (1 + i % 20), 'Phones', jsonb_build_array(jsonb_build_object('number', '777' || lpad(i::text, 7, '0')))), ?, ? from generate_series(1, ?) i", hoy, hoy, n); jdbc.execute("analyze");
            tiempos.add("== " + n); mide("Pasar todo por primera vez", () -> aplicador.aplicar(listo)); assertThat(leads.count()).isEqualTo(n); jdbc.execute("analyze"); mide("Volver a pasarlo sin cambios", () -> aplicador.aplicar(listo));
            jdbc.update("update asignacion_control set valor = '2026-12-01T00:00:00Z' where clave = 'sombra_desde'"); mide("Comparar el reparto", () -> supervision.revisar()); mide("Prioridades", () -> prioridades.lista()); mide("Calidad", () -> calidad.revisar("x")); mide("Coincidencias pendientes", () -> coincidencias.pendientes(false, null));
            mide("Prospectos vivos", () -> leads.vivos(false, org.springframework.data.domain.PageRequest.of(0, 500))); mide("Directorio completo", () -> leads.recientes(false, org.springframework.data.domain.PageRequest.of(0, 5000))); mide("Reparto", () -> motor.vuelta());
        }
        System.out.println("VOLUMEN " + String.join("\nVOLUMEN ", tiempos));
        assertThat(tiempos).noneMatch(x -> x.contains("FALLÓ"));
    }
}
