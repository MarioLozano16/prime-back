package com.jlprime.api.piloto;

import com.jlprime.api.bot.Agente;
import java.util.regex.Pattern;

/** Lo que nunca sale al cliente, lo escriba quien lo escriba dentro del sistema. */
public final class Filtro {
    private Filtro() { }
    private static final Pattern TECNICO = Pattern.compile("```|~~~|(?m)^\\s*(import |from \\w+ import|def \\w+\\(|class \\w+[:{(]|public |private |function\\b|const |let |var |SELECT |INSERT |UPDATE |#!/|\\$ |sudo |curl |npm |pip |git |python3? )|=>|\\)\\s*\\{|[{\\[]\\s*\"[^\"]*\"\\s*[:,]|</?[a-z]+[^>]*>|\\b\\w+\\.(py|java|ts|tsx|js|json|sql|sh|yml|yaml|env|md)\\b|(?m)^#{1,6} |\\*\\*"),
        INTERNO = Pattern.compile("(?iu)listo para (copiar|enviar|pegar)|copi(ar|e|a) y peg|como modelo de lenguaje|\\b(prompt|system|developer|assistant|openai|gpt-|tokens?|webhook|endpoint|api|backend|zernio|salvia)\\b|instrucciones (internas|del sistema)|resumen interno|razonamiento|borrador|versi[oó]n para el cliente|aqu[ií] (tiene|est[aá]) (el|un) mensaje|para el operador|puede(s)? responderle"),
        SECRETO = Pattern.compile("\\b[A-Z][A-Z0-9]+_[A-Z0-9_]{2,}\\b|\\b(sk|pk|key|Bearer)[-_ ][A-Za-z0-9_-]{12,}|\\beyJ[A-Za-z0-9_-]{10,}|\\b[a-z]+_[a-z_]{3,}\\b"),
        ENLACE = Pattern.compile("https?://\\S+");
    /** Por qué no se puede enviar; null si está limpio. «conocido» es todo lo verificado de esta conversación. */
    public static String reparo(String t, String conocido) {
        String x = ENLACE.matcher(t).replaceAll(" ");
        if (TECNICO.matcher(x).find()) return "trae código o formato técnico";
        if (SECRETO.matcher(x).find()) return "trae nombres o claves internas";
        if (INTERNO.matcher(x).find()) return "habla del sistema o de instrucciones internas";
        return Agente.reparo(t, conocido, false);
    }
    private static final Pattern CORREO = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+"), TEL = Pattern.compile("(?<![\\d$/-])(\\+?\\d[ .()-]?){10,13}(?![\\d-])");
    /** Lo que viaja a la IA o a una ficha: sin teléfonos ni correos. */
    public static String sinContacto(String t) {
        var b = new StringBuilder(); var m = ENLACE.matcher(t); int i = 0;
        for (; m.find(); i = m.end()) b.append(tapa(t.substring(i, m.start()))).append(m.group());
        return b.append(tapa(t.substring(i))).toString();
    }
    private static final Pattern PRIVADO = Pattern.compile("(?iu)comisi[oó]n|\\bllaves?\\b.{0,20}\\b(con|en)\\b|propietari|\\bdueñ|captad|\\basesora?\\b|nota interna|no publicar|no compartir|uso interno|\\bbono\\b|\\bdeuda|adeud");
    static boolean privado(String t) { return PRIVADO.matcher(t).find(); }
    /** Texto del inventario que verá un cliente: sin contactos ni las frases de uso interno. */
    public static String publico(String t) {
        var b = new StringBuilder(); for (String x : sinContacto(t).split("(?<=[.!?])(?=\\s)|(?=\\n)")) if (!privado(x)) b.append(x); return b.toString().strip();
    }
    private static final Pattern PRECIO = Pattern.compile("\\$ ?\\d|\\bprecio\\b|\\bmdp\\b|\\d ?(millones|mxn|usd)\\b", Pattern.CASE_INSENSITIVE), CUOTA = Pattern.compile("mantenimiento|cuota|predial|dep[oó]sito", Pattern.CASE_INSENSITIVE);
    /** El precio que vale es el del inventario: el que alguien escribió en la descripción puede estar atrasado. Las cuotas se quedan. */
    public static String sinPrecio(String t) { var b = new StringBuilder(); for (String x : t.split("(?<=[.!?])(?=\\s)|(?=\\n)")) if (!PRECIO.matcher(x).find() || CUOTA.matcher(x).find()) b.append(x); return b.toString().strip(); }
    private static String tapa(String t) { return TEL.matcher(CORREO.matcher(t).replaceAll("[correo]")).replaceAll("[teléfono]"); }
}
