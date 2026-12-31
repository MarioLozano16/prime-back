import assert from "node:assert/strict";
import { test } from "node:test";
import { Pantalla } from "../pantalla.js";
import { salidaDe } from "../servidor.js";

const con = (texto) => async () => ({ text: async () => texto });
test("solo deja abrir 21Online desde la IP autorizada, y ante la duda no", async () => {
  const s = (ip, pide) => salidaDe({ salvia: "https://salvia.invalid", ip, pide })();
  assert.equal(await s("203.0.113.7", con("fl=1\nip=203.0.113.7\nloc=MX\n")), null);
  assert.match(await s("203.0.113.7", con("ip=203.0.113.70\n")), /no está saliendo por la IP autorizada/);
  assert.match(await s("203.0.113.7", con("<html>")), /No se pudo comprobar/);
  assert.match(await s("203.0.113.7", async () => { throw new Error("sin red"); }), /No se pudo comprobar/);
  assert.match(await s(undefined, con("ip=203.0.113.7\n")), /Falta la IP/);
});
test("una cuenta bloqueada lo detiene; una pantalla distinta solo se reintenta", async () => {
  const ve = (t) => new Pantalla({ evaluate: async () => [{ i: 0, t, rol: "" }], url: () => "https://x/#/inicio" }, "").espera(() => null, "su lista", 0);
  await assert.rejects(ve("Su cuenta fue bloqueada temporalmente"), { tipo: "SESION" }); await assert.rejects(ve("Viaje imposible detectado"), { tipo: "SESION" }); await assert.rejects(ve("Otra cosa"), { tipo: "PANTALLA", reintentar: true });
});
