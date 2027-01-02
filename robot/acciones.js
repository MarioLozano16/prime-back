import { setTimeout as esp } from "node:timers/promises";
import { Falla, norma } from "./pantalla.js";

const DIAS = ["domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado"], MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
const f = (iso) => { const d = new Date(`${iso}T12:00:00Z`); if (!/^\d{4}-\d\d-\d\d$/.test(iso) || Number.isNaN(+d)) throw new Falla("Fecha no válida", { tipo: "NEGOCIO" }); return { d: d.getUTCDate(), m: d.getUTCMonth(), a: d.getUTCFullYear(), s: d.getUTCDay() }; };
const largo = (iso) => { const x = f(iso); return `${DIAS[x.s]}, ${x.d} de ${MESES[x.m]} de ${x.a}`; }, meses = (iso) => { const x = f(iso); return x.a * 12 + x.m; };
const mas = (iso, n) => new Date(Date.parse(`${iso}T12:00:00Z`) + n * 86_400_000).toISOString().slice(0, 10);
const minutos = (h) => { if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(h ?? "")) throw new Falla("Hora no válida", { tipo: "NEGOCIO" }); return +h.slice(0, 2) * 60 + +h.slice(3); };
const HORAS = /(\d\d:\d\d)\s*[–-]\s*(\d\d:\d\d)/;
const pide = (x, ...ks) => { for (const k of ks) if (typeof x[k] !== "string" || !x[k].trim()) throw new Falla(`Falta ${k}`, { tipo: "NEGOCIO" }); };

/** Un clic que guarda. Lo que falle después ya no se repite: SALVIA solo vuelve a mirar. */
async function guarda(p, n, despues) { if (p.parado()) throw new Falla("El robot está detenido", { tipo: "PARO" }); p.guardando = true; await p.toca(n); try { return await despues(); } catch (e) { e.pedido = e.tipo !== "NEGOCIO"; throw e; } }

async function prospecto(p, lead) {
  if (!/^[\w-]{8,64}$/.test(lead ?? "")) throw new Falla("Ese prospecto no es válido", { tipo: "NEGOCIO" });
  return p.abrir(`/leads/activity-profile/${lead}`, p.busca(/^Asesor asignado: \S/, "button"), "el prospecto con su asesor");
}
/** null: 21Online lo muestra «Sin asignar (Bolsa de Oficina)». */
const responsable = (n) => { const r = n.t.split("\n")[0].replace(/^Asesor asignado: /, "").trim(); return /^Sin asignar\b/i.test(r) ? null : r; };
/** Las dos listas de asesores son iguales. Elegir guarda al instante, sin pedir confirmación: por eso exige un nombre idéntico, único y de esta oficina. */
async function elige(p, titulo, nombre, oficina) {
  const es = (t) => (titulo instanceof RegExp ? titulo.test(t) : t === titulo); await p.espera(p.busca(titulo), `«${titulo}»`); await p.escribe("Buscar asesor...", nombre);
  const xs = await p.quieto((ns) => { const r = ns.filter((n) => n.rol === "button" && n.t.split("\n").length === 2).map((n) => ({ i: n.i, t: n.t })); return ns.some((n) => es(n.t)) && r.length ? r : null; }, `a ${nombre} en la lista`);
  const son = xs.filter((n) => { const [q, o] = n.t.split("\n"); return norma(q) === norma(nombre) && norma(o) === norma(oficina); });
  if (son.length !== 1) throw new Falla(son.length ? "Hay dos asesores con ese nombre en 21Online" : "Ese asesor no aparece en 21Online", { tipo: "NEGOCIO" }); return son[0];
}

export async function RESPONSABLE(p, { lead }) { return { responsable: responsable(await prospecto(p, lead)) }; }

/** de: quien lo tenía cuando se decidió; vacío si no tenía a nadie. Si ya cambió, se respeta. */
export async function ASIGNAR(p, x, { oficina }) {
  pide(x, "lead", "a"); const n = await prospecto(p, x.lead), antes = responsable(n); if (norma(antes ?? "") === norma(x.a)) return { antes, despues: antes, hecho: false };
  if (x.de !== undefined && norma(antes ?? "") !== norma(x.de)) throw new Falla("Cambió de responsable antes: se respeta", { tipo: "NEGOCIO" });
  await p.toca(n); const quien = await elige(p, /^(Reasignar|Asignar) Asesor$/i, x.a, oficina);
  return guarda(p, quien, async () => { await p.espera((ns) => ns.find((m) => m.rol === "button" && m.t.startsWith("Asesor asignado: ") && norma(responsable(m) ?? "") === norma(x.a)), "el cambio de asesor"); return { antes, despues: x.a, hecho: true }; });
}

/** Desde el prospecto, para no confundir conversaciones con el mismo nombre. Abrirla puede marcarla como leída: solo se usa cuando hay que transferir. */
async function charla(p, lead) {
  await prospecto(p, lead); const n = (await p.leer()).find((m) => m.rol === "button" && /^Abrir WhatsApp con el cliente/.test(m.t)); if (!n) return null; await p.toca(n);
  await p.espera(() => /#\/inbox\?conversation=[\w-]+/.test(p.page.url()), "la conversación en la Bandeja").catch((e) => { if (e.tipo === "SESION") throw e; throw new Falla("Ese prospecto no tiene una conversación de WhatsApp en la Bandeja", { tipo: "NEGOCIO" }); });
  await p.espera(p.busca(/^(Cerrar|Reabrir) conversación/, "button"), "la conversación abierta");
  return p.quieto((ns) => { const b = ns.find((m) => m.rol === "button" && /^Atendida por \S/.test(m.t)); return b ? { i: b.i, t: b.t } : ns.some((m) => /^Perfil del lead/.test(m.t)) ? { t: "" } : null; }, "quién atiende la conversación");
}
const atiende = (n) => (n?.t ? n.t.split("\n")[0].replace(/^Atendida por /, "").trim() : null);
export async function CONVERSACION(p, { lead }) { return { atiende: atiende(await charla(p, lead)) }; }
export async function TRANSFERIR(p, x, { oficina }) {
  pide(x, "lead", "a"); const n = await charla(p, x.lead), antes = atiende(n); if (!n) throw new Falla("Ese prospecto no tiene conversación", { tipo: "NEGOCIO" }); if (antes && norma(antes) === norma(x.a)) return { antes, despues: antes, hecho: false };
  if (!antes) throw new Falla("La conversación no tiene a nadie: 21Online la asigna junto con el prospecto", { tipo: "NEGOCIO" }); if (x.de && norma(antes) !== norma(x.de)) throw new Falla("La conversación la atiende otra persona: no se toca", { tipo: "NEGOCIO" });
  await p.toca(n); const quien = await elige(p, "Atiende esta conversación", x.a, oficina);
  return guarda(p, quien, async () => { await p.espera((ns) => ns.find((m) => m.rol === "button" && m.t.startsWith("Atendida por ") && norma(atiende(m)) === norma(x.a)), "el cambio en la conversación"); return { antes, despues: x.a, hecho: true }; });
}

// ---- Guardias
async function alDia(p, iso) {
  const x = f(iso), titulo = (ns) => ns.map((n) => n.t.match(/^([a-z]+) de (\d{4})$/)).find((m) => m && MESES.includes(m[1]));
  for (let i = 0; i < 14; i++) {
    const t = await p.espera(titulo, "el mes de las guardias"), van = +t[2] * 12 + MESES.indexOf(t[1]), falta = meses(iso) - van; if (!falta) break; if (i === 13) throw new Falla("No se pudo llegar a ese mes");
    const flechas = (await p.leer()).filter((n) => n.rol === "button" && !n.t).sort((a, b) => a.x - b.x); if (flechas.length !== 2) throw new Falla("Cambió el calendario de guardias de 21Online");
    await p.toca(flechas[falta > 0 ? 1 : 0]); await p.espera((ns) => titulo(ns)?.[0] !== t[0], "el cambio de mes");
  }
  await p.toca(await p.espera(p.busca(largo(iso), "button"), `el día ${x.d}`)); const dice = `${DIAS[x.s]}, ${x.d} ${MESES[x.m]}`;
  // La página dice cuántos turnos hay: si no se ven todos, no se da por leído.
  return p.quieto((ns) => {
    const k = ns.findIndex((n) => n.t === dice); if (k < 0) return null; if (ns.some((n) => /^No hay guardias/.test(n.t))) return [];
    const son = ns.filter((n) => n.rol === "group" && HORAS.test(n.t)), cuantos = ns.slice(k + 1, k + 3).map((n) => n.t).find((t) => /^\d+$/.test(t)); if (cuantos === undefined || +cuantos !== son.length) return null;
    return son.map((n) => { const l = n.t.split("\n"), j = l.findIndex((s) => HORAS.test(s)), h = l[j].match(HORAS); return { nombre: l[j - 1], fecha: iso, inicio: h[1], fin: h[2], activo: l[j + 1] === "Activo" }; });
  }, `los turnos del ${x.d}`);
}
const guardias = (p) => p.abrir("/agenda/duty-schedule", p.busca("Calendario de Guardias"), "el calendario de guardias");
export async function TURNOS(p, { desde, hasta }) {
  if (meses(hasta) - meses(desde) > 2 || hasta < desde) throw new Falla("Rango no válido", { tipo: "NEGOCIO" }); await guardias(p); const r = [];
  for (let d = desde; d <= hasta; d = mas(d, 1)) r.push(...(await alDia(p, d))); return { turnos: r };
}
async function hora(p, boton, h) {
  await p.toca(await p.espera((ns) => ns.find((n) => n.rol === "button" && boton.test(n.t)), "la hora")); await p.toca(await p.espera(p.busca(/^Cambiar al modo de entrada de texto/, "button"), "la hora para escribirla"));
  await p.escribe("Hora", h.slice(0, 2)); await p.escribe("Minuto", h.slice(3)); await p.toca(await p.espera(p.busca("ACEPTAR", "button"), "ACEPTAR")); await p.espera((ns) => ns.some((n) => n.t.includes(h)) && !ns.some((n) => n.t === "ACEPTAR"), `la hora ${h}`);
}
export async function TURNO(p, x) {
  pide(x, "nombre", "fecha"); if (minutos(x.inicio) >= minutos(x.fin)) throw new Falla("Ese horario no es válido", { tipo: "NEGOCIO" }); await guardias(p); const hay = (await alDia(p, x.fecha)).filter((t) => norma(t.nombre) === norma(x.nombre));
  if (hay.length) { if (hay.some((t) => t.activo && t.inicio === x.inicio && t.fin === x.fin)) return { hecho: false }; throw new Falla("Ya tiene otro turno ese día en 21Online", { tipo: "NEGOCIO" }); }
  await p.toca(await p.espera(p.busca("Agregar turno", "button"), "«Agregar turno»")); await p.espera((ns) => ns.some((n) => n.t === "Nuevo Turno") && ns.some((n) => n.t === largo(x.fecha)), "el turno nuevo con su fecha");
  if (!(await p.leer()).some((n) => n.t === `Hora inicio\n${x.inicio}`)) await hora(p, /^Hora inicio/, x.inicio); if (!(await p.leer()).some((n) => n.t === `Hora fin\n${x.fin}`)) await hora(p, /^Hora fin/, x.fin);
  const suyo = (ns) => ns.filter((n) => norma(n.t.split("\n")[0]) === norma(x.nombre)); let n = suyo(await p.leer()); const { width, height } = p.page.viewportSize();
  for (let i = 0; i < 40 && !n.length; i++) { await p.rueda(width / 2, height / 2, 100); n = suyo(await p.leer()); }
  if (n.length !== 1) throw new Falla(n.length ? "Hay dos asesores con ese nombre en 21Online" : "Ese asesor no aparece en 21Online", { tipo: "NEGOCIO" }); await p.toca(n[0]);
  await p.espera((ns) => { const m = ns.filter((k) => k.marcado); return m.length === 1 && norma(m[0].t.split("\n")[0]) === norma(x.nombre) && ns.some((k) => k.t === `Hora inicio\n${x.inicio}`) && ns.some((k) => k.t === `Hora fin\n${x.fin}`); }, "solo a ese asesor marcado, con su horario");
  return guarda(p, await p.espera(p.busca("Crear turno", "button"), "«Crear turno»"), async () => { await p.espera((ns) => !ns.some((m) => m.t === "Nuevo Turno") && ns.find((m) => m.rol === "group" && norma(m.t).includes(norma(x.nombre)) && m.t.match(HORAS)?.[1] === x.inicio && m.t.match(HORAS)?.[2] === x.fin), "el turno guardado"); return { hecho: true }; });
}

// ---- Citas
async function equipo(p, iso) {
  const x = f(iso); await p.abrir("/appointments", p.busca("Mes", "button"), "el calendario"); await p.toca(await p.espera(p.busca("Mes", "button"), "«Mes»"));
  const dia = largo(iso); for (let i = 0; ; i++) {
    const xs = await p.quieto((ns) => { const r = ns.filter((n) => /^\S+, \d+ de \S+ de \d{4}$/.test(n.t)); return r.length > 27 ? r.map((n) => ({ i: n.i, t: n.t })) : null; }, "los días del mes"), esta = xs.find((n) => n.t === dia); if (esta) { await p.toca(esta); break; }
    const medio = xs[15].t.match(/de (\S+) de (\d{4})$/), falta = meses(iso) - (+medio[2] * 12 + MESES.indexOf(medio[1])); if (!falta || i > 12) throw new Falla("No se pudo llegar a ese día"); const era = JSON.stringify(xs.map((n) => n.t));
    await p.toca(await p.espera(p.busca(falta > 0 ? "Próxima página" : "Página anterior", "button"), "el cambio de mes")); await p.espera((ns) => { const y = ns.filter((n) => /^\S+, \d+ de \S+ de \d{4}$/.test(n.t)).map((n) => n.t); return y.length > 27 && JSON.stringify(y) !== era; }, "otro mes");
  }
  await esp(600); await p.toca(await p.espera(p.busca("Equipo", "button"), "«Equipo»")); const dice = new RegExp(`^Equipo — 0?${x.d} ${MESES[x.m].slice(0, 3)}\\S* ${x.a}`);
  await p.espera(p.busca(dice), "la agenda del equipo de ese día"); return p.quieto(filas, "la agenda del equipo");
}
/** Cada cita va en la fila de su asesor: se une por la altura. Lo privado llega solo con su horario. */
export function filas(ns) {
  const horas = ns.filter((n) => /^\d\d:00$/.test(n.t)), quienes = ns.filter((n) => !n.rol && !HORAS.test(n.t) && /^\S+( \S+)+$/.test(n.t) && horas.length && n.x < horas[0].x && n.y > horas[0].y); if (horas.length < 10 || quienes.length < 2) return null;
  const alto = Math.abs(quienes[1].y - quienes[0].y) || 80, r = quienes.map((q) => ({ nombre: q.t, y: q.y + q.h / 2, citas: [] }));
  for (const n of ns) { const h = n.t.match(HORAS); if (!h || n.rol === "tabpanel") continue; const c = n.y + n.h / 2, q = r.find((k) => Math.abs(k.y - c) < alto / 2); if (!q) return null; q.citas.push({ titulo: n.t.replace(HORAS, "").trim(), inicio: h[1], fin: h[2] }); }
  return r;
}
export async function AGENDA(p, { fecha }) { return { asesores: (await equipo(p, fecha)).map(({ nombre, citas }) => ({ nombre, citas })) }; }

/** El título lleva el final de la llave del prospecto: así se reconoce la cita sin enseñar sus datos en la agenda del equipo. */
export const folio = (lead) => `SALVIA ${lead.slice(-12)}`;
async function fila(p, nombre) {
  const mira = async () => { const ns = await p.leer(), q = filas(ns)?.filter((k) => norma(k.nombre) === norma(nombre)) ?? []; if (q.length !== 1) throw new Falla(q.length ? "Hay dos asesores con ese nombre" : "Ese asesor no aparece en la agenda", { tipo: "NEGOCIO" }); return { q: q[0], ns }; };
  let v = await mira(); const alto = p.page.viewportSize().height; for (let i = 0; i < 30 && (v.q.y > alto - 60 || v.q.y < 300); i++) { await p.rueda(900, alto - 200, v.q.y > alto - 60 ? 160 : -160); v = await mira(); }
  if (v.q.y > alto - 60 || v.q.y < 300) throw new Falla("No se pudo mostrar la fila de ese asesor"); return v;
}
async function forma(p, x) {
  const d = f(x.fecha), corta = `${DIAS[d.s].slice(0, 3)} ${d.d} ${MESES[d.m].slice(0, 3)} ${d.a}`; if (!(await p.leer()).some((n) => n.t.endsWith(corta))) throw new Falla("La forma no trae ese día");
  if (!(await p.leer()).some((n) => n.rol === "button" && n.t.endsWith(x.inicio))) await hora(p, /\n?\d\d:\d\d$/, x.inicio);
  const dura = { 30: "30min", 45: "45min", 60: "1h", 90: "1h 30m", 120: "2h" }[minutos(x.fin) - minutos(x.inicio)]; await p.toca(await p.espera((ns) => ns.find((n) => n.rol === "button" && n.t.split("\n").at(-1) === dura), "la duración"));
}
const valida = (x) => { pide(x, "nombre", "lead", "fecha"); if (![30, 45, 60, 90, 120].includes(minutos(x.fin) - minutos(x.inicio))) throw new Falla("21Online solo acepta 30, 45, 60, 90 o 120 minutos", { tipo: "NEGOCIO" }); };
const cierra = (p, x, boton) => guarda(p, boton, async () => {
  const r = await p.espera((ns) => ns.some((n) => n.t === "Fuera de horario") ? "FUERA" : !ns.some((n) => /^(Nuevo|Editar) evento$/.test(n.t)) && "BIEN", "la cita guardada");
  if (r === "FUERA") { await p.toca(await p.espera(p.busca("Cancelar", "button"), "«Cancelar»")); throw new Falla("Está fuera del horario de ese asesor en 21Online", { tipo: "NEGOCIO" }); }
  await p.espera((ns) => filas(ns)?.find((q) => norma(q.nombre) === norma(x.nombre))?.citas.some((c) => c.titulo.includes(folio(x.lead)) && c.inicio === x.inicio), "la cita en la agenda del asesor"); return { hecho: true };
});
export async function CITA_CREAR(p, x) {
  valida(x); await equipo(p, x.fecha); const { q, ns } = await fila(p, x.nombre), a = minutos(x.inicio), b = minutos(x.fin); if (q.citas.some((c) => c.titulo.includes(folio(x.lead)) && c.inicio === x.inicio)) return { hecho: false };
  if (q.citas.some((c) => minutos(c.inicio) < b && minutos(c.fin) > a)) throw new Falla("El asesor ya tiene algo a esa hora", { tipo: "NEGOCIO" });
  // Tocar su fila es lo que pone la cita a su nombre; la columna se saca de los encabezados, en un hueco libre.
  const col = ns.filter((n) => /^\d\d:00$/.test(n.t) && n.x > 400 && n.x < p.page.viewportSize().width - 150).find((n) => !q.citas.some((c) => minutos(c.inicio) < minutos(n.t) + 60 && minutos(c.fin) > minutos(n.t))); if (!col) throw new Falla("La agenda de ese día está llena", { tipo: "NEGOCIO" });
  await p.page.mouse.click(col.x + col.w / 2 + 40, q.y); await p.espera(p.busca("Nuevo evento"), "«Nuevo evento»"); await p.escribe("Título del evento", `${x.titulo || "Visita"} · ${folio(x.lead)}`); await forma(p, x);
  await p.escribe("Descripción (opcional)", `${p.base}/#/leads/activity-profile/${x.lead}`); return cierra(p, x, await p.espera(p.busca("Guardar evento", "button"), "«Guardar evento»"));
}
async function detalle(p, x) {
  await equipo(p, x.fecha); await fila(p, x.nombre); const n = (await p.leer()).filter((m) => m.t.includes(folio(x.lead)) && HORAS.test(m.t)); if (n.length !== 1) throw new Falla(n.length ? "Hay dos citas de ese prospecto ese día" : "Esa cita ya no aparece", { tipo: "NEGOCIO" });
  await p.toca(n[0]); await p.espera((ns) => ns.some((m) => m.t === "Editar") && ns.some((m) => m.t.includes(folio(x.lead))), "el detalle de la cita");
}
// shortcut: solo cambia la hora dentro del mismo día; para otro día falta comprobar cómo se escribe la fecha en 21Online.
export async function CITA_MOVER(p, x) {
  valida(x); await detalle(p, x); await p.toca(await p.espera(p.busca("Editar", "button"), "«Editar»")); await p.espera(p.busca("Editar evento"), "«Editar evento»");
  await forma(p, x); return cierra(p, x, await p.espera(p.busca("Guardar cambios", "button"), "«Guardar cambios»"));
}
export async function CITA_CANCELAR(p, x) {
  pide(x, "nombre", "lead", "fecha"); await detalle(p, x);
  return guarda(p, await p.espera(p.busca("Cancelar cita", "button"), "«Cancelar cita»"), async () => { await p.espera((ns) => !ns.some((n) => n.t === "Cancelar cita") || ns.some((n) => /Cancelada/.test(n.t)), "la cita cancelada"); return { hecho: true }; });
}
export const LEEN = new Set(["RESPONSABLE", "CONVERSACION", "TURNOS", "AGENDA"]), CITAS = new Set(["CITA_CREAR", "CITA_MOVER", "CITA_CANCELAR"]);
export const ACCIONES = { RESPONSABLE, ASIGNAR, CONVERSACION, TRANSFERIR, TURNOS, TURNO, AGENDA, CITA_CREAR, CITA_MOVER, CITA_CANCELAR };
