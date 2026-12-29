package com.jlprime.api.web;

import com.jlprime.api.modelo.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Quién es quién alrededor de un prospecto. Cada relación por separado, porque pueden ser personas distintas; lo que no consta viene vacío. */
@RestController @RequestMapping("/api/v1/leads/{id}/relaciones")
public class RelacionesApi {
    private static final String NOMBRE = "(select m.datos->>'MemberFullName' from espejo21 m where m.tipo = 'Member' and m.llave = ";
    private final Api api; private final JdbcTemplate jdbc; private final Repos.Clientes clientes;
    public RelacionesApi(Api api, JdbcTemplate jdbc, Repos.Clientes clientes) { this.api = api; this.jdbc = jdbc; this.clientes = clientes; }

    @Transactional(readOnly = true) @GetMapping public Map<String, Object> ver(@PathVariable Long id, @AuthenticationPrincipal Usuario u) {
        Lead l = api.mio(id, u); Cliente c = clientes.findById(l.clienteId).orElseThrow(); var m = new LinkedHashMap<String, Object>(); String tel = c.prueba || c.telefono == null ? null : c.telefono.substring(Math.max(0, c.telefono.length() - 10));
        var suyo = l.externoId == null ? null : jdbc.queryForList("select " + NOMBRE + "e.datos->>'AssignedMemberKey') asesora, nullif(e.datos->>'ContactMedium', '') medio, e.datos->>'OriginalEntryTimestamp' entro, e.modificado from espejo21 e where e.tipo = 'Lead' and e.retirado_en is null and e.llave = ?", l.externoId).stream().findFirst().orElse(null);
        // Un teléfono puede ser de varios clientes: si no coinciden, se dicen todas y no se elige una.
        var fichas = tel == null ? List.<Map<String, Object>>of() : jdbc.queryForList("select " + NOMBRE + "e.datos->>'PrimaryMemberKey') asesora, e.datos->>'OriginalEntryTimestamp' alta from espejo21 e where e.tipo = 'Client' and e.retirado_en is null and telefonos21(e.datos) @> array[?]::text[] order by 2", tel);
        m.put("en21", suyo != null); m.put("asesora_prospecto", suyo == null ? null : suyo.get("asesora")); m.put("medio", suyo == null ? null : suyo.get("medio")); m.put("entro", suyo == null ? null : suyo.get("entro")); m.put("movimiento", suyo == null ? null : suyo.get("modificado"));
        m.put("es_cliente", !fichas.isEmpty()); m.put("cliente_desde", fichas.isEmpty() ? null : fichas.getFirst().get("alta")); m.put("asesoras_cliente", fichas.stream().map(f -> f.get("asesora")).filter(Objects::nonNull).distinct().toList());
        m.put("captadora", l.propiedadId == null ? null : jdbc.queryForList("select a.nombre from propiedad p join asesor a on a.id = p.captador_id where p.id = ?", String.class, l.propiedadId).stream().findFirst().orElse(null)); m.put("propiedad_estado", l.propiedadId == null ? null : jdbc.queryForObject("select estado from propiedad where id = ?", String.class, l.propiedadId));
        // Solo consta lo que se contestó desde Salvia: 21Online no informa de su Bandeja.
        m.put("contesto", jdbc.queryForList("select x.nombre quien, s.en from mensaje s join usuario x on x.id = s.usuario_id where s.lead_id = ? and s.autor = 'PERSONA' order by s.en desc, s.id desc limit 1", id).stream().findFirst().orElse(null));
        // A un asesor solo se le muestran las que lleva él.
        String yo = !u.rol.equals("ASESOR") ? null : jdbc.queryForList("select coalesce(externo_id, '') from asesor where id = ?", String.class, u.asesorId).stream().findFirst().orElse("");
        m.put("otras", tel == null ? List.of() : jdbc.queryForList("select x.id ficha, e.datos->>'InterestListingKey' propiedad, e.datos->>'Stage' etapa, e.datos->>'OriginalEntryTimestamp' entro, nullif(e.datos->>'ContactMedium', '') medio, " + NOMBRE + "e.datos->>'AssignedMemberKey') asesora from espejo21 e left join lead x on x.externo_id = e.llave where e.tipo = 'Lead' and e.retirado_en is null and telefonos21(e.datos) @> array[?]::text[] and e.llave is distinct from ? and (?::text is null or e.datos->>'AssignedMemberKey' = ?) order by 4 desc nulls last limit 20", tel, l.externoId, yo, yo)); return m;
    }
}
