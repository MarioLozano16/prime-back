import assert from "node:assert/strict";
import { mkdtemp, readFile, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, describe, test as corre } from "node:test";
import { chromium } from "playwright";
import { ACCIONES } from "../acciones.js";
import { abre, cierra } from "../cofre.js";
import { Pantalla } from "../pantalla.js";
import { robot } from "../servidor.js";

const LEAD = "01aa0000-0000-7000-8000-000000000001", O = { oficina: "JL Prime" }, S = "x".repeat(40); let web, base, nav;
before(async () => { const html = await readFile(new URL("21online.html", import.meta.url)); web = createServer((q, r) => { r.setHeader("content-type", "text/html"); r.end(html); }); await new Promise((r) => web.listen(0, "127.0.0.1", r)); base = `http://127.0.0.1:${web.address().port}`; nav = await chromium.launch(); });
after(async () => { await nav.close(); web.closeAllConnections(); web.close(); });
/** Cada prueba con su propio navegador limpio: corren a la vez. */
async function arma() {
  const ctx = await nav.newContext({ viewport: { width: 1536, height: 730 } }), page = await ctx.newPage(); await page.goto(base); const p = new Pantalla(page, base), haz = (t, x) => ACCIONES[t](p, { lead: LEAD, ...x }, O);
  return { ctx, haz, pon: (x, modo = "") => page.evaluate(([d, m]) => { localStorage.db = JSON.stringify({ asesor: "Ana Uno", chat: "Ana Uno", turnos: [], citas: [], ...d }); localStorage.modo = m; localStorage.clics = 0; }, [x, modo]), lee: () => page.evaluate(() => ({ ...JSON.parse(localStorage.db), clics: +localStorage.clics })),
    falla: (t, x, dice, mas = {}) => assert.rejects(haz(t, x), (e) => { assert.match(e.message, dice); for (const k in mas) assert.equal(e[k], mas[k], k); return true; }) };
}
const test = (dice, hace) => corre(dice, async () => { const k = await arma(); try { await hace(k); } finally { await k.ctx.close(); } });
describe("robot", { concurrency: 4 }, () => {
test("reasigna una sola vez, solo si nadie lo cambió, y repetirlo no hace nada", async ({ ctx, pon, lee, haz, falla }) => {
  await pon({}); assert.deepEqual(await haz("ASIGNAR", { de: "Ana Uno", a: "Beto Dos" }), { antes: "Ana Uno", despues: "Beto Dos", hecho: true }); assert.equal((await haz("ASIGNAR", { de: "Ana Uno", a: "Beto Dos" })).hecho, false);
  await falla("ASIGNAR", { de: "Ana Uno", a: "Carla Cuatro" }, /se respeta/, { tipo: "NEGOCIO", pedido: false }); assert.equal((await lee()).clics, 1);
});
test("a quien no tiene asesor se le asigna solo si sigue sin asesor", async ({ pon, lee, haz, falla }) => {
  await pon({ asesor: "" }); assert.equal((await haz("RESPONSABLE")).responsable, null); await falla("ASIGNAR", { de: "Ana Uno", a: "Beto Dos" }, /se respeta/); assert.deepEqual(await haz("ASIGNAR", { de: "", a: "Beto Dos" }), { antes: null, despues: "Beto Dos", hecho: true });
  await falla("ASIGNAR", { de: "", a: "Carla Cuatro" }, /se respeta/); assert.equal((await lee()).clics, 1);
});
test("sin un nombre idéntico y único de la oficina no elige a nadie", async ({ ctx, pon, lee, haz, falla }) => {
  await pon({}); await falla("ASIGNAR", { a: "Duplicada Cinco" }, /dos asesores/); await falla("ASIGNAR", { a: "Beto" }, /no aparece/); await pon({}, "OTRA"); await falla("ASIGNAR", { a: "Beto Dos" }, /no aparece/); assert.equal((await lee()).clics, 0);
});
test("si 21Online no confirma, avisa que ya se había pedido", async ({ pon, lee, falla }) => { await pon({}, "SORDO"); await falla("ASIGNAR", { a: "Beto Dos" }, /no mostró el cambio/, { pedido: true }); assert.equal((await lee()).clics, 1); });
test("transfiere la conversación y respeta a quien la atiende", async ({ ctx, pon, lee, haz, falla }) => {
  await pon({}); assert.equal((await haz("TRANSFERIR", { de: "Ana Uno", a: "Carla Cuatro" })).hecho, true); assert.equal((await haz("CONVERSACION")).atiende, "Carla Cuatro"); await falla("TRANSFERIR", { de: "Ana Uno", a: "Beto Dos" }, /otra persona/); await pon({}, "SIN_CHAT"); await falla("CONVERSACION", {}, /no tiene una conversación/, { tipo: "NEGOCIO" });
});
test("lee las guardias de dos meses y no da por leído un día incompleto", async ({ ctx, pon, lee, haz, falla }) => {
  const turnos = [{ g: "Ana Uno", dia: "2027-01-31", i: "09:00", f: "20:00", a: true }, { g: "Carla Cuatro", dia: "2027-02-01", i: "09:00", f: "18:00", a: false }]; await pon({ turnos });
  assert.deepEqual((await haz("TURNOS", { desde: "2027-01-30", hasta: "2027-02-02" })).turnos, [{ nombre: "Ana Uno", fecha: "2027-01-31", inicio: "09:00", fin: "20:00", activo: true }, { nombre: "Carla Cuatro", fecha: "2027-02-01", inicio: "09:00", fin: "18:00", activo: false }]);
  await pon({ turnos }, "FALTAN"); await falla("TURNOS", { desde: "2027-01-31", hasta: "2027-01-31" }, /no mostró los turnos/);
});
test("captura un turno con su horario, sin duplicarlo ni encimarlo", async ({ ctx, pon, lee, haz, falla }) => {
  await pon({}); const x = { nombre: "Beto Dos", fecha: "2027-02-07", inicio: "09:00", fin: "20:00" }; assert.equal((await haz("TURNO", x)).hecho, true); assert.equal((await haz("TURNO", x)).hecho, false); await falla("TURNO", { ...x, fin: "18:00" }, /otro turno/); assert.deepEqual((await lee()).turnos.map((t) => [t.g, t.dia, t.i, t.f]), [["Beto Dós", "2027-02-07", "09:00", "20:00"]]);
});
test("la agenda del equipo une cada cita con su asesor, también las privadas", async ({ ctx, pon, lee, haz, falla }) => {
  await pon({ citas: [{ g: "Beto Dós", dia: "2027-01-05", i: "10:00", f: "11:00", t: "Visita" }, { g: "Carla Cuatro", dia: "2027-01-05", i: "14:00", f: "15:00" }] });
  assert.deepEqual((await haz("AGENDA", { fecha: "2027-01-05" })).asesores, [{ nombre: "Ana Uno", citas: [] }, { nombre: "Beto Dós", citas: [{ titulo: "Visita", inicio: "10:00", fin: "11:00" }] }, { nombre: "Carla Cuatro", citas: [{ titulo: "", inicio: "14:00", fin: "15:00" }] }]);
});
test("el servicio: llave, sesión cifrada, vencimiento, reinicio, paro y límite", async ({ ctx, pon, lee, haz, falla }) => {
  const datos = await mkdtemp(join(tmpdir(), "robot-")), nuevos = [], abreUno = async (mas = {}) => { const r = robot({ secreto: S, datos, base, pausaMs: 0, ...mas }); await r.arranca(); await new Promise((k) => r.servidor.listen(0, "127.0.0.1", k)); nuevos.push(r); const u = `http://127.0.0.1:${r.servidor.address().port}`; return async (ruta, x, llave = S) => { const y = await fetch(u + ruta, { method: x ? "POST" : "GET", headers: { authorization: `Bearer ${llave}` }, body: x && JSON.stringify(x) }); return { c: y.status, ...(await y.json()) }; }; };
  try {
    let pide = await abreUno(); assert.equal((await pide("/estado", null, "otra")).c, 401); assert.match((await pide("/estado")).falta, /iniciar la sesión/); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).tipo, "SESION");
    await pon({}); const estado = await ctx.storageState(); assert.match((await pide("/sesion", { archivo: cierra(JSON.stringify(estado), "clave"), clave: "mala" })).error, /clave no abre/);
    assert.equal((await pide("/sesion", { archivo: cierra(JSON.stringify(estado), "clave"), clave: "clave" })).hecho, true); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).responsable, "Ana Uno");
    const guardado = await readFile(join(datos, "sesion.cifrada"), "utf8"); assert.ok(!guardado.includes("Ana")); assert.ok(abre(guardado, S).includes("origins"));
    const dos = await Promise.all([pide("/op", { tipo: "ASIGNAR", lead: LEAD, de: "Ana Uno", a: "Beto Dos" }), pide("/op", { tipo: "ASIGNAR", lead: LEAD, de: "Ana Uno", a: "Carla Cuatro" })]); assert.deepEqual(dos.map((r) => r.c).sort(), [200, 409], "dos a la vez: gana la primera");
    assert.match((await pide("/op", { tipo: "CITA_CANCELAR", lead: LEAD })).error, /sin comprobarse/); assert.match((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD, vence: 1 })).error, /no se hizo/);
    pide = await abreUno({ porHora: 1 }); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).responsable, dos.find((r) => r.c === 200).despues === "Beto Dos" ? "Beto Dós" : "Carla Cuatro", "tras reiniciar sigue con su sesión"); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).tipo, "LIMITE");
    pide = await abreUno({ paro: true }); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).tipo, "PARO");
    await pon({}, "LOGIN"); const pide2 = await abreUno(); const x = await pide2("/sesion", { archivo: cierra(JSON.stringify(await ctx.storageState()), "k"), clave: "k" }); assert.equal(x.tipo, "SESION"); assert.equal((await pide2("/estado")).falta, null, "una sesión mala no quita la buena");
    pide = await abreUno(); nuevos.at(-1).detiene(true); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).tipo, "PARO", "el paro de SALVIA"); nuevos.at(-1).detiene(false);
    const paraYa = robot({ secreto: S, datos, base, pausaMs: 0, acciones: { ...ACCIONES, ASIGNAR: async (p, x, o) => { const toca = p.toca.bind(p); let n = 0; p.toca = async (b) => { await toca(b); if (++n === 1) paraYa.detiene(true); }; return ACCIONES.ASIGNAR(p, x, o); } } }); nuevos.push(paraYa); await paraYa.arranca(); await new Promise((k) => paraYa.servidor.listen(0, "127.0.0.1", k));
    const y = await (await fetch(`http://127.0.0.1:${paraYa.servidor.address().port}/op`, { method: "POST", headers: { authorization: `Bearer ${S}` }, body: JSON.stringify({ tipo: "ASIGNAR", lead: LEAD, a: "Ana Uno" }) })).json(); assert.equal(y.tipo, "PARO", "el paro a media operación llega antes del clic que guarda"); assert.ok(!y.pedido);
    const mala = cierra(JSON.stringify(await ctx.storageState()), S); await writeFile(join(datos, "sesion.cifrada"), mala); pide = await abreUno(); assert.equal((await pide("/op", { tipo: "RESPONSABLE", lead: LEAD })).tipo, "SESION"); pide = await abreUno(); assert.match((await pide("/estado")).falta, /Falta iniciar/, "ni reiniciando insiste con la que ya no sirve");
  } finally { for (const r of nuevos) { r.servidor.closeAllConnections(); r.servidor.close(); await r.apaga(); } }
});
});
