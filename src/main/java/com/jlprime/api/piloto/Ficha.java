package com.jlprime.api.piloto;

import com.jlprime.api.c21.Cloudinary;
import com.jlprime.api.modelo.Propiedad;
import java.io.*;
import java.time.Duration;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** La ficha en PDF para el cliente: una hoja con lo público. Sin dueño, captador, teléfonos ni notas internas. */
@Component
public class Ficha {
    private static final float M = 50, ANCHO = PDRectangle.LETTER.getWidth() - 2 * M;
    private final Cloudinary fotos; private final RestClient http;
    public Ficha(Cloudinary fotos) {
        this.fotos = fotos; var f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()); f.setReadTimeout(Duration.ofSeconds(15)); http = RestClient.builder().requestFactory(f).build();
    }
    public static String nombre(Propiedad p) { return "Ficha-" + Recomendador.clave(p).replaceAll("[^A-Za-z0-9-]", "") + ".pdf"; }
    /** La portada, chica: la memoria del servidor es poca. */
    byte[] portada(Propiedad p) {
        for (String u : fotos.paraEnviar(p.id, 1)) try { byte[] b = http.get().uri(java.net.URI.create(u.replace("w_1600", "w_900"))).retrieve().body(byte[].class); if (b != null && b.length < 1_500_000) return b; } catch (RuntimeException e) { }
        return null;
    }
    /** La portada que acompaña a la opción; null si no hay. */
    public String foto(Propiedad p) { return fotos.paraEnviar(p.id, 1).stream().findFirst().orElse(null); }
    public byte[] pdf(Propiedad p) { return pdf(p, portada(p)); }
    static byte[] pdf(Propiedad p, byte[] foto) {
        try (var d = new PDDocument(); var salida = new ByteArrayOutputStream()) {
            var hoja = new PDPage(PDRectangle.LETTER); d.addPage(hoja); PDFont n = new PDType1Font(Standard14Fonts.FontName.HELVETICA), b = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            d.getDocumentInformation().setTitle(limpio(p.titulo));
            try (var c = new PDPageContentStream(d, hoja)) {
                float y = PDRectangle.LETTER.getHeight() - M;
                y = parrafo(c, b, 11, "CENTURY 21 JL PRIME", y, 1); y -= 8; y = parrafo(c, b, 18, limpio(p.titulo), y, 2); y = parrafo(c, n, 11, limpio(p.tipo + " en " + (p.operacion.equals("RENTA") ? "renta" : "venta") + " · " + p.zona), y, 2); y -= 4; y = parrafo(c, b, 16, Recomendador.precio(p), y, 1);
                if (foto != null) try { PDImageXObject i = JPEGFactory.createFromByteArray(d, foto); float e = Math.min(ANCHO / i.getWidth(), 270f / i.getHeight()), h = i.getHeight() * e; y -= h + 12; c.drawImage(i, M, y, i.getWidth() * e, h); y -= 16; } catch (IOException | IllegalArgumentException x) { }        // sin foto la ficha sigue sirviendo
                y -= 6; for (String x : Recomendador.cualidades(p)) y = parrafo(c, n, 11, "•  " + limpio(x), y, 2);
                y -= 8; if (!p.descripcion.isBlank()) y = parrafo(c, n, 10, limpio(Filtro.sinPrecio(Filtro.publico(p.descripcion))), y, Math.max(1, (int) ((y - M - 60) / 14)));
                y = M + 28; y = parrafo(c, n, 9, "Clave " + Recomendador.clave(p) + "   " + p.fichaUrl, y, 1); parrafo(c, n, 9, "Precio y disponibilidad sujetos a cambio y a confirmación del asesor.", y, 1);
            }
            d.save(salida); return salida.toByteArray();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    /** Lo que la letra del PDF sabe escribir, sin teléfonos, correos ni ligas. */
    static String limpio(String s) {
        var b = new StringBuilder();
        for (char x : Filtro.sinContacto(s.replaceAll("(?i)(https?://|www\\.)\\S+", "")).replace("[teléfono]", "").replace("[correo]", "").toCharArray()) if (x == '\n' || x >= 32 && x < 127 || x > 160 && x < 256 || "–—‘’“”•".indexOf(x) >= 0) b.append(x); else if (Character.isWhitespace(x) || Character.isSpaceChar(x)) b.append(' ');
        return b.toString().replaceAll(" {2,}", " ").strip();
    }
    private static float parrafo(PDPageContentStream c, PDFont f, float t, String texto, float y, int max) throws IOException {
        var ls = new ArrayList<String>();
        for (String r : texto.split("\n")) { String l = ""; for (String w : r.strip().split(" ")) { String x = l.isEmpty() ? w : l + " " + w; if (f.getStringWidth(x) / 1000 * t > ANCHO && !l.isEmpty()) { ls.add(l); l = w; } else l = x; } if (!l.isEmpty()) ls.add(l); }
        for (int i = 0; i < Math.min(max, ls.size()); i++) { y -= t * 1.35f; c.beginText(); c.setFont(f, t); c.newLineAtOffset(M, y); c.showText(ls.get(i) + (i == max - 1 && ls.size() > max ? "..." : "")); c.endText(); }
        return y;
    }
}
