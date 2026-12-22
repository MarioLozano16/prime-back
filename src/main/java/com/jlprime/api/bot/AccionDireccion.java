package com.jlprime.api.bot;

import com.jlprime.api.modelo.Usuario;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Una acción administrativa que el asistente de Dirección puede proponer. Todavía no hay ninguna.
 * Para agregar una: un componente que la implemente. La IA solo la propone; corre cuando la misma persona la confirma.
 */
public interface AccionDireccion {
    String nombre();
    String descripcion();
    /** Propiedades del esquema JSON; todas son obligatorias. */
    Map<String, Object> parametros();
    String titulo();
    /** Valida los datos y explica en español qué va a pasar. Lanza IllegalArgumentException si algo no procede. */
    String resumen(JsonNode datos);
    /** Hace el cambio, dentro de una transacción, y devuelve qué ocurrió. */
    String ejecutar(JsonNode datos, Usuario quien);
}
