package com.jlprime.api.asistente;

import com.jlprime.api.asistente.Buscador.Filtros;
import java.time.Instant;
import java.util.*;

/** Lo que se recuerda de una persona entre mensajes. Solo claves y filtros: los datos se vuelven a leer con sus permisos de ese momento. */
public class Memoria {
    public List<String> resultados = new ArrayList<>(); public int pagina, porPagina = 5; public Filtros filtros; public String seleccion, huella; public Instant inicio;
    /** Las que están a la vista: «la segunda» es la segunda de estas. */
    List<String> aLaVista() { return resultados.subList(Math.min(pagina, resultados.size()), Math.min(pagina + porPagina, resultados.size())); }
    void mostrar(List<String> claves, int n) { resultados = new ArrayList<>(claves.subList(0, Math.min(60, claves.size()))); pagina = 0; porPagina = n; seleccion = resultados.size() == 1 ? resultados.getFirst() : null; }
}
