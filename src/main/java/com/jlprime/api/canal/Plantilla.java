package com.jlprime.api.canal;

import java.util.*;

/** Las plantillas que Meta debe aprobar. El orden de los datos es el mismo que usa quien las manda; los ejemplos son inventados. */
record Plantilla(String nombre, String texto, List<String> ejemplo, List<String> botones) {
    private static final String REPORTE = "\n\nCENTURY 21 JL Prime · reporte automático", FIRMA = "\n\nCENTURY 21 JL Prime";
    static final List<Plantilla> TODAS = List.of(
            new Plantilla("reporte_dia_v2", "📊 *Reporte del día* · {{1}}\n\nClientes recibidos: {{2}}\nAtendidos por la Bandeja: {{3}} · ayer {{4}}\nPrimer mensaje al cliente: {{5}}\nRelevos: {{6}} · Faltas: {{7}}\nSin mensaje todavía: {{8}}\nRespuesta más rápida: {{9}}" + REPORTE,
                    List.of("13/12 20:30 a 14/12 20:30", "12 (WhatsApp 8, Facebook 4)", "10 (83 %)", "71 %", "6 min en promedio", "4", "2", "Ana (Carlos)", "Delia Prueba (3 min)"), List.of()),
            new Plantilla("reporte_noche_v3", "🌙 *Reporte de la noche* · {{1}}\n\nLlegaron {{2}} clientes ({{3}}).\nA las 9:00 se repartieron entre las guardias del día: {{4}}.\nCada guardia tiene 10 minutos por cliente a partir de las 9:10." + REPORTE,
                    List.of("13/12 20:30 a 14/12 09:00", "5", "WhatsApp 3, Facebook 2", "Ana Prueba (3), Carlos Prueba (2)"), List.of()),
            new Plantilla("alerta_direccion", "⚠️ Incidencias por atender: {{1}}\n\n{{2}}\n\nRevísalas en Alertas, dentro del CRM." + FIRMA, List.of("2", "Un cliente lleva 30 minutos sin asesor · Un mensaje no se entregó"), List.of()),
            new Plantilla("nuevo_lead_asesor", "Tienes un nuevo cliente: {{1}}.\nPregunta por: {{2}}.\nTienes {{3}} minutos para aceptarlo." + FIRMA, List.of("Ana Prueba", "ABC-01 · Casa en venta en Sumiya", "10"), List.of("Acepto el lead", "No disponible")),
            ficha("ficha_prospecto_asignado", "*NUEVO PROSPECTO ASIGNADO*", "Centurionsito atendió y perfiló a un cliente que ya está contigo en 21Online."),
            ficha("ficha_prospecto_guardia", "🔄 *PROSPECTO REASIGNADO — GUARDIA*", "Este prospecto ya está contigo en 21Online y necesita respuesta."),
            ficha("ficha_prospecto_asignado_v2", "*NUEVO PROSPECTO ASIGNADO*", "Centurionsito atendió y perfiló a un cliente que ya está contigo en 21Online.", "Acepto el lead", "No disponible", "Ver ficha completa"),
            ficha("ficha_prospecto_guardia_v2", "🔄 *PROSPECTO REASIGNADO — GUARDIA*", "Este prospecto ya está contigo en 21Online y necesita respuesta.", "Acepto el lead", "No disponible", "Ver ficha completa"),
            ficha("ficha_prospecto_cambio", "*CAMBIOS EN TU PROSPECTO*", "Tu prospecto cambió algo importante de su solicitud."),
            new Plantilla("ficha_prospecto_canal", "🏡 *CENTURY 21 JL Prime*\n\n*NUEVO PROSPECTO ASIGNADO*\n\nHola, {{1}}. Este prospecto ya está contigo en 21Online.\n\n*Cliente:* {{2}}\n*Origen:* {{3}}\n*Contacto:* {{4}}\n*Conversación:* {{5}}\n*Propiedad de interés:* {{6}}\n*Lo que se sabe:* {{7}}\n\n*Motivo de asignación:* {{8}}\n*Información pendiente:* {{9}}\n*Siguiente acción:* {{10}}\n\n_Notificación automática de SALVIA._",
                    List.of("Ana", "Carlos Prueba", "Instagram, anuncio «Casa en Sumiya»", "No ha dejado teléfono ni correo", "Está en tu Bandeja Omnicanal, por Instagram", "Cuernavaca, clave 000001, $4,000,000 MXN", "Sin perfilar todavía", "Te corresponde por guardia", "teléfono, presupuesto y forma de pago", "Contestarle desde la Bandeja Omnicanal"), List.of("Acepto el lead", "No disponible")),
            new Plantilla("lista_leads_asesor", "Tienes {{1}} clientes de anoche: {{2}}.\nAtiéndelos en ese orden; tienes 10 minutos para cada uno." + FIRMA, List.of("2", "Ana Prueba, Carlos Prueba"), List.of("Acepto los leads")),
            new Plantilla("recordatorio_lead", "Tu cliente {{1}} sigue esperando. Te quedan {{2}} minutos para atenderlo." + FIRMA, List.of("Ana Prueba", "5"), List.of("Acepto el lead", "No disponible")),
            new Plantilla("advertencia_faltas", "Llevas {{1}} faltas hoy. Con la siguiente quedas en pausa el resto del día." + FIRMA, List.of("2"), List.of()),
            new Plantilla("resumen_cliente", "Resumen de tu cliente {{1}}:\n{{2}}" + FIRMA, List.of("Ana Prueba", "Busca casa en venta en Sumiya, hasta 5 millones"), List.of()),
            new Plantilla("aviso_segunda_propiedad", "Un cliente que ya tiene asesor preguntó también por tu propiedad {{1}}. Lo atiende su mismo asesor." + FIRMA, List.of("ABC-01"), List.of()),
            new Plantilla("aviso_tope_captador", "Hoy ya recibiste {{1}} clientes por tus propiedades, que es el máximo del día. Un cliente que preguntó por la {{2}} pasa a la guardia." + FIRMA, List.of("10", "ABC-01"), List.of()),
            new Plantilla("cita_propuesta", "Le proponemos visitar el {{1}}. Lugar: {{2}}. ¿Le queda bien?" + FIRMA, List.of("sábado 10 de enero, 11:00", "Oficina de JL Prime"), List.of("Sí, confirmo", "No puedo")),
            new Plantilla("cita_confirmada", "Su visita quedó confirmada: {{1}}. Lugar: {{2}}." + FIRMA, List.of("sábado 10 de enero, 11:00", "Oficina de JL Prime"), List.of()),
            new Plantilla("cita_recordatorio", "Le recordamos su visita: {{1}}. Lugar: {{2}}." + FIRMA, List.of("sábado 10 de enero, 11:00", "Oficina de JL Prime"), List.of()),
            new Plantilla("cita_reagendar", "Lamentamos no coincidir hoy. ¿Le gustaría elegir otro horario para su visita?" + FIRMA, List.of(), List.of()),
            new Plantilla("seguimiento_visita", "Gracias por su visita. ¿Qué le pareció la propiedad?" + FIRMA, List.of(), List.of("Me interesa", "Quiero ver otras", "No me convenció")),
            new Plantilla("negociacion_recordatorio", "Seguimos al pendiente de su trámite. ¿Tiene alguna duda sobre documentos, fechas o su próxima cita?" + FIRMA, List.of(), List.of()));

    /** Los trece datos van en el orden de piloto.Avisos.parametros. */
    private static Plantilla ficha(String nombre, String titulo, String intro, String... botones) {
        return new Plantilla(nombre, "🏡 *CENTURY 21 JL Prime*\n\n" + titulo + "\nFolio {{1}}\n\nHola, {{2}}. " + intro + "\n\n*Cliente:* {{3}}\n*Operación y tipo:* {{4}}\n*Presupuesto:* {{5}}\n*Zona:* {{6}}\n*Características:* {{7}}\n\n*Propiedad de interés:* {{8}}\n*Visita:* {{9}}\n*Nivel de interés:* {{10}}\n*Información pendiente:* {{11}}\n\n*Motivo de asignación:* {{12}}\n*Siguiente acción:* {{13}}\n\n_Notificación automática de SALVIA y Centurionsito._",
                List.of("JLP-1.0", "Ana", "Carlos Prueba, +520000000000", "Compra. Casa", "hasta $5,000,000 MXN", "Cuernavaca", "mínimo 3 recámaras", "Cuernavaca, clave 000001, $4,000,000 MXN", "Sin confirmar: propiedad 000001", "Alto", "forma de pago, plazo", "Eres el asesor responsable de la propiedad seleccionada", "Confirmar la visita desde Omnicanal"), botones.length == 0 ? List.of("Ver ficha completa") : List.of(botones));
    }
    Map<String, Object> alta() {
        List<Object> partes = new ArrayList<>(List.of(ejemplo.isEmpty() ? Map.of("type", "BODY", "text", texto) : Map.of("type", "BODY", "text", texto, "example", Map.of("body_text", List.of(ejemplo)))));
        if (!botones.isEmpty()) partes.add(Map.of("type", "BUTTONS", "buttons", botones.stream().map(b -> Map.of("type", "QUICK_REPLY", "text", b)).toList()));
        return Map.of("name", nombre, "language", "es_MX", "category", "UTILITY", "components", partes);
    }
}
