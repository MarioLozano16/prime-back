package com.jlprime.api.web;

import com.jlprime.api.c21.Importador;
import com.jlprime.api.modelo.Usuario;
import com.jlprime.api.reparto.Reloj;
import java.io.IOException;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** El «inventario básico» de 21Online en Excel: primero muestra qué cambiaría y solo aplica lo que se revisó. El archivo no se guarda. */
@RestController
@RequestMapping("/api/v1/propiedades/importacion")
@PreAuthorize(Api.DIRIGE)
public class Inventario {
    private final Importador importador; private final Reloj reloj;
    public Inventario(Importador importador, Reloj reloj) { this.importador = importador; this.reloj = reloj; }
    @PostMapping public Importador.Plan revisar(@RequestParam MultipartFile archivo) { return importador.revisar(leer(archivo)); }
    @PostMapping("/aplicar") public Importador.Plan aplicar(@RequestParam MultipartFile archivo, @RequestParam String huella, @AuthenticationPrincipal Usuario u) { return importador.aplicar(leer(archivo), huella, "EXCEL", reloj.ahora(), u); }
    private static List<Map<String, String>> leer(MultipartFile archivo) {
        try { return Excel.leer(archivo.getBytes()); } catch (IOException e) { throw new IllegalArgumentException("No se pudo leer el archivo"); }
    }
}
