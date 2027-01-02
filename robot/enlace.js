import { hostname } from "node:os";
import { setTimeout as espera } from "node:timers/promises";

/** El servidor no abre puertos: el robot pregunta a SALVIA si hay trabajo, lo pasa a su propio servicio y devuelve la respuesta. */
export async function enlaza({ salvia, secreto, robot, corta, detiene = () => {}, esperaMs = 1_000, log = (o) => console.log(JSON.stringify({ en: new Date().toISOString(), que: "ENLACE", ...o })) }) {
  if (!/^https:\/\//.test(salvia) && !/^http:\/\/127\.0\.0\.1:/.test(salvia)) throw new Error("SALVIA_URL debe ser https");
  const raiz = `${salvia.replace(/\/+$/, "")}/api/webhooks/robot`, authorization = `Bearer ${secreto}`; let fallas = 0;
  const pide = (u, o = {}, ms) => fetch(u, { method: "POST", redirect: "error", ...o, headers: { authorization, "content-type": "application/json", "x-robot": hostname() }, signal: AbortSignal.any([corta, AbortSignal.timeout(ms)]) });
  async function atiende({ id, ruta, cuerpo }) {
    let codigo = 500, texto = "{}"; try { const r = await pide(robot + ruta, cuerpo == null ? { method: "GET" } : { body: cuerpo }, 295_000); codigo = r.status; texto = await r.text(); } catch (e) { log({ mal: "su servicio no contestó", detalle: e.name }); }
    // Solo se reintenta la entrega de la respuesta; la orden nunca se repite.
    for (let i = 0; i < 5 && !corta.aborted; i++) { try { const r = await pide(`${raiz}/respuesta`, { body: JSON.stringify({ id, codigo, cuerpo: texto }) }, 15_000); if (r.ok || r.status === 404) return; } catch { /* se intenta otra vez */ } await espera(esperaMs * 2 ** i, undefined, { signal: corta }).catch(() => {}); }
  }
  while (!corta.aborted) {
    try {
      const r = await pide(`${raiz}/trabajo`, {}, 40_000); if (r.ok) detiene(r.headers.get("x-robot-paro") === "si"); else if (r.status === 409) detiene(true);       // otro robot tiene el turno: este no abre 21Online por su cuenta
      if (r.status === 200) void atiende(await r.json()); else if (r.status !== 204) { await r.body?.cancel(); throw new Error(String(r.status)); }
      if (fallas) log({ hecho: "de nuevo conectado", fallas }); fallas = 0;
    } catch (e) { if (corta.aborted) return; if (fallas++ % 20 === 0) log({ mal: "SALVIA no contesta", detalle: String(e.message).slice(0, 60) }); await espera(Math.min(30_000, esperaMs * 2 ** Math.min(fallas, 5)), undefined, { signal: corta }).catch(() => {}); }
  }
}
