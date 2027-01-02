package com.jlprime.api.calidad;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Por qué pasa cada caso, quién lo arregla y con cuánta seguridad se sabe. No quita ninguno de la lista: un caso válido se ve como válido.
 * cuando: condición sobre la incidencia (i) y su registro en la copia de 21Online (e). Gana la primera de su regla que se cumpla.
 */
record Causa(String id, String regla, String origen, String certeza, String etiqueta, String quien, String porque, String legitimo, String donde, String cuando) {
    private static final String A = "INCONSISTENCIA_PRESENTE_EN_C21", B = "LIMITACION_API_C21", C = "ERROR_SINCRONIZACION_SALVIA", E = "ERROR_REGLA_COMERCIAL", I = "CASO_COMERCIAL_VALIDO", J = "CONFIGURACION_INTERNA_PENDIENTE", K = "INFORMACION_INSUFICIENTE", L = "REQUIERE_CONFIRMACION_PROVEEDOR",
        REVISAR = "REVISAR_21ONLINE", SALVIA = "CORREGIR_SALVIA", API = "LIMITACION_API", SYNC = "REVISAR_SINCRONIZACION", DECIDE = "DECISION_DIRECCION", VALIDO = "CASO_VALIDO", NOSE = "INFORMACION_INSUFICIENTE", SOPORTE = "PENDIENTE_SOPORTE",
        ALLA = "En 21Online", AQUI = "En Salvia", NADA = "En ningún lado",
        ACTIVAS = "(select count(*) from jsonb_array_elements_text(case when jsonb_typeof(e.datos->'AssignedMemberKeys') = 'array' then e.datos->'AssignedMemberKeys' else '[]' end) k(v) join espejo21 m on m.tipo = 'Member' and m.llave = k.v and m.retirado_en is null and m.datos->>'MemberStatus' = 'Active')",
        PRINCIPAL = "exists (select 1 from espejo21 m where m.tipo = 'Member' and m.llave = e.datos->>'PrimaryMemberKey' and m.retirado_en is null and m.datos->>'MemberStatus' = 'Active')",
        VARIAS = "(select count(distinct l.datos->>'AssignedMemberKey') from espejo21 l join espejo21 m on m.tipo = 'Member' and m.llave = l.datos->>'AssignedMemberKey' and m.retirado_en is null and m.datos->>'MemberStatus' = 'Active' where l.tipo = 'Lead' and l.retirado_en is null and coalesce(l.datos->>'Stage', '') not like 'Cerrado%' and telefonos21(l.datos) && telefonos21(e.datos)) > 1",
        PRECIO = "case when jsonb_typeof(e.datos->'ListPrice') = 'number' then (e.datos->>'ListPrice')::numeric end", SIEMPRE = "true";

    static final List<Causa> TODAS = List.of(
        new Causa("COMPARTIDO_CON_BAJA", "CLIENTE_VARIAS_ASESORAS", I, "ALTA", VALIDO, "NADIE", "21Online conserva en la ficha a quien ya se fue, junto a quien lo atiende hoy. Solo una de ellas está activa.", "Sí. Nadie más lo puede contactar.", NADA, ACTIVAS + " = 1 and " + PRINCIPAL),
        new Causa("COMPARTIDO_SIN_PRINCIPAL", "CLIENTE_VARIAS_ASESORAS", A, "ALTA", REVISAR, "OFICINA", "La asesora principal ya no está activa y en la ficha hay otras personas.", "No: falta decir quién lo lleva.", ALLA, "not " + PRINCIPAL),
        new Causa("COMPARTIDO_DOS_LO_ATIENDEN", "CLIENTE_VARIAS_ASESORAS", A, "MEDIA", REVISAR, "OFICINA", "Dos o más asesoras activas tienen un prospecto abierto con su mismo teléfono.", "Puede ser, si cada una lleva una operación distinta.", ALLA, VARIAS),
        new Causa("COMPARTIDO_ACTIVAS", "CLIENTE_VARIAS_ASESORAS", K, "MEDIA", NOSE, "OFICINA", "Hay dos o más asesoras activas en la ficha. 21Online no dice si lo comparten a propósito.", "Sí, si lo acordaron.", ALLA, SIEMPRE),
        new Causa("CARTERA_DE_BAJA", "CLIENTE_RELACION_CONTRADICTORIA", A, "ALTA", REVISAR, "DIRECCION", "Su asesora principal dejó la oficina y en 21Online nadie repartió su cartera.", "No.", ALLA, "not " + PRINCIPAL),
        new Causa("PRINCIPAL_FUERA_DE_LISTA", "CLIENTE_RELACION_CONTRADICTORIA", A, "MEDIA", REVISAR, "OFICINA", "21Online guarda por separado a la principal y a las asignadas, y aquí no coinciden.", "No.", ALLA, SIEMPRE),
        new Causa("PROPIA_SIN_PUBLICAR", "PROSPECTO_PROPIEDAD_DESCONOCIDA", B, "MEDIA", API, "SOPORTE", "21Online solo manda la clave cuando la propiedad es de la oficina, pero solo entrega las que están publicadas. Lo más probable es que sea propia y ya no se publique.", "Sí. No es un error de captura ni prueba que sea de otra oficina.", "En la API de 21Online", SIEMPRE),
        new Causa("CANAL_SIN_TELEFONO", "PROSPECTO_INCOMPLETO", I, "ALTA", VALIDO, "NADIE", "Llegó por una red social, que no entrega teléfono ni correo.", "Sí. Se completa cuando la persona da el dato.", NADA, "e.datos->>'ContactMedium' ~* 'messenger|instagram|facebook' and i.evidencia not like '%Sin nombre%'"),
        new Causa("PROSPECTO_SIN_DATOS", "PROSPECTO_INCOMPLETO", A, "ALTA", REVISAR, "OFICINA", "En 21Online se guardó sin ese dato.", "Solo si la persona no lo quiso dar.", ALLA, SIEMPRE),
        new Causa("SIN_MEDIO_EN_21", "PROSPECTO_SIN_MEDIO", A, "ALTA", REVISAR, "OFICINA", "21Online lo guardó sin medio de contacto.", "No, aunque no impide atenderlo.", ALLA, SIEMPRE),
        new Causa("ID_DE_RED_SOCIAL", "CLIENTE_CONTACTO_INVALIDO", B, "ALTA", API, "NADIE", "21Online guarda el identificador de Messenger o Instagram en el campo del teléfono. Salvia ya no lo usa como teléfono.", "Sí, mientras no dé su número.", "En la API de 21Online", "i.evidencia like '%red social%'"),
        new Causa("CONTACTO_MAL_ESCRITO", "CLIENTE_CONTACTO_INVALIDO", A, "ALTA", REVISAR, "OFICINA", "El dato está mal escrito en 21Online.", "No.", ALLA, SIEMPRE),
        new Causa("NUMERO_COMPARTIDO", "CLIENTE_TELEFONO_COMPARTIDO", K, "MEDIA", NOSE, "OFICINA", "Con solo el nombre no se sabe si es una familia, la misma persona escrita distinto o un error.", "Sí, si es una familia o una empresa.", ALLA, SIEMPRE),
        new Causa("CLIENTE_DOBLE", "CLIENTE_REPETIDO", A, "MEDIA", REVISAR, "OFICINA", "21Online tiene dos fichas con los mismos datos.", "Difícilmente: coinciden al menos dos datos.", ALLA, SIEMPRE),
        new Causa("PROSPECTO_DOBLE", "PROSPECTO_REPETIDO", K, "MEDIA", NOSE, "OFICINA", "La misma persona aparece en dos solicitudes abiertas. La API no trae el mensaje para saber si es la misma.", "Sí, si volvió a preguntar por otra cosa.", ALLA, SIEMPRE),
        new Causa("PARTICIPACION_PENDIENTE", "ASESOR_SIN_PARTICIPACION", J, "ALTA", DECIDE, "DIRECCION", "Nadie ha capturado en Salvia si participa en el reparto.", "No es un error: falta la decisión.", AQUI, SIEMPRE),
        new Causa("COPIA_LOCAL", "PROSPECTO_SIN_ASESORA", C, "ALTA", SYNC, "SISTEMAS", "Ese teléfono ya tiene un prospecto en 21Online. El de Salvia es una copia que no se ligó.", "Sí: nadie se quedó sin atender por esto.", AQUI, "i.registro like 'S%' and exists (select 1 from lead l join cliente c on c.id = l.cliente_id join espejo21 x on x.tipo = 'Lead' and x.retirado_en is null and telefonos21(x.datos) && array[right(regexp_replace(c.telefono, '\\D', '', 'g'), 10)] where l.id = i.ficha)"),
        new Causa("SOLO_EN_SALVIA", "PROSPECTO_SIN_ASESORA", J, "ALTA", SALVIA, "OFICINA", "Llegó a Salvia y no existe en 21Online.", "No.", AQUI, "i.registro like 'S%'"),
        new Causa("SIN_REPARTIR", "PROSPECTO_SIN_ASESORA", A, "ALTA", REVISAR, "OFICINA", "21Online lo recibió y no se lo dio a nadie. Suele pasar cuando no hay guardia en turno.", "No.", ALLA, SIEMPRE),
        new Causa("INTERES_YA_NO_ESTA", "PROSPECTO_PROPIEDAD_RETIRADA", I, "ALTA", REVISAR, "OFICINA", "La propiedad se vendió, se rentó o se retiró después de que preguntó.", "Sí, el dato es correcto. Falta darle seguimiento a la persona.", ALLA, SIEMPRE),
        new Causa("CLIENTE_SIN_PRINCIPAL", "CLIENTE_SIN_ASESORA", A, "ALTA", REVISAR, "OFICINA", "En 21Online la ficha no tiene asesora principal.", "No.", ALLA, SIEMPRE),
        new Causa("CAPTADORA_SIN_CLAVE", "PROPIEDAD_SIN_CAPTADORA", L, "MEDIA", SOPORTE, "SOPORTE", "21Online manda el nombre de la captadora sin su identificador, y ese nombre no es de nadie del equipo.", "Puede ser alguien que ya no está o una cuenta de la oficina.", ALLA, "coalesce(e.datos->>'ListAgentFullName', '') <> '' and coalesce(e.datos->>'ListAgentKey', '') = ''"),
        new Causa("CAPTADORA_SIN_FICHA", "PROPIEDAD_SIN_CAPTADORA", J, "ALTA", SALVIA, "OFICINA", "21Online sí dice quién la captó, pero esa persona no está en el equipo de Salvia.", "Sí, si ya no trabaja aquí.", AQUI, "coalesce(e.datos->>'ListAgentKey', '') <> ''"),
        new Causa("CAPTADORA_VACIA", "PROPIEDAD_SIN_CAPTADORA", A, "MEDIA", REVISAR, "OFICINA", "21Online no dice quién la captó.", "No.", ALLA, SIEMPRE),
        new Causa("DIRECCION_RESERVADA", "PROPIEDAD_SIN_UBICACION", B, "MEDIA", API, "OFICINA", "La API no entrega el punto ni la dirección. Pasa cuando en 21Online se eligió ocultarla o nunca se puso.", "Sí, si la oficina la oculta a propósito.", ALLA, "e.llave is not null and coalesce(e.datos->>'UnparsedAddress', '') = ''"),
        new Causa("SIN_PUNTO", "PROPIEDAD_SIN_UBICACION", A, "MEDIA", REVISAR, "OFICINA", "Tiene dirección, pero no su punto en el mapa.", "No.", ALLA, SIEMPRE),
        new Causa("BAJA_CON_ABIERTOS", "ASESOR_BAJA_CON_PROSPECTOS", A, "ALTA", REVISAR, "DIRECCION", "La persona dejó la oficina y sus prospectos abiertos no se repartieron.", "No.", ALLA, SIEMPRE),
        new Causa("ENLACE_PENDIENTE", "PROPIEDAD_SIN_ENLACE", C, "MEDIA", SYNC, "SISTEMAS", "La API no trae el enlace: Salvia lo busca en el sitio de la oficina cada seis horas. Si ya se publicó, llega solo.", "Sí, durante unas horas.", "En Salvia, solo; si pasa un día, revisen que esté publicada", SIEMPRE),
        new Causa("PRECIO_SOBRE_EL_TOPE", "PROPIEDAD_FUERA_DE_SALVIA", E, "MEDIA", DECIDE, "DIRECCION", "Salvia no acepta precios mayores a su tope de seguridad. La propiedad puede estar bien.", "Sí: terrenos y negocios grandes lo rebasan.", "Aquí mismo: si el precio es correcto, Dirección la marca «No es problema» y entra sola al inventario", PRECIO + " > case when e.datos->>'OperationType' = 'ForLease' then 1000000 else 300000000 end"),
        new Causa("PRECIO_DE_CAPTURA", "PROPIEDAD_FUERA_DE_SALVIA", A, "MEDIA", REVISAR, "OFICINA", "El precio es tan bajo para su operación que parece un error de captura o un precio por metro.", "Difícilmente.", ALLA, PRECIO + " > 0 and " + PRECIO + " < case when e.datos->>'OperationType' = 'ForLease' then 1000 else 100000 end"),
        new Causa("SIN_DATOS_PARA_ENTRAR", "PROPIEDAD_FUERA_DE_SALVIA", K, "MEDIA", REVISAR, "OFICINA", "Le falta algún dato para entrar al inventario.", "No.", ALLA, SIEMPRE),
        new Causa("UNIDADES_IGUALES", "PROPIEDAD_REPETIDA", K, "MEDIA", NOSE, "OFICINA", "Son iguales en todo lo que trae la API.", "Sí, si son unidades de un mismo edificio.", ALLA, SIEMPRE),
        new Causa("INVENTARIO_ATRASADO", "PROPIEDAD_DATOS_DISTINTOS", C, "MEDIA", SYNC, "SISTEMAS", "Salvia todavía no pasa a su inventario lo último que leyó.", "Sí, por unos minutos.", AQUI, SIEMPRE),
        new Causa("RESPONSABLE_ATRASADO", "PROSPECTO_DATOS_DISTINTOS", C, "MEDIA", SYNC, "SISTEMAS", "Salvia todavía no pasa a su ficha lo último que leyó, o alguien lo cambió solo aquí.", "Sí, por unos minutos.", AQUI, SIEMPRE),
        new Causa("CONFIGURACION_DEL_EQUIPO", "ASESOR_CONTRADICTORIO", J, "ALTA", SALVIA, "OFICINA", "Lo capturado en Salvia ya no corresponde.", "No.", AQUI, SIEMPRE),
        new Causa("SIN_LIGAR", "ASESOR_SIN_IDENTIFICADOR", J, "ALTA", SALVIA, "OFICINA", "Su nombre o teléfono no son iguales en los dos lados.", "Sí, si no trabaja con 21Online.", AQUI, SIEMPRE),
        new Causa("AUSENCIA_SIN_ACTUALIZAR", "ASESOR_AUSENCIA", J, "ALTA", SALVIA, "OFICINA", "Las fechas capturadas en Salvia no se han actualizado.", "No.", AQUI, SIEMPRE),
        new Causa("FICHA_EN_21", null, A, "MEDIA", REVISAR, "OFICINA", "Así está capturado en 21Online.", "Puede ser: confírmenlo.", ALLA, SIEMPRE));
    static final Map<String, Causa> POR_ID = TODAS.stream().collect(Collectors.toUnmodifiableMap(Causa::id, c -> c));

    /** Lo que se cuenta aparte en el resumen: ninguna suma esconde a otra. */
    String tipo() { return etiqueta.equals(VALIDO) ? "VALIDO" : origen.equals(K) || origen.equals(L) ? "DESCONOCIDO" : origen.equals(B) ? "LIMITACION" : origen.equals(J) ? "CONFIGURACION" : certeza.equals("ALTA") ? "CONFIRMADO" : "ADVERTENCIA"; }
    static String cual(String regla) { return "case " + TODAS.stream().filter(c -> c.regla == null || c.regla.equals(regla)).map(c -> "when " + c.cuando + " then '" + c.id + "'").collect(Collectors.joining(" ")) + " end"; }
}
