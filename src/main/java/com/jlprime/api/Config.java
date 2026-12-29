package com.jlprime.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("jlprime")
public record Config(String jwtSecret, String frontendUrl, String[] allowedOrigins, boolean cookieSecure, String bootstrapToken,
                     String avisoPrivacidad, boolean oficinaFicticia, Whatsapp whatsapp, Openai openai, C21 c21, String sitio, String cloudinaryUrl) {
    public record Whatsapp(boolean enabled, String token, String phoneId, String wabaId, String verifyToken, String appSecret, String version, String[] soloNumeros) {
        /** Listo solo con todo puesto: nunca se finge un envío. */
        /** En el piloto, los únicos números con los que se habla, a 10 dígitos. Vacío: con todos. */
        public java.util.Set<String> solo() {
            var r = new java.util.LinkedHashSet<String>();
            if (soloNumeros != null) for (String s : soloNumeros) { String n = s.replaceAll("\\D", ""); if (n.length() >= 10) r.add(n.substring(n.length() - 10)); }
            return r;
        }
        public boolean listo() { return enabled && !vacio(token) && !vacio(phoneId) && !vacio(appSecret) && !vacio(version); }
    }
    public record Openai(boolean enabled, String apiKey, String modelo, String modeloAvanzado, String esfuerzo, String modeloVoz, String url) {
        public boolean listo() { return enabled && !vacio(apiKey) && !vacio(modelo); }
    }
    /** 21Online. Apagada hasta tener credencial oficial: la sesión de una persona no sirve como sustituto. */
    public record C21(boolean enabled, String baseUrl, String apiKey, String officeId) {
        public java.util.List<String> faltan() {
            var f = new java.util.ArrayList<String>();
            if (!enabled) f.add("C21_ENABLED"); if (vacio(baseUrl) || !baseUrl.startsWith("https://")) f.add("C21_API_BASE_URL"); if (vacio(apiKey)) f.add("C21_API_KEY"); if (vacio(officeId)) f.add("C21_OFFICE_ID");
            return f;
        }
    }
    public static boolean vacio(String s) { return s == null || s.isBlank(); }
}
