package com.jlprime.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jlprime")
public record Config(String jwtSecret, String frontendUrl, String[] allowedOrigins, boolean cookieSecure, String bootstrapToken,
                     String avisoPrivacidad, boolean demo, Whatsapp whatsapp, Openai openai) {
    public record Whatsapp(boolean enabled, String token, String phoneId, String wabaId, String verifyToken, String appSecret, String version, String[] soloNumeros) {
        /** Listo solo con todo puesto: nunca se finge un envío. */
        public boolean listo() { return enabled && !vacio(token) && !vacio(phoneId) && !vacio(appSecret) && !vacio(version); }
    }
    public record Openai(boolean enabled, String apiKey, String modelo, String modeloAvanzado, String esfuerzo, String modeloVoz, String url) {
        public boolean listo() { return enabled && !vacio(apiKey) && !vacio(modelo); }
    }
    public static boolean vacio(String s) { return s == null || s.isBlank(); }
}
