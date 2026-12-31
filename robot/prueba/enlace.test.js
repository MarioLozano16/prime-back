import assert from "node:assert/strict";
import { createServer } from "node:http";
import { test } from "node:test";
import { enlaza } from "../enlace.js";

const abre = (f) => new Promise((si) => { const s = createServer(async (q, r) => { let b = ""; for await (const x of q) b += x; f(q, r, b); }); s.listen(0, "127.0.0.1", () => si([s, `http://127.0.0.1:${s.address().port}`])); });

test("pide trabajo, lo hace una sola vez y entrega la respuesta aunque Salvia se caiga a ratos", async () => {
  const corta = new AbortController(), ops = [], respuestas = [], paros = []; let pedidos = 0, entregas = 0, listo; const fin = new Promise((r) => { listo = r; });
  const [robot, ru] = await abre((q, r, b) => { ops.push([q.method, q.url, b, q.headers.authorization]); r.writeHead(409); r.end('{"error":"no"}'); });
  const [salvia, su] = await abre((q, r, b) => {
    assert.equal(q.headers.authorization, "Bearer s");
    if (q.url.endsWith("/trabajo")) { const n = ++pedidos; if (n === 1) { r.writeHead(503); return r.end(); } if (n === 2) { r.writeHead(200); return r.end('{"id":"1","ruta":"/op","cuerpo":"{\\"tipo\\":\\"X\\"}"}'); } if (n === 3) { r.writeHead(200, { "x-robot-paro": "si" }); return r.end('{"id":"2","ruta":"/estado","cuerpo":null}'); } return setTimeout(() => { r.writeHead(204); r.end(); }, 20); }
    if (++entregas === 1) { r.writeHead(502); return r.end(); } respuestas.push(JSON.parse(b)); r.writeHead(204); r.end(); if (respuestas.length === 2) listo();
  });
  const corre = enlaza({ salvia: su, secreto: "s", robot: ru, corta: corta.signal, esperaMs: 5, detiene: (x) => paros.push(x), log: () => {} }); await fin; corta.abort(); await corre; robot.close(); salvia.close();
  assert.deepEqual(ops.map((o) => o.slice(0, 2)).sort(), [["GET", "/estado"], ["POST", "/op"]]); assert.deepEqual(paros.slice(0, 3), [false, true, false], "una caída no cambia el paro"); assert.deepEqual(respuestas.map((x) => [x.id, x.codigo]).sort(), [["1", 409], ["2", 409]]);
});
test("no habla con Salvia sin cifrar", () => assert.rejects(enlaza({ salvia: "http://ejemplo.com", secreto: "s", robot: "", corta: new AbortController().signal }), /https/));
