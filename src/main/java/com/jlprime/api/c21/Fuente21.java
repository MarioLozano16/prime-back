package com.jlprime.api.c21;

import java.time.Instant;
import java.util.*;

/**
 * Traduce la API oficial a las mismas columnas del inventario en Excel. Falta quien la implemente: las rutas y los campos salen de la documentación oficial, que aún no tenemos.
 */
public interface Fuente21 {
    /** siguiente = null cuando ya no hay más páginas. */
    record Pagina(List<Map<String, String>> filas, String siguiente) { }
    /** Lo que cambió desde esa hora; null = todo. */
    Pagina propiedades(Instant desde, String pagina);
}
