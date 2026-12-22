package com.jlprime.api.web;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.stream.*;

/** Lee la primera hoja de un .xlsx como texto. Con límites de tamaño y sin entidades externas: el archivo no es de fiar. */
final class Excel {
    private static final int MAX = 40_000_000, FILAS = 5000;
    private Excel() { }

    static List<Map<String, String>> leer(byte[] archivo) {
        byte[] hoja = null, textos = null; long total = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(archivo))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                boolean h = e.getName().equals("xl/worksheets/sheet1.xml"), t = e.getName().equals("xl/sharedStrings.xml");
                ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] p = new byte[8192];
                for (int n; (n = z.read(p)) > 0; ) { if ((total += n) > MAX) throw new IllegalArgumentException("El archivo es demasiado grande"); if (h || t) b.write(p, 0, n); }
                if (h) hoja = b.toByteArray(); if (t) textos = b.toByteArray();
            }
            if (hoja == null) throw new IllegalArgumentException("El archivo no es un Excel (.xlsx) válido");
            return filas(hoja, textos == null ? List.of() : textos(textos));
        } catch (IOException | XMLStreamException e) { throw new IllegalArgumentException("El archivo no es un Excel (.xlsx) válido"); }
    }
    private static XMLStreamReader abrir(byte[] b) throws XMLStreamException {
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false); f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false); f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f.createXMLStreamReader(new ByteArrayInputStream(b));
    }
    private static List<String> textos(byte[] b) throws XMLStreamException {
        List<String> r = new ArrayList<>(); StringBuilder s = new StringBuilder();
        for (XMLStreamReader x = abrir(b); x.hasNext(); ) {
            int e = x.next();
            if (e == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("t")) s.append(x.getElementText());
            else if (e == XMLStreamConstants.END_ELEMENT && x.getLocalName().equals("si")) { r.add(s.toString()); s.setLength(0); }
        }
        return r;
    }
    /** Cada fila, con el encabezado de la primera como nombre de columna. */
    private static List<Map<String, String>> filas(byte[] b, List<String> textos) throws XMLStreamException {
        List<Map<String, String>> r = new ArrayList<>(); Map<String, String> nombres = null, fila = new LinkedHashMap<>(); String columna = "", tipo = "";
        for (XMLStreamReader x = abrir(b); x.hasNext(); ) {
            int e = x.next();
            if (e == XMLStreamConstants.START_ELEMENT) switch (x.getLocalName()) {
                case "row" -> fila = new LinkedHashMap<>();
                case "c" -> { columna = String.valueOf(x.getAttributeValue(null, "r")).replaceAll("\\d", ""); tipo = x.getAttributeValue(null, "t"); }
                case "v", "t" -> {
                    String v = x.getElementText();
                    if ("s".equals(tipo)) try { v = textos.get(Integer.parseInt(v)); } catch (RuntimeException q) { throw new IllegalArgumentException("El archivo de Excel está dañado"); }
                    fila.merge(columna, v, String::concat);
                }
                default -> { }
            } else if (e == XMLStreamConstants.END_ELEMENT && x.getLocalName().equals("row") && !fila.isEmpty()) {
                if (nombres == null) { nombres = fila; continue; }
                if (r.size() == FILAS) throw new IllegalArgumentException("El archivo tiene más de " + FILAS + " filas");
                Map<String, String> f = new HashMap<>(); for (String c : nombres.values()) f.put(c.strip().toLowerCase(), "");
                for (var c : fila.entrySet()) if (nombres.containsKey(c.getKey())) f.put(nombres.get(c.getKey()).strip().toLowerCase(), c.getValue().strip());
                r.add(f);
            }
        }
        return r;
    }
}
