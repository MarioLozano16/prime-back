import { createCipheriv, createDecipheriv, randomBytes, scryptSync } from "node:crypto";

/** La sesión de 21Online nunca se guarda ni viaja en claro: AES-256-GCM, y la llave sale de una clave con scrypt. */
export function cierra(texto, clave) {
  const sal = randomBytes(16), iv = randomBytes(12), c = createCipheriv("aes-256-gcm", scryptSync(clave, sal, 32), iv);
  const datos = Buffer.concat([c.update(texto, "utf8"), c.final()]);
  return ["v1", ...[sal, iv, c.getAuthTag(), datos].map((b) => b.toString("base64url"))].join(".");
}
export function abre(sobre, clave) {
  const [v, ...p] = sobre.trim().split("."); if (v !== "v1" || p.length !== 4) throw new Error("Ese archivo no es una sesión del robot");
  const [sal, iv, sello, datos] = p.map((x) => Buffer.from(x, "base64url")), d = createDecipheriv("aes-256-gcm", scryptSync(clave, sal, 32), iv); d.setAuthTag(sello);
  try { return Buffer.concat([d.update(datos), d.final()]).toString("utf8"); } catch { throw new Error("La clave no abre ese archivo"); }
}
