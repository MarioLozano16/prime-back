import { spawn, execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { setTimeout as espera } from "node:timers/promises";
import { chromium } from "playwright";
import { cierra } from "./cofre.js";
import { salidaDe } from "./servidor.js";

/**
 * Abre una ventana para que una persona entre a 21Online con la cuenta del robot. No ve ni guarda la contraseña: solo la sesión que queda, cifrada.
 * La ventana sale a internet por el servidor del robot: entrar en una ciudad y trabajar desde otra es lo que 21Online bloquea como viaje imposible.
 * Uso: npm run entrar [-- <servidor ssh>]
 */
const servidor = process.argv[2] ?? "salvia-robot", PUERTO = 21080; if (!/^[\w][\w.@-]*$/.test(servidor)) throw new Error("Ese servidor no es válido");
const dato = (k) => execFileSync("ssh", [servidor, `sudo sed -n 's/^${k}=//p' /etc/salvia-robot.env`], { encoding: "utf8" }).trim(), salvia = dato("SALVIA_URL"), ip = dato("IP_AUTORIZADA");
if (!ip) throw new Error("El servidor no tiene IP_AUTORIZADA: primero hay que confirmarla con 21Online (docs/ROBOT.md)");
const paso = spawn("ssh", ["-N", "-o", "ExitOnForwardFailure=yes", "-D", `127.0.0.1:${PUERTO}`, servidor], { stdio: ["ignore", "inherit", "inherit"] }); let n;
try {
  await espera(4_000); if (paso.exitCode !== null) throw new Error("No se pudo conectar con el servidor del robot");
  n = await chromium.launch({ headless: false, proxy: { server: `socks5://127.0.0.1:${PUERTO}` } }); const c = await n.newContext({ locale: "es-MX", timezoneId: "America/Mexico_City" });
  const mal = await salidaDe({ salvia, ip, pide: (u) => c.request.get(String(u)) })(); if (mal) throw new Error(mal);
  const p = await c.newPage(); console.log("Entren a 21Online en la ventana, con la cuenta que designó Dirección solo para el robot. Tienen una hora.");
  await p.goto("https://app.21online.lat/#/login"); await p.waitForFunction(() => !!localStorage.getItem("flutter.jwt_token") && !location.hash.startsWith("#/login"), null, { timeout: 3_600_000, polling: 1_000 }); await p.waitForTimeout(8_000);
  const clave = randomBytes(18).toString("base64url"), sobre = cierra(JSON.stringify(await c.storageState({ indexedDB: true })), clave); await n.close();
  await new Promise((si, no) => { const s = spawn("ssh", [servidor, "cd prime-back/robot && sudo docker compose exec -T robot node recibir.js"], { stdio: ["pipe", "inherit", "inherit"] }); s.on("error", no); s.on("close", (x) => (x ? no(new Error("El robot no aceptó la sesión")) : si())); s.stdin.end(JSON.stringify({ archivo: sobre, clave })); });
} finally { await n?.close().catch(() => {}); paso.kill(); }
