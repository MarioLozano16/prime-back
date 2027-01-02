package com.jlprime.api.asistente;

import java.util.*;

/** Todo lo que se puede permitir en el asistente interno. Lo que no está aquí no existe, y lo que nadie permitió está negado. */
public final class Permisos {
    private Permisos() { }
    public record Permiso(String clave, String grupo, String nombre, String nota) { }
    public static final Map<String, Permiso> TODOS = new LinkedHashMap<>();
    private static void grupo(String prefijo, String nombre, String... xs) { for (int i = 0; i < xs.length; i += 2) { String[] n = xs[i + 1].split("\\|"); TODOS.put(prefijo + "." + xs[i], new Permiso(prefijo + "." + xs[i], nombre, n[0], n.length > 1 ? n[1] : null)); } }
    static {
        grupo("inventario", "Inventario", "publicadas", "Propiedades publicadas", "no_publicadas", "Propiedades sin publicar", "exclusivas", "Exclusivas", "opciones", "Opciones (sin exclusiva)", "retiradas", "Apartadas, vendidas y retiradas", "precios", "Precios", "historial_precios", "Historial de precios",
            "fotos", "Fotografías", "enlaces", "Enlaces públicos", "claves", "Clave GI verificada y enlace de WhatsApp", "direccion", "Dirección completa", "captacion", "Datos internos de captación", "comisiones", "Comisiones|21Online no las entrega: se contesta que no hay dato", "propietarios", "Propietarios|21Online no los entrega: se contesta que no hay dato");
        grupo("asesores", "Asesores", "directorio", "Directorio", "captadores", "Quién captó cada propiedad", "telefono", "Teléfono y correo de asesores", "guardias", "Guardias de todos", "guardias_propias", "Sus guardias", "captaciones_propias", "Sus captaciones", "disponibilidad", "Disponibilidad", "productividad_propia", "Su productividad", "productividad_general", "Productividad de todos");
        grupo("clientes", "Clientes y citas", "propios", "Sus clientes", "equipo", "Clientes de su equipo|Salvia todavía no tiene equipos: solo ve los suyos", "oficina", "Clientes de toda la oficina", "prospectos_propios", "Sus prospectos", "historial", "Historial del prospecto", "citas_propias", "Sus citas", "citas_equipo", "Citas de todos");
        grupo("documentos", "Documentación", "generales", "Manuales generales", "comerciales", "Material comercial", "reglamentos", "Reglamentos", "administrativos", "Procedimientos administrativos", "restringidos", "Documentación restringida");
        grupo("ia", "Inteligencia artificial", "generales", "Preguntas generales", "inmobiliarias", "Preguntas inmobiliarias", "textos", "Redactar textos", "analisis", "Análisis", "comparaciones", "Comparaciones", "contenido", "Contenido comercial", "imagenes", "Leer imágenes|Preparado, todavía sin activar", "audios", "Notas de voz", "documentos", "Leer documentos|Preparado, todavía sin activar");
        grupo("reportes", "Reportes", "personales", "Personales", "equipo", "De su equipo|Salvia todavía no tiene equipos", "oficina", "De la oficina", "direccion", "De Dirección", "financieros", "Financieros|Salvia todavía no tiene datos financieros");
        grupo("acciones", "Solicitudes", "solicitudes", "Registrar solicitudes y recordatorios|Solo se anotan: no cambian guardias, clientes ni 21Online");
        grupo("admin", "Administración", "accesos", "Consultar accesos", "permisos", "Consultar permisos", "conocimiento", "Consultar toda la base de conocimiento", "instrucciones", "Consultar instrucciones", "auditoria", "Consultar auditoría", "costos", "Consultar costos", "limites", "Consultar límites");
    }
    /** Del rol, más lo que se le dio a la persona, menos lo que se le negó. Negar siempre gana. */
    public static Set<String> efectivos(Collection<String> rol, Map<String, Boolean> suyos) {
        Set<String> r = new TreeSet<>(rol.contains("*") ? TODOS.keySet() : rol); suyos.forEach((k, si) -> { if (Boolean.TRUE.equals(si)) r.add(k); });
        suyos.forEach((k, si) -> { if (!Boolean.TRUE.equals(si)) r.remove(k); }); r.retainAll(TODOS.keySet()); return r;
    }
    public static String huella(Set<String> permisos) { return Integer.toHexString(new TreeSet<>(permisos).toString().hashCode()); }
    static void validar(Collection<String> claves) { for (String k : claves) if (!k.equals("*") && !TODOS.containsKey(k)) throw new IllegalArgumentException("El permiso «" + k + "» no existe"); }
}
