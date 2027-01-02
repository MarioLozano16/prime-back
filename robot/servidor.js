import { timingSafeEqual } from "node:crypto";
import { mkdir, readFile, rename, statfs, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { availableParallelism, freemem, loadavg, totalmem, uptime } from "node:os";
import { chromium } from "playwright";
import { ACCIONES, CITAS, LEEN } from "./acciones.js";
import { abre, cierra } from "./cofre.js";
import { enlaza } from "./enlace.js";
import { Falla, Pantalla } from "./pantalla.js";

const sinSesion = "Falta iniciar la sesión de 21Online en el robot", PARO = "El robot está detenido", MAX_CUERPO = 5_000_000, MAX_FILA = 20;

/** Un solo navegador y una operación a la vez. No decide nada: SALVIA manda la orden y vuelve a comprobar el resultado. */
export function robot({ secreto, datos, base = "https://app.21online.lat", oficina = "JL Prime", paro = false, citas = false, porHora = 200, pausaMs = 3_000, vivoMs = 20 * 60_000, plazoMs = 280_000, salida = async () => null, acciones = ACCIONES }) {
  if (!secreto || secreto.length < 32) throw new Error("ROBOT_SECRETO debe tener al menos 32 caracteres");
  const archivo = join(datos, "sesion.cifrada"), hechas = [], fijo = paro; let navegador, contexto, sesion = null, falta = sinSesion, fila = Promise.resolve(), enFila = 0, ultima = 0, guardada = "", version = 0, enCurso = 0; const cuenta = { bien: 0, mal: 0, desde: new Date().toISOString(), ultimaBuena: null };
  /** El paro de emergencia de SALVIA también detiene lo que el robot hace por su cuenta. */
  function detiene(si) { if (paro !== (fijo || si)) { paro = fijo || si; log({ que: "PARO", hecho: paro }); } }
  const log = (o) => console.log(JSON.stringify({ en: new Date().toISOString(), ...o }));

  async function guarda(texto) { if (texto === guardada) return; await mkdir(datos, { recursive: true }); await writeFile(`${archivo}.nueva`, cierra(texto, secreto), { mode: 0o600 }); await rename(`${archivo}.nueva`, archivo); guardada = texto; }
  async function arranca() { try { sesion = JSON.parse(abre(await readFile(archivo, "utf8"), secreto)); falta = null; } catch (e) { if (e.code !== "ENOENT") { falta = "No se pudo abrir la sesión guardada: hay que volver a entrar"; log({ que: "SESION", mal: falta }); } } }
  async function apaga() { const n = navegador; navegador = contexto = undefined; await n?.close().catch(() => {}); }
  async function cierraContexto() { const c = contexto; contexto = undefined; await c?.close().catch(() => {}); }
  async function pagina() {
    if (!navegador?.isConnected()) { navegador = await chromium.launch({ args: ["--disable-dev-shm-usage"] }); contexto = undefined; }
    if (!contexto) { contexto = await navegador.newContext({ storageState: sesion, viewport: { width: 1536, height: 730 }, locale: "es-MX", timezoneId: "America/Mexico_City" }); contexto.on("page", (x) => { void x.opener().then((o) => o && x.close()).catch(() => {}); }); }
    return contexto.newPage();       // el contexto sigue abierto: conserva la sesión y no vuelve a bajar toda la página
  }
  /** Se renueva como cualquier navegador: la propia página lo hace, y aquí solo se guarda lo que haya quedado. */
  async function conPagina(hace) {
    const mal = await salida(); if (mal) { await apaga(); throw new Falla(mal, { reintentar: true, tipo: "SALIDA" }); }       // sin la salida autorizada no se abre ni una página
    const v = version; let p, pantalla, reloj; enCurso = Date.now();
    const trabaja = async () => { p = await pagina(); pantalla = new Pantalla(p, base, () => paro); return hace(pantalla); };
    try { const r = await Promise.race([trabaja(), new Promise((_, no) => { reloj = setTimeout(() => { const f = new Falla("21Online tardó demasiado", { reintentar: true }); f.pedido = !!pantalla?.guardando; if (!p) void apaga(); no(f); }, plazoMs); })]); if (v === version) await guarda(JSON.stringify((sesion = await contexto.storageState({ indexedDB: true })))).catch((e) => log({ que: "GUARDAR", mal: e.code ?? "error" })); return r; }
    catch (e) { if (e.tipo === "SESION" && v === version) { falta = e.message; await cierraContexto(); } if (!(e instanceof Falla)) { log({ que: "NAVEGADOR", mal: String(e.message).split("\n")[0].slice(0, 120) }); await apaga(); const f = new Falla("El navegador del robot falló", { reintentar: true }); f.pedido = !!pantalla?.guardando; throw f; } throw e; }
    finally { clearTimeout(reloj); await Promise.race([p?.close().catch(() => {}), new Promise((r) => setTimeout(r, 10_000).unref())]); enCurso = 0; }       // cerrarla corta lo que hubiera quedado a medias
  }
  function cupo() {
    const ya = Date.now(); while (hechas.length && ya - hechas[0] > 3_600_000) hechas.shift(); if (hechas.length >= porHora) throw new Falla("El robot llegó a su límite de operaciones por hora", { reintentar: true, tipo: "LIMITE" }); hechas.push(ya);
  }
  function enOrden(hace) { if (enFila >= MAX_FILA) return Promise.reject(new Falla("El robot tiene demasiado pendiente", { reintentar: true, tipo: "LIMITE" })); enFila++; const r = fila.then(hace).finally(() => { enFila--; }); fila = r.catch(() => {}); return r; }

  async function opera({ tipo, vence, ...x }) {
    if (!Object.hasOwn(acciones, tipo)) throw new Falla("Esa operación no existe", { tipo: "NEGOCIO" }); if (paro) throw new Falla(PARO, { tipo: "PARO" }); if (CITAS.has(tipo) && !citas) throw new Falla("Las citas en 21Online siguen sin comprobarse", { tipo: "NEGOCIO" });
    return enOrden(async () => {
      if (paro) throw new Falla(PARO, { tipo: "PARO" }); if (falta) throw new Falla(falta, { tipo: "SESION" }); if (vence && Date.now() > vence) throw new Falla("Esperó demasiado: no se hizo", { reintentar: true, tipo: "LIMITE" }); cupo();
      await new Promise((r) => setTimeout(r, Math.max(0, ultima + pausaMs - Date.now()))); const a = Date.now(), quien = typeof x.lead === "string" ? x.lead.slice(-6) : undefined;
      try { const r = await conPagina((p) => acciones[tipo](p, x, { oficina })); cuenta.bien++; cuenta.ultimaBuena = new Date().toISOString(); log({ que: tipo, prospecto: quien, ms: Date.now() - a, hecho: r.hecho }); return r; }
      catch (e) { cuenta.mal++; if (e.tipo === "SESION") await rename(archivo, `${archivo}.rechazada`).catch(() => {}).then(() => { guardada = ""; });       // ni reiniciando se insiste con una sesión que 21Online ya no quiso
        log({ que: tipo, prospecto: quien, ms: Date.now() - a, mal: e.tipo ?? "error", detalle: LEEN.has(tipo) || e.tipo !== "NEGOCIO" ? e.message.replace(/ a .+ en la lista/, " al asesor en la lista") : undefined, pedido: e.pedido }); throw e; } finally { ultima = Date.now(); }
    });
  }
  /** Entra una persona en su computadora y sube el archivo; aquí se vuelve a cifrar con el secreto del servicio. */
  async function recibe({ archivo: sobre, clave }) {
    if (paro) throw new Falla(PARO, { tipo: "PARO" });
    if (typeof sobre !== "string" || typeof clave !== "string") throw new Falla("Faltan el archivo y su clave", { tipo: "NEGOCIO" }); let s; try { s = JSON.parse(abre(sobre, clave)); } catch (e) { throw new Falla(e instanceof SyntaxError ? "Ese archivo no es una sesión del robot" : e.message, { tipo: "NEGOCIO" }); }
    const suyo = new URL(base).hostname.split(".").slice(-2).join("."), es = (h) => h === suyo || h.endsWith(`.${suyo}`); if (!Array.isArray(s.cookies) || !Array.isArray(s.origins)) throw new Falla("Ese archivo no es una sesión del robot", { tipo: "NEGOCIO" });
    s.cookies = s.cookies.filter((c) => es(String(c.domain).replace(/^\./, ""))); s.origins = s.origins.filter((o) => es(new URL(o.origin).hostname)); const antes = [sesion, falta];
    return enOrden(async () => { version++; await cierraContexto(); sesion = s; falta = null; try { await conPagina((p) => p.abrir("/agenda/duty-schedule", p.busca("Calendario de Guardias"), "su página de guardias")); } catch (e) { await cierraContexto(); if (antes[0] && !antes[1]) [sesion, falta] = antes; else { sesion = null; falta = sinSesion; } throw e; } log({ que: "SESION", hecho: true }); return { hecho: true }; });
  }
  /** Lo que gasta el servidor completo, no solo este proceso. */
  async function recursos() { const d = await statfs(datos).catch(() => null), pct = (x) => Math.round(x * 100); return { cpuPct: pct(loadavg()[0] / availableParallelism()), memoriaPct: pct(1 - freemem() / totalmem()), discoPct: d ? pct(1 - d.bavail / d.blocks) : null, encendidoHoras: Math.round(uptime() / 3600) }; }
  const vivo = setInterval(async () => { if (!falta && !paro && !enFila && Date.now() - ultima > vivoMs && !(await salida())) opera({ tipo: "VIVO" }).catch(() => {}); }, Math.min(60_000, vivoMs)); vivo.unref();
  acciones = { ...acciones, VIVO: (p) => p.abrir("/agenda/duty-schedule", p.busca("Calendario de Guardias"), "su página de guardias").then(() => ({})) };

  const clave = Buffer.from(`Bearer ${secreto}`), pasa = (h) => { const b = Buffer.from(h ?? ""); return b.length === clave.length && timingSafeEqual(b, clave); };
  const servidor = createServer(async (q, r) => {
    const di = (c, o) => { r.writeHead(c, { "content-type": "application/json", "cache-control": "no-store" }); r.end(JSON.stringify(o)); };
    try {
      if (q.url === "/salud") { const bien = !enCurso || Date.now() - enCurso < plazoMs + 60_000; return di(bien ? 200 : 503, { ok: bien }); } if (!pasa(q.headers.authorization)) return di(401, { error: "No autorizado" });
      if (q.method === "GET" && q.url === "/estado") return di(200, { falta: paro ? PARO : ((await salida()) ?? falta), enFila, enLaHora: hechas.length, porHora, citas, navegador: !!navegador?.isConnected(), servidor: await recursos(), ...cuenta });
      if (q.method !== "POST" || !["/op", "/sesion"].includes(q.url)) return di(404, { error: "No existe" });
      const partes = []; let n = 0; for await (const b of q) { n += b.length; if (n > MAX_CUERPO) return di(413, { error: "Demasiado grande" }); partes.push(b); }
      let x; try { x = JSON.parse(Buffer.concat(partes).toString("utf8")); } catch { return di(400, { error: "No se entiende" }); } if (!x || typeof x !== "object") return di(400, { error: "No se entiende" });
      return di(200, await (q.url === "/op" ? opera(x) : recibe(x)));
    } catch (e) { if (!(e instanceof Falla)) log({ que: "SERVIDOR", mal: String(e?.message).slice(0, 120) }); return di(e instanceof Falla ? 409 : 500, { error: e instanceof Falla ? e.message : "El robot falló", tipo: e.tipo ?? "ERROR", reintentar: !!e.reintentar, pedido: e instanceof Falla ? e.pedido : true }); }
  });
  servidor.requestTimeout = 0; servidor.on("close", () => { clearInterval(vivo); void apaga(); });
  return { servidor, arranca, apaga, detiene };
}

/** 21Online solo se abre desde la IP que Dirección autorizó. La dice la red de SALVIA, sin servicios de terceros. */
export function salidaDe({ salvia, ip, pide = fetch }) {
  return async () => {
    if (!ip) return "Falta la IP de salida autorizada para 21Online"; let hay; try { hay = /^ip=(.+)$/m.exec(await (await pide(new URL("/cdn-cgi/trace", salvia), { signal: AbortSignal.timeout(10_000) })).text())?.[1]; } catch { /* sin red no hay respuesta */ }
    return hay === ip ? null : hay ? "El robot no está saliendo por la IP autorizada: no abre 21Online" : "No se pudo comprobar la IP de salida: el robot no abre 21Online";
  };
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  const e = process.env, { servidor, arranca, apaga, detiene } = robot({ secreto: e.ROBOT_SECRETO, datos: e.ROBOT_DATOS || "/datos", oficina: e.ROBOT_OFICINA || undefined, paro: e.ROBOT_PARO === "si", citas: e.ROBOT_CITAS === "si", porHora: +(e.ROBOT_POR_HORA || 200), salida: salidaDe({ salvia: e.SALVIA_URL, ip: e.IP_AUTORIZADA }) });
  const puerto = +(e.PORT || 10000), corta = new AbortController(); await arranca(); servidor.listen(puerto, "127.0.0.1"); if (e.SALVIA_URL) void enlaza({ salvia: e.SALVIA_URL, secreto: e.ROBOT_SECRETO, robot: `http://127.0.0.1:${puerto}`, detiene, corta: corta.signal });
  for (const s of ["SIGTERM", "SIGINT"]) process.on(s, () => { corta.abort(); servidor.close(); void apaga().finally(() => process.exit(0)); });
}
