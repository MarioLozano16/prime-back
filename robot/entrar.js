import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { chromium } from "playwright";
import { cierra } from "./cofre.js";

/** Abre una ventana para que una persona entre a 21Online. No ve ni guarda la contraseña: solo la sesión que queda, cifrada. Con un servidor SSH («npm run entrar -- salvia-robot») la manda directo al robot y no deja archivo. */
const servidor = process.argv[2]; if (servidor && !/^[\w][\w.@-]*$/.test(servidor)) throw new Error("Ese servidor no es válido");
const n = await chromium.launch({ headless: false }), c = await n.newContext({ locale: "es-MX", timezoneId: "America/Mexico_City" }), p = await c.newPage();
console.log("Entren a 21Online en la ventana, con la cuenta que designó Dirección para el robot. Tienen 15 minutos.");
try {
  await p.goto("https://app.21online.lat/#/login"); await p.waitForFunction(() => !!localStorage.getItem("flutter.jwt_token") && !location.hash.startsWith("#/login"), null, { timeout: 900_000, polling: 1_000 }); await p.waitForTimeout(8_000);
  const clave = randomBytes(18).toString("base64url"), sobre = cierra(JSON.stringify(await c.storageState({ indexedDB: true })), clave), archivo = resolve("sesion-21online.txt");
  if (servidor) await new Promise((si, no) => { const s = spawn("ssh", [servidor, "cd prime-back/robot && sudo docker compose exec -T robot node recibir.js"], { stdio: ["pipe", "inherit", "inherit"] }); s.on("error", no); s.on("close", (x) => (x ? no(new Error("El robot no aceptó la sesión")) : si())); s.stdin.end(JSON.stringify({ archivo: sobre, clave })); });
  else { await writeFile(archivo, sobre, { mode: 0o600 }); console.log(`\nListo. Súbanlo en SALVIA › Control de asignaciones › Robot › Sesión de 21Online y después bórrenlo.\nArchivo: ${archivo}\nClave: ${clave}\n`); }
} finally { await n.close(); }
