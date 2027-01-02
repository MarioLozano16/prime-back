package com.jlprime.api.c21;

import com.jlprime.api.Config;
import com.jlprime.api.bot.Coordinador;
import com.jlprime.api.modelo.*;
import com.jlprime.api.reparto.Datos;
import com.jlprime.api.web.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.*;
import java.util.stream.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;

/** Pasa el espejo de 21Online a Salvia: asesores, propiedades con su captador, quién atiende a cada cliente y prospectos. No borra, no reparte y no escribe a nadie. */
@Component
public class Aplicador21 {
    private static final Logger LOG = LoggerFactory.getLogger(Aplicador21.class);
    private static final Map<String, String> ESTADOS = Map.of("Active", "activo", "Active Under Contract", "apartada", "Pending", "pendiente"), OPERACION = Map.of("ForSale", "Venta", "ForLease", "Renta");
    public static final Map<String, String> TIPOS = Map.of("Single Family Residence", "Casa", "Condominium", "Casa en condominio", "Apartment", "Departamento", "Unimproved Land", "Terreno", "Office", "Oficina", "Retail", "Local comercial", "Business", "Negocio", "Ranch", "Rancho", "Duplex", "Dúplex", "Mixed Use", "Uso mixto");
    private static final Pattern FOTO = Pattern.compile("/properties/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})/"), CAJONES = Pattern.compile("Estacionamientos: (\\d+)\\.");
    private final Espejo21 espejo; private final Importador importador; private final Prospectos21 prospectos; private final Cloudinary fotos; private final Repos.Asesores asesores; private final Repos.Propiedades propiedades; private final Repos.Leads leads; private final Datos d; private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final String oficina; private final Cupo21 cupo;
    private final ObjectMapper json = new ObjectMapper(); private final Map<String, String> resultado = Collections.synchronizedMap(new LinkedHashMap<>());
    public Aplicador21(Espejo21 espejo, Importador importador, Prospectos21 prospectos, Cloudinary fotos, Repos.Asesores asesores, Repos.Propiedades propiedades, Repos.Leads leads, Datos d, JdbcTemplate jdbc, TransactionTemplate tx, Config cfg, Cupo21 cupo) { this.cupo = cupo;
        this.espejo = espejo; this.importador = importador; this.prospectos = prospectos; this.fotos = fotos; this.asesores = asesores; this.propiedades = propiedades; this.leads = leads; this.d = d; this.jdbc = jdbc; this.tx = tx; this.oficina = cfg.c21().officeId();
    }
    /** Lo que quedó de cada parte, para Ajustes. */
    public Map<String, String> estado() { synchronized (resultado) { return new LinkedHashMap<>(resultado); } }

    public void vuelta() { vigilar(); if (espejo.pendiente()) aplicar(espejo); }
    /** Un solo aviso abierto mientras dure; se quita solo. No es urgente: no manda mensajes a nadie. */
    void vigilar() {
        Cupo21.Uso u = cupo.uso(); boolean poco = u.nivel().desde(Cupo21.Nivel.RESERVA); if (!poco) d.resolver("CUPO_21"); else avisa("CUPO_21", "Va usado el " + u.porciento() + " % de las consultas del mes a 21Online. Salvia ya lee menos seguido y cuida primero prospectos y propiedades.");
        List<String> mal = jdbc.queryForList("select case tipo when 'Office' then 'la oficina' when 'Member' then 'el equipo' when 'Property' then 'las propiedades' when 'Client' then 'los clientes' else 'los prospectos' end || case when sospecha_en is not null then ': faltaron ' || sospecha_faltan || ' en una lectura' else ': ' || falla end from espejo21_estado where sospecha_en is not null or fallas_seguidas >= 4 order by tipo", String.class);
        if (mal.isEmpty()) d.resolver("LECTURA_21"); else avisa("LECTURA_21", "La lectura de 21Online necesita revisión en " + String.join("; ", mal) + ". Lo último que se leyó bien sigue vigente.");
    }
    private void avisa(String tipo, String texto) { if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from alerta where lead_id is null and tipo = ? and not resuelta)", Boolean.class, tipo))) d.aviso(tipo, texto); }
    /** Los asesores van primero: lo demás se une por su identificador. Si una parte falla, las otras siguen. */
    public synchronized void aplicar(Espejo21 e) {
        if (!e.listo("Member") || !parte("Asesores", this::personas)) return;
        e.aplicada("Member");
        if (e.listo("Property") && parte("Propiedades", this::inventario)) e.aplicada("Property");
        if (e.listo("Lead") && parte("Prospectos", this::casos)) e.aplicada("Lead");
        if (e.listo("Client") && e.listo("Lead") && parte("Clientes con asesor", this::cartera)) e.aplicada("Client");
    }
    private boolean parte(String cual, Supplier<String> hace) {
        String r; boolean bien = true; try { r = hace.get(); } catch (RuntimeException x) { bien = false; r = "No se aplicó: " + (x instanceof Cliente21.Error || x instanceof IllegalArgumentException ? x.getMessage() : x.getClass().getSimpleName()); }
        if (!r.equals(resultado.put(cual, r))) { if (bien) LOG.info("De 21Online a Salvia, {}: {}", cual, r); else LOG.warn("De 21Online a Salvia, {}: {}", cual, r); }
        String aviso = "APLICAR_21_" + Importador.llano(cual).split(" ")[0].toUpperCase(); if (bien) d.resolver(aviso); else avisa(aviso, cual + ": lo leído de 21Online no se pudo pasar a Salvia. " + r); return bien;
    }

    /** Se reconoce por su identificador; la primera vez, por teléfono, correo o nombre si solo hay uno. Quien es nuevo entra apagado y quien causó baja se apaga; a nadie se le enciende. */
    private String personas() {
        return tx.execute(t -> {
            d.cerrojo(); List<Asesor> gente = new ArrayList<>(asesores.findAll().stream().filter(a -> !a.prueba).toList()); int nuevos = 0, bajas = 0, activos = 0; Set<String> vigentes = new HashSet<>();
            for (JsonNode m : filas("Member")) {
                if (!v(m, "MemberStatus").equals("Active")) continue; String k = v(m, "MemberKey"), nombre = v(m, "MemberFullName").replaceAll("\\s+", " ").strip(), tel = Coordinador.telefono(v(m, "MemberPhone")); vigentes.add(k); activos++;
                Set<String> correos = Stream.of("MemberEmail", "MemberAccountEmail").map(c -> v(m, c).toLowerCase()).filter(c -> !c.isEmpty()).collect(Collectors.toCollection(LinkedHashSet::new));
                Asesor a = gente.stream().filter(x -> k.equals(x.externoId)).findFirst().orElse(null);
                if (a == null) { var son = gente.stream().filter(x -> x.externoId == null && (tel != null && tel.equals(x.telefono) || x.correo != null && correos.contains(x.correo.toLowerCase()) || Importador.llano(x.nombre).equals(Importador.llano(nombre)))).toList(); if (son.size() > 1) throw new Cliente21.Error("Una persona coincide con dos asesores: hay que revisarlo a mano"); a = son.isEmpty() ? null : son.getFirst(); }
                if (a == null) { if (nombre.isEmpty()) continue; a = new Asesor(); a.estado = "APAGADO"; a.recibe = false; gente.add(a); nuevos++; }
                Asesor este = a; a.externoId = k; if (!nombre.isEmpty()) a.nombre = nombre.substring(0, Math.min(120, nombre.length()));
                if (tel != null && gente.stream().noneMatch(x -> x != este && tel.equals(x.telefono))) a.telefono = tel;
                if (!correos.isEmpty() && (a.correo == null || !correos.contains(a.correo.toLowerCase()))) a.correo = correos.iterator().next(); if (!v(m, "JobTitle").isEmpty()) a.puesto = v(m, "JobTitle"); a.leidoEn = d.reloj.ahora(); asesores.saveAndFlush(a);
            }
            long encendidos = gente.stream().filter(a -> a.externoId != null && !a.estado.equals("APAGADO")).count(); if (activos * 2L < encendidos) throw new Cliente21.Error("21Online solo da " + activos + " asesores activos y aquí hay " + encendidos + ": no se apaga a nadie");
            for (Asesor a : gente) if (a.externoId != null && !vigentes.contains(a.externoId) && (a.recibe || !a.estado.equals("APAGADO"))) { a.estado = "APAGADO"; a.recibe = false; asesores.save(a); d.auditar(null, "ASESOR_BAJA", a.nombre, "Ya no está activo en 21Online"); d.aviso("ASESOR_BAJA", a.nombre + " ya no aparece activo en 21Online: Salvia dejó de proponerle clientes. Si es un error, enciéndanlo otra vez en Equipo."); bajas++; }
            long sueltos = gente.stream().filter(a -> a.externoId == null).count(); return activos + " activos, " + nuevos + " nuevos, " + bajas + " bajas, " + sueltos + " que no están en 21Online";
        });
    }

    /** La clave que da 21Online es la nuestra sin el número de oficina. Lo que la API no trae (tipo como lo nombra la oficina y cajones) se conserva. */
    private String inventario() {
        Instant inicio = d.reloj.ahora(); Map<String, Propiedad> nuestras = new HashMap<>(); for (Propiedad p : propiedades.findAll()) if (!p.prueba) nuestras.merge(p.clave.replaceAll("--\\d+$", "").toLowerCase(), p, (a, b) -> a.estado.equals("ACTIVA") ? a : b);
        List<Map<String, String>> fs = new ArrayList<>(); Map<String, JsonNode> por = new HashMap<>(); int unidas = 0;
        for (JsonNode x : filas("Property")) {
            String k = v(x, "ListingKey"); Propiedad p = nuestras.get(k.toLowerCase()); if (p != null) unidas++; Matcher foto = FOTO.matcher(x.path("Media").toString()), cajones = CAJONES.matcher(p == null ? "" : p.caracteristicas); String id = p != null && p.origenId != null ? p.origenId : foto.find() ? foto.group(1) : k;
            Map<String, String> f = new HashMap<>(); f.put("id", id); f.put("clave", p != null ? p.clave : k.matches("\\d+") ? k + "--" + oficina : k); String en21 = v(x, "StandardStatus"); f.put("estado", en21.isEmpty() ? "" : ESTADOS.getOrDefault(en21, en21.equals("Closed") ? "cerrado" : "cancelado")); f.put("operación", OPERACION.getOrDefault(v(x, "OperationType"), ""));
            f.put("tipo", p != null ? p.tipo : TIPOS.getOrDefault(v(x, "PropertySubType"), v(x, "PropertySubType"))); f.put("subtipo", ""); f.put("colonia", v(x, "SubdivisionName")); f.put("municipio / ciudad", v(x, "City")); f.put("precio", n(x, "ListPrice")); f.put("moneda", v(x, "ListPriceCurrency"));
            f.put("recámaras", n(x, "BedroomsTotal")); f.put("baños", n(x, "BathroomsFull")); f.put("medios baños", n(x, "BathroomsHalf")); f.put("m² construcción", n(x, "LivingArea")); f.put("m² terreno", n(x, "LotSizeArea")); f.put("estacionamientos", cajones.find() ? cajones.group(1) : "");
            f.put("asesor", v(x, "ListAgentFullName")); f.put("asesor id", v(x, "ListAgentKey")); fs.add(f); por.put(id, x);
        }
        long activas = nuestras.values().stream().filter(p -> p.estado.equals("ACTIVA") && p.origenId != null).count(); if (unidas * 2 < activas) throw new Cliente21.Error("Solo coinciden " + unidas + " propiedades y aquí hay " + activas + " activas");
        // Si de golpe casi todas vienen sin precio o sin captador, falló la respuesta: aplicarla ocultaría precios y mandaría todo a la guardia.
        for (var c : Map.of("precio", List.of("precio"), "moneda", List.of("moneda"), "captador", List.of("asesor", "asesor id")).entrySet()) { long sin = fs.stream().filter(f -> c.getValue().stream().allMatch(k -> f.get(k).isEmpty())).count(); if (fs.size() >= 10 && sin * 2 > fs.size()) throw new Cliente21.Error(sin + " de " + fs.size() + " propiedades llegaron sin " + c.getKey() + ": se conserva lo anterior"); }
        var plan = importador.revisar(fs); if (plan.cuenta().get("NUEVA") + plan.cuenta().get("CAMBIA") > 0) importador.aplicar(fs, null, "API", inicio, null); else importador.anotar("API", inicio, true, "Sin cambios");
        int[] c = tx.execute(t -> {
            d.cerrojo(); int textos = 0, fuera = 0;
            for (Propiedad p : propiedades.findAll()) {
                if (p.prueba || p.origenId == null) continue; JsonNode x = por.get(p.origenId);
                if (x == null) { if (p.estado.equals("ACTIVA")) { p.estado = "PENDIENTE"; p.actualizadaEn = d.reloj.ahora(); propiedades.save(p); fuera++; } continue; }        // ya no está publicada: deja de ofrecerse, sin borrarse
                String s = Portal.limpio(v(x, "PublicRemarks")); s = s.substring(0, Math.min(4000, s.length())); if (!s.isEmpty() && !s.equals(p.descripcion)) { p.descripcion = s; propiedades.save(p); textos++; }
                List<String> us = new ArrayList<>(); x.path("Media").forEach(m -> { String u = v(m, "MediaURL"); if (v(m, "MediaCategory").matches("(?i)|photo") && u.startsWith("https://") && u.matches("(?i).*\\.(jpe?g|png|webp)(\\?.*)?") && !us.contains(u)) us.add(u); }); fotos.oficiales(p.id, us);      // los planos no son fotos
            }
            return new int[]{textos, fuera};
        });
        espejo.rechazados("Property", plan.cuenta().get("ERROR")); Integer sin = jdbc.queryForObject("select count(*) from propiedad where not prueba and estado = 'ACTIVA' and captador_id is null", Integer.class);
        return fs.size() + " en 21Online, " + unidas + " ya estaban, " + plan.cuenta() + ", " + c[0] + " descripciones, " + c[1] + " retiradas, " + sin + " activas sin captador en el equipo" + motivos(plan);
    }
    private static String motivos(Importador.Plan p) { var m = p.filas().stream().filter(r -> r.accion().equals("ERROR")).collect(Collectors.groupingBy(Importador.Renglon::motivo, TreeMap::new, Collectors.counting())); return m.isEmpty() ? "" : ". No entran: " + m; }

    /** Los mismos pasos que el CSV del Pipeline: un caso abierto por cliente y se respeta lo que ya se trabaja aquí. */
    private String casos() {
        return tx.execute(t -> {
            d.cerrojo(); List<Asesor> gente = asesores.findAll().stream().filter(a -> !a.prueba).toList(); Map<String, String> nombres = new HashMap<>(); filas("Member").forEach(m -> nombres.put(v(m, "MemberKey"), v(m, "MemberFullName"))); gente.stream().filter(a -> a.externoId != null).forEach(a -> nombres.put(a.externoId, a.nombre));
            Map<String, Lead> ya = new HashMap<>(); for (Lead l : leads.findAll()) if (l.externoId != null) ya.put(l.externoId, l); List<JsonNode> xs = filas("Lead"); long unidos = xs.stream().filter(x -> ya.containsKey(v(x, "LeadKey"))).count();
            if (unidos * 2 < ya.size()) throw new Cliente21.Error("Solo coinciden " + unidos + " de los " + ya.size() + " prospectos ya importados: se duplicarían");
            List<Map<String, String>> fs = new ArrayList<>();
            for (JsonNode x : xs) {
                Lead l = ya.get(v(x, "LeadKey")); Map<String, String> f = new HashMap<>(); String medio = v(x, "ContactMedium"), etapa = v(x, "Stage"), creado = v(x, "OriginalEntryTimestamp"), nombre = (v(x, "FirstName") + " " + v(x, "LastName")).strip();
                f.put("id", v(x, "LeadKey")); f.put("name", nombre.isEmpty() ? v(x, "LegalName") : nombre); f.put("phone", telefonos(x).findFirst().orElse("")); f.put("email", x.path("Emails").isEmpty() ? "" : correo(x)); f.put("stage", etapa.isEmpty() ? "Nuevo" : etapa);
                f.put("assigned user", nombres.getOrDefault(v(x, "AssignedMemberKey"), "")); f.put("created at", creado); f.put("source", medio.equals("Otro") ? "" : medio); f.put("last follow-up", l == null || l.seguimientoEn == null ? "" : l.seguimientoEn.toString()); f.put("last stage moved", movida(l, x, etapa, creado)); fs.add(f);
            }
            Map<String, Long> c = prospectos.plan(fs, gente, true).stream().collect(Collectors.groupingBy(Directorio.Renglon::accion, TreeMap::new, Collectors.counting())); leads.flush();
            if (c.getOrDefault("ERROR", 0L) == 0) d.resolver("PROSPECTOS_21"); else avisa("PROSPECTOS_21", "Hay prospectos de 21Online que Salvia no pudo leer (" + c.get("ERROR") + "): traen una etapa o una fecha que no conoce. El detalle está en Ajustes.");
            int casas = jdbc.update("update lead l set propiedad_id = p.id, propiedad_21 = p.id, version = l.version + 1 from espejo21 e join propiedad p on not p.prueba and lower(regexp_replace(p.clave, '--\\d+$', '')) = lower(e.datos->>'InterestListingKey') where e.tipo = 'Lead' and e.retirado_en is null and l.externo_id = e.llave and l.propiedad_21 is distinct from p.id and (l.propiedad_id is null or l.propiedad_id = l.propiedad_21)");
            Set<String> hay = xs.stream().map(x -> v(x, "LeadKey")).collect(Collectors.toSet()); return xs.size() + " en 21Online, " + unidos + " ya estaban, " + c + ", " + casas + " ligados a su propiedad, " + ya.keySet().stream().filter(k -> !hay.contains(k)).count() + " de aquí ya no están allá";
        });
    }

    /** La API no dice cuándo cambió la etapa: al notar el cambio se toma la última modificación, no la fecha de llegada. */
    private String movida(Lead l, JsonNode x, String etapa, String creado) { return l == null || l.etapaEn == null ? creado : l.etapa.equals(Prospectos21.etapa(etapa.isEmpty() ? "Nuevo" : etapa)) || v(x, "ModificationTimestamp").isEmpty() ? l.etapaEn.toString() : v(x, "ModificationTimestamp"); }

    /** Para el directorio y los reportes, no para repartir: quién atendía antes lo contesta Relaciones. De cada teléfono, quien lo atiende hoy: manda el prospecto abierto más reciente y, si no hay, el asesor principal del cliente. Reemplaza la lista completa. */
    private String cartera() {
        return tx.execute(t -> {
            d.cerrojo(); Map<String, Long> ids = asesores.findAll().stream().filter(a -> !a.prueba && a.externoId != null).collect(Collectors.toMap(a -> a.externoId, a -> a.id)), son = new HashMap<>(); int fuera = 0;
            for (String tipo : List.of("Client", "Lead")) for (JsonNode x : filas(tipo)) {
                if (tipo.equals("Lead") && v(x, "Stage").startsWith("Cerrado")) continue; String k = v(x, tipo.equals("Lead") ? "AssignedMemberKey" : "PrimaryMemberKey"); if (k.isEmpty()) continue; Long a = ids.get(k); if (a == null) { fuera++; continue; } telefonos(x).forEach(n -> son.put(n, a));
            }
            int antes = jdbc.queryForObject("select count(*) from cartera", Integer.class); if (son.size() * 2 < antes) throw new Cliente21.Error("Salen " + son.size() + " teléfonos y había " + antes);
            jdbc.update("delete from cartera"); Timestamp ya = Timestamp.from(d.reloj.ahora()); jdbc.batchUpdate("insert into cartera values (?, ?, ?)", son.entrySet().stream().map(e -> new Object[]{e.getKey(), e.getValue(), ya}).toList());
            return son.size() + " teléfonos con asesor; " + fuera + " registros son de alguien que ya no está en el equipo";
        });
    }

    private static final String[] DE_PERSONAS = {"LeadKey", "ClientKey", "FirstName", "LastName", "LegalName", "Phones", "Emails", "Stage", "AssignedMemberKey", "PrimaryMemberKey", "ContactMedium", "OriginalEntryTimestamp", "ModificationTimestamp"};
    /** De prospectos y clientes solo se trae lo que se usa: son miles y el servidor tiene poca memoria. */
    private List<JsonNode> filas(String tipo) {
        boolean muchos = tipo.equals("Lead") || tipo.equals("Client"); String que = muchos ? "(select jsonb_object_agg(z.key, z.value)::text from jsonb_each(datos) z where z.key = any(?))" : "datos::text";
        return jdbc.query("select " + que + " from espejo21 where tipo = ? and retirado_en is null order by modificado nulls first, llave", (r, i) -> json.readTree(Objects.requireNonNullElse(r.getString(1), "{}")), muchos ? new Object[]{DE_PERSONAS, tipo} : new Object[]{tipo});
    }
    private static Stream<String> telefonos(JsonNode x) { List<JsonNode> ts = new ArrayList<>(); x.path("Phones").forEach(ts::add); ts.sort(Comparator.comparing(y -> !y.path("isPrimary").asBoolean(false))); return ts.stream().map(y -> Coordinador.telefono(v(y, "number"))).filter(Objects::nonNull).distinct(); }
    /** El campo del correo no está documentado: se toma el valor que lo parece. */
    private static String correo(JsonNode x) { for (JsonNode e : x.path("Emails")) for (var p : e.properties()) if (p.getValue().asString("").contains("@")) return p.getValue().asString(""); return ""; }
    private static String v(JsonNode x, String k) { return x.path(k).asString("").strip(); }
    private static String n(JsonNode x, String k) { return x.path(k).isNumber() ? x.path(k).decimalValue().toPlainString() : v(x, k); }
}
