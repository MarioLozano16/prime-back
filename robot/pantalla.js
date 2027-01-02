import { setTimeout as esp } from "node:timers/promises";

/** tipo SESION: hay que volver a entrar. PANTALLA: 21Online no se ve como se esperaba. NEGOCIO: no procede. pedido: ya se había dado el clic que guarda. */
export class Falla extends Error {
  constructor(mensaje, { tipo = "PANTALLA", reintentar = false } = {}) { super(mensaje); this.tipo = tipo; this.reintentar = reintentar; this.pedido = false; }
}
export const norma = (s) => s.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase().replace(/\s+/g, " ").trim();
/** Solo se busca cuando la pantalla esperada no apareció: un cliente puede escribir algo parecido. */
const BLOQUEO = /(cuenta|usuario|acceso).{0,40}(bloquead|suspendid|restringid|deshabilitad)|viaje imposible|actividad (inusual|sospechosa)|demasiados intentos/;
const casa = (t, q) => (q instanceof RegExp ? q.test(t) : t === q);

/** Lee y toca 21Online por las etiquetas de accesibilidad que publica la propia página, no por posiciones. */
export class Pantalla {
  constructor(page, base, parado = () => false) { this.page = page; this.base = base; this.parado = parado; this.guardando = false; }       // guardando: ya se iba a dar el clic que guarda

  /** Siempre desde cero: así no queda abierta una lista de la operación anterior que reciba el siguiente clic. */
  async abrir(ruta, listo, que) {
    await this.page.goto("about:blank"); await this.page.goto(`${this.base}/#${ruta}`, { waitUntil: "domcontentloaded", timeout: 45_000 }).catch(() => { throw new Falla("21Online no abrió", { reintentar: true }); });
    const hasta = Date.now() + 60_000;
    while (!(await this.page.evaluate(() => { const p = document.querySelector("flt-semantics-placeholder"); if (p) p.click(); return !!p || !!document.querySelector("flt-semantics"); }))) {
      if (/just a moment|un momento|verify you are human/i.test(await this.page.title())) throw new Falla("21Online pide comprobar que es una persona: el robot no lo salta", { tipo: "SESION" });
      if (Date.now() > hasta) throw new Falla("21Online no terminó de cargar", { reintentar: true }); await esp(500);
    }
    return this.espera(listo, que, 45_000);
  }
  leer() {
    return this.page.evaluate(() => {
      const xs = [...document.querySelectorAll("flt-semantics,flt-semantics input,flt-semantics textarea")];
      return xs.map((e, i) => {
        const r = e.getBoundingClientRect(), campo = e.matches("input,textarea");
        return { i, t: (e.getAttribute("aria-label") || (campo || e.querySelector("flt-semantics") ? "" : e.textContent) || "").trim(), rol: campo ? "campo" : e.getAttribute("role") || "", valor: campo ? e.value : null, marcado: e.getAttribute("aria-checked") === "true", x: r.x, y: r.y, w: r.width, h: r.height };
      }).filter((n) => n.t || n.rol === "button");
    });
  }
  /** A tickets y soporte no se entra nunca, ni por un botón que 21Online haya cambiado. */
  fuera() { if (/ticket|soporte|support|helpdesk/i.test(this.page.url())) throw new Falla("21Online llevó al robot a soporte: se detuvo sin tocar nada", { tipo: "NEGOCIO" }); }
  async espera(cumple, que, ms = 15_000) {
    for (const hasta = Date.now() + ms; ;) {
      this.fuera(); const xs = await this.leer(), r = cumple(xs); if (r) return r;
      if (/#\/login/.test(this.page.url())) throw new Falla("La sesión de 21Online se cerró: hay que volver a entrar", { tipo: "SESION" });
      if (Date.now() > hasta && xs.some((n) => BLOQUEO.test(norma(n.t)))) throw new Falla("21Online bloqueó o limitó la cuenta: el robot se detiene hasta que Dirección la recupere", { tipo: "SESION" });
      if (Date.now() > hasta) throw new Falla(`21Online no mostró ${que}`, { reintentar: true }); await esp(250);
    }
  }
  busca(q, rol) { return (xs) => xs.find((n) => casa(n.t, q) && (!rol || n.rol === rol)); }
  /** Solo toca si ese lugar sigue diciendo lo mismo. */
  async toca(n) {
    this.fuera();
    const ok = await this.page.evaluate(([i, t]) => {
      const e = document.querySelectorAll("flt-semantics,flt-semantics input,flt-semantics textarea")[i]; if (!e) return false;
      const campo = e.matches("input,textarea"), dice = (e.getAttribute("aria-label") || (campo || e.querySelector("flt-semantics") ? "" : e.textContent) || "").trim(); if (dice !== t) return false; e.click(); return true;
    }, [n.i, n.t]);
    if (!ok) throw new Falla("La pantalla de 21Online cambió antes de tocarla", { reintentar: true });
  }
  async escribe(etiqueta, texto) {
    const n = await this.espera(this.busca(etiqueta, "campo"), `el campo «${etiqueta}»`); await this.page.mouse.click(n.x + n.w / 2, n.y + n.h / 2); await esp(200);
    await this.page.keyboard.press("Control+A"); await this.page.keyboard.type(texto, { delay: 15 });
    await this.espera((xs) => xs.find((m) => m.rol === "campo" && m.valor === texto), `«${etiqueta}» con lo escrito`, 5_000);
  }
  /** Dos lecturas seguidas iguales: la lista ya no se está cargando. */
  async quieto(saca, que) {
    let antes = null; return this.espera((xs) => { const y = saca(xs), k = y && JSON.stringify(y), igual = k && k === antes; antes = k; return igual ? y : null; }, que);
  }
  async rueda(x, y, cuanto) { await this.page.mouse.move(x, y); await this.page.mouse.wheel(0, cuanto); await esp(400); }
}
