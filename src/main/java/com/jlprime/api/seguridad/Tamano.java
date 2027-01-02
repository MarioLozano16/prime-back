package com.jlprime.api.seguridad;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Nadie puede llenar la memoria del servidor con un cuerpo enorme: se corta antes de revisar firmas o sesiones. Los archivos tienen su propio límite. */
@Component @Order(Integer.MIN_VALUE)
public class Tamano extends OncePerRequestFilter {
    static final int MAXIMO = 2_000_000;
    @Override protected void doFilterInternal(HttpServletRequest q, HttpServletResponse p, FilterChain f) throws ServletException, IOException {
        String tipo = q.getContentType(); if (tipo != null && tipo.toLowerCase().startsWith("multipart/")) { f.doFilter(q, p); return; }
        if (q.getContentLengthLong() > MAXIMO) { p.setStatus(413); return; }
        f.doFilter(q.getContentLengthLong() >= 0 ? q : new HttpServletRequestWrapper(q) {       // sin tamaño declarado se cuenta mientras llega
            @Override public ServletInputStream getInputStream() throws IOException {
                ServletInputStream de = super.getInputStream();
                return new ServletInputStream() {
                    private long van;
                    private int cuenta(int n) throws IOException { if (n > 0 && (van += n) > MAXIMO) throw new IOException("El cuerpo es demasiado grande"); return n; }
                    @Override public int read() throws IOException { int b = de.read(); if (b >= 0) cuenta(1); return b; }
                    @Override public int read(byte[] b, int i, int n) throws IOException { return cuenta(de.read(b, i, n)); }
                    @Override public boolean isFinished() { return de.isFinished(); } @Override public boolean isReady() { return de.isReady(); } @Override public void setReadListener(ReadListener l) { de.setReadListener(l); }
                };
            }
        }, p);
    }
}
