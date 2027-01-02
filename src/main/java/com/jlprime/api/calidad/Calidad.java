package com.jlprime.api.calidad;

import com.jlprime.api.modelo.Propiedad;
import com.jlprime.api.piloto.Recomendador;
import com.jlprime.api.reparto.Reloj;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Encuentra datos que conviene revisar y lleva la cuenta de cada uno. No corrige, no une y no borra nada de lo que revisa. */
@Component
public class Calidad {
    private record Hallazgo(String registro, String titulo, String evidencia, Long ficha) { }
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final Reloj reloj; private final ObjectMapper json; private final AtomicBoolean corriendo = new AtomicBoolean();
    public Calidad(JdbcTemplate jdbc, TransactionTemplate tx, Reloj reloj, ObjectMapper json) { this.jdbc = jdbc; this.tx = tx; this.reloj = reloj; this.json = json; }

    /** Cada regla por separado: si una falla o le falta información, sus casos se quedan como estaban y las demás siguen. */
    public void revisar(String quien) {
        if (!corriendo.compareAndSet(false, true)) throw new IllegalStateException("Ya se está revisando. Espera un momento");
        try {
            Set<String> leidos = new HashSet<>(jdbc.queryForList("select distinct tipo from espejo21 where retirado_en is null", String.class)); List<String> no = new ArrayList<>(); int nuevas = 0, cerradas = 0;
            for (Regla r : Regla.TODAS) {
                if (!leidos.containsAll(r.necesita())) { no.add(r.titulo()); continue; }
                try { int[] n = tx.execute(t -> una(r)); nuevas += n[0]; cerradas += n[1]; }
                catch (RuntimeException e) { no.add(r.titulo()); LoggerFactory.getLogger(Calidad.class).warn("Calidad, {}: {}", r.id(), e.getClass().getSimpleName()); }
            }
            // Lo que 21Online borró tampoco se conserva aquí con nombre.
            jdbc.update("update calidad_incidencia c set titulo = 'Registro retirado de 21Online', evidencia = 'Ya no está en 21Online' from espejo21 e where c.categoria in ('CLIENTE','PROSPECTO') and e.tipo = case c.categoria when 'CLIENTE' then 'Client' else 'Lead' end and e.llave = c.registro and e.retirado_en is not null and c.titulo <> 'Registro retirado de 21Online'");
            jdbc.update("insert into calidad_revision(en, quien, nuevas, cerradas, sin_revisar) values (?, ?, ?, ?, ?)", ahora(), quien, nuevas, cerradas, no.isEmpty() ? null : String.join(", ", no));
        } finally { corriendo.set(false); }
    }
    public record Abierta(String que, String categoria, String prioridad, long total, String explicacion, String accion, List<String> ejemplos) { }
    /** Lo que sigue por revisar, agrupado por regla y con hasta cinco ejemplos. categoria vacía: todas. */
    public List<Abierta> abiertas(String categoria) {
        return jdbc.query("select regla, categoria, prioridad, count(*), (array_agg(titulo || ': ' || evidencia order by desde desc, id))[1:5] from calidad_incidencia where estado in ('POR_REVISAR','EN_REVISION') and (? = '' or categoria = ?) group by 1, 2, 3 order by case prioridad when 'ALTA' then 0 when 'MEDIA' then 1 else 2 end, 4 desc",
            (r, i) -> { Regla x = Regla.POR_ID.get(r.getString(1)); return new Abierta(x == null ? "Revisión anterior" : x.titulo(), r.getString(2), r.getString(3), r.getLong(4), x == null ? "" : x.explicacion(), x == null ? "" : x.accion(), List.of((String[]) r.getArray(5).getArray())); }, categoria, categoria);
    }
    /** Cuándo se revisó por última vez; null si nunca. */
    public Instant revisada() { Timestamp t = jdbc.queryForObject("select max(en) from calidad_revision", Timestamp.class); return t == null ? null : t.toInstant(); }
    private Timestamp ahora() { return Timestamp.from(reloj.ahora()); }

    private int[] una(Regla r) {
        jdbc.query("select pg_advisory_xact_lock(hashtext('calidad'))", x -> { });      // dos copias de la app no se pisan
        String xs = json.writeValueAsString(jdbc.query(r.sql().replace(":hoy", reloj.mx().toLocalDate().toString()), (f, i) -> {
            if (r.impide() != null) { Propiedad p = new Propiedad(); p.fichaUrl = "https://"; p.operacion = f.getString("operacion"); p.precio = f.getBigDecimal("precio"); p.moneda = f.getString("moneda"); p.titulo = f.getString("texto"); if (!r.impide().equals(Recomendador.impedimento(p))) return null; }
            return new Hallazgo(f.getString("registro"), f.getString("titulo"), f.getString("evidencia"), f.getObject("ficha", Long.class));
        }).stream().filter(Objects::nonNull).toList());
        // Lo resuelto que sigue o vuelve se abre otra vez; «no es problema» solo si cambió la evidencia.
        int nuevas = jdbc.queryForObject("with x as (select distinct on (registro) * from jsonb_to_recordset(?::jsonb) t(registro text, titulo text, evidencia text, ficha bigint) order by registro), era as (select id, registro, estado from calidad_incidencia where regla = ?), "
            + "u as (insert into calidad_incidencia as c (regla, registro, categoria, prioridad, titulo, evidencia, huella, ficha, desde) select ?, registro, ?, ?, titulo, evidencia, md5(evidencia), ficha, ? from x on conflict (regla, registro) do update set titulo = excluded.titulo, evidencia = excluded.evidencia, huella = excluded.huella, ficha = excluded.ficha, prioridad = excluded.prioridad, "
            + "estado = case when c.estado = 'RESUELTA' or c.estado = 'NO_ES_PROBLEMA' and c.huella <> excluded.huella then 'POR_REVISAR' else c.estado end, desde = case when c.estado = 'RESUELTA' then excluded.desde else c.desde end, resuelta_en = null "
            + "where c.estado = 'RESUELTA' or (c.titulo, c.evidencia, c.ficha, c.prioridad) is distinct from (excluded.titulo, excluded.evidencia, excluded.ficha, excluded.prioridad) returning c.id, c.registro, c.estado), "
            + "h as (insert into calidad_cambio(incidencia_id, antes, despues, nota, quien, en) select u.id, era.estado, u.estado, case era.estado when 'RESUELTA' then 'El dato sigue igual o volvió a fallar' else 'Cambió la evidencia' end, 'Salvia', ? from u join era using (registro) where era.estado <> u.estado) "
            + "select count(*) from u left join era using (registro) where era.estado is distinct from u.estado", Integer.class, xs, r.id(), r.id(), r.categoria(), r.prioridad(), ahora(), ahora());
        int cerradas = jdbc.update("with era as (select id, estado from calidad_incidencia where regla = ? and estado in ('POR_REVISAR','EN_REVISION') and registro not in (select registro from jsonb_to_recordset(?::jsonb) t(registro text))), u as (update calidad_incidencia c set estado = 'RESUELTA', resuelta_en = ? from era where c.id = era.id) "
            + "insert into calidad_cambio(incidencia_id, antes, despues, nota, quien, en) select id, estado, 'RESUELTA', 'Ya no se detecta: se corrigió o el registro dejó de estar activo', 'Salvia', ? from era", r.id(), xs, ahora(), ahora());
        // La causa y la asesora se vuelven a mirar siempre: pueden cambiar aunque la evidencia sea la misma.
        jdbc.update("update calidad_incidencia c set causa = x.causa, asesora = x.asesora, comprobada_en = ? from (select i.id, " + Causa.cual(r.id()) + " causa, coalesce(e.datos->>'PrimaryMemberKey', e.datos->>'AssignedMemberKey', e.datos->>'ListAgentKey', a.externo_id, case when i.regla = 'ASESOR_BAJA_CON_PROSPECTOS' then i.registro end) asesora from calidad_incidencia i left join espejo21 e on e.tipo = case i.categoria when 'CLIENTE' then 'Client' when 'PROSPECTO' then 'Lead' when 'PROPIEDAD' then 'Property' end and e.llave = regexp_replace(i.registro, '--\\d+$', '') "
            + "left join asesor a on a.id = case i.categoria when 'ASESOR' then i.ficha when 'PROPIEDAD' then (select captador_id from propiedad where id = i.ficha) end where i.regla = ? and i.estado <> 'RESUELTA') x where c.id = x.id", ahora(), r.id());
        return new int[]{nuevas, cerradas};
    }
}
