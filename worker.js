var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// public/cerebro.js
var ETAPAS = ["Nuevo", "Contactado", "Calificado", "Visita", "Propuesta", "Negociaci\xF3n", "Cerrado ganado", "Cerrado perdido", "Otro"];
var TIPOS = ["Comprador", "Vendedor", "Arrendatario", "Arrendador", "Sin tipo"];
var ESTADOS_ASESOR = ["activo", "pausa", "apagado"];
var MIN = 6e4;
var limpio = /* @__PURE__ */ __name((s) => String(s ?? "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").trim().toLowerCase().replace(/\s+/g, " "), "limpio");
var buscar = /* @__PURE__ */ __name((lista, texto2) => lista.find((x) => limpio(x) === limpio(texto2)) ?? null, "buscar");
var etapaDe = /* @__PURE__ */ __name((t) => buscar(ETAPAS, t), "etapaDe");
var tipoDe = /* @__PURE__ */ __name((t) => limpio(t) === "" ? "Sin tipo" : buscar(TIPOS, t), "tipoDe");
var entero = /* @__PURE__ */ __name((n) => Number.isInteger(n) && n >= 0, "entero");
var texto = /* @__PURE__ */ __name((s, max = 80) => typeof s === "string" && s.trim() !== "" && s.length <= max, "texto");
var suma = /* @__PURE__ */ __name((a) => a.reduce((x, y) => x + y, 0), "suma");
var repetidos = /* @__PURE__ */ __name((a) => new Set(a).size !== a.length, "repetidos");
var dia = /* @__PURE__ */ __name((ms) => new Intl.DateTimeFormat("en-CA", { timeZone: "America/Mexico_City" }).format(ms), "dia");
var identificador = /* @__PURE__ */ __name((s) => typeof s === "string" && /^[\w-]{1,80}$/.test(s) && !/^[\d_-]{10,}$/.test(s), "identificador");
var personal = /* @__PURE__ */ __name((s) => /[^\s@]+@[^\s@]+\.[a-z]/i.test(s) || /\d(?:[^\da-zà-ÿ]{0,3}\d){9,}/i.test(s.replace(/\d{1,3}(?:,\d{3})+(?![\d,])/g, "")), "personal");
function traeDatosPersonales(v, clave = "", fondo = 0) {
  if (fondo > 12) return true;
  if (typeof v === "number") return Math.abs(v) >= 1e9;
  if (typeof v === "string") return clave === "id" && identificador(v) ? false : clave.endsWith("_en") && Number.isFinite(Date.parse(v)) ? false : personal(v);
  return v !== null && typeof v === "object" && Object.entries(v).some(([k, x]) => !Array.isArray(v) && personal(k) || traeDatosPersonales(x, Array.isArray(v) ? clave : k, fondo + 1));
}
__name(traeDatosPersonales, "traeDatosPersonales");
var SECCIONES = {
  bot(s) {
    if (!["abierta", "cerrada"].includes(s.sesion)) return { motivo: "No se sabe si la sesi\xF3n de 21Online est\xE1 abierta" };
    for (const k of ["cola", "fichas_hora", "tareas_fallidas", "envios_fallidos"]) if (!entero(s[k])) return { motivo: `Falta o no es v\xE1lido: ${k}` };
    return { datos: { sesion: s.sesion, cola: s.cola, fichas_hora: s.fichas_hora, tareas_fallidas: s.tareas_fallidas, envios_fallidos: s.envios_fallidos } };
  },
  etapas(s, previa, l) {
    if (l.bot?.sesion !== "abierta") return { motivo: "La sesi\xF3n de 21Online est\xE1 cerrada" };
    if (!Array.isArray(s.conteos) || !s.conteos.length) return { motivo: "21Online devolvi\xF3 una lista vac\xEDa" };
    const conteos = [];
    for (const c of s.conteos) {
      const etapa = etapaDe(c?.etapa), tipo = tipoDe(c?.tipo);
      if (!etapa) return { motivo: `Etapa desconocida: ${String(c?.etapa).slice(0, 30)}` };
      if (!tipo) return { motivo: `Tipo de cliente desconocido: ${String(c?.tipo).slice(0, 30)}` };
      if (!entero(c.n) || !entero(c.detenidos) || c.detenidos > c.n) return { motivo: `Cantidades imposibles en ${etapa}` };
      conteos.push({ etapa, tipo, n: c.n, detenidos: c.detenidos });
    }
    if (repetidos(conteos.map((c) => c.etapa + c.tipo))) return { motivo: "Hay etapas contadas dos veces" };
    const total = suma(conteos.map((c) => c.n));
    if (total !== s.total) return { motivo: `Lectura incompleta: se leyeron ${total} de ${s.total}` };
    const antes = previa ? suma(previa.conteos.map((c) => c.n)) : 0;
    if (antes >= 20 && total < antes / 2) return { motivo: `El total baj\xF3 de ${antes} a ${total} de golpe` };
    const detalle = {};
    for (const [k, d] of Object.entries(s.detalle ?? {})) {
      const etapa = etapaDe(k);
      const ok = etapa && Array.isArray(d?.indicadores) && d.indicadores.every((i) => texto(i?.v, 20) && texto(i?.e)) && texto(d.titulo) && Array.isArray(d.desglose) && d.desglose.every((x) => texto(x?.n) && entero(x.v));
      if (!ok) return { motivo: `Indicadores ilegibles en ${String(k).slice(0, 30)}` };
      detalle[etapa] = { indicadores: d.indicadores.map(({ v, e }) => ({ v, e })), titulo: d.titulo, desglose: d.desglose.map(({ n, v }) => ({ n, v })) };
    }
    const lista = /* @__PURE__ */ __name((a) => Array.isArray(a) ? a : [], "lista");
    const avance = lista(s.avance).map((a) => ({ etapa: etapaDe(a?.etapa), entraron: a?.entraron, pasaron: a?.pasaron }));
    if (avance.some((a) => !a.etapa || !entero(a.entraron) || !entero(a.pasaron) || a.pasaron > a.entraron)) return { motivo: "El avance entre etapas no cuadra" };
    const pares = /* @__PURE__ */ __name((a) => lista(a).map((x) => ({ n: x?.n, v: x?.v })), "pares");
    const origen = pares(s.origen), faltantes = pares(s.faltantes);
    if ([...origen, ...faltantes].some((x) => !texto(x.n) || !entero(x.v))) return { motivo: "Origen o datos faltantes ilegibles" };
    if (suma(origen.map((x) => x.v)) > total) return { motivo: "El origen suma m\xE1s clientes de los que hay" };
    if (faltantes.some((x) => x.v > total)) return { motivo: "Faltan m\xE1s datos que clientes" };
    return { datos: { conteos, detalle, avance, origen, faltantes } };
  },
  equipo(s, previa) {
    if (!Array.isArray(s.asesores) || !s.asesores.length) return { motivo: "La lista de asesores lleg\xF3 vac\xEDa" };
    if (previa && s.asesores.length < previa.asesores.length / 2) return { motivo: "Desapareci\xF3 m\xE1s de la mitad de los asesores" };
    if (repetidos(s.asesores.map((a) => a?.id))) return { motivo: "Hay un asesor repetido" };
    const asesores = [];
    for (const a of s.asesores) {
      if (!identificador(a?.id) || !texto(a.nombre) || !ESTADOS_ASESOR.includes(a.estado)) return { motivo: "Un asesor lleg\xF3 con datos ilegibles" };
      if (!entero(a.recibidos) || !entero(a.contactados) || a.contactados > a.recibidos) return { motivo: `Los n\xFAmeros de ${a.nombre} no cuadran` };
      if (!Array.isArray(a.faltas)) return { motivo: `No se pudieron leer las faltas de ${a.nombre}` };
      const vistas = /* @__PURE__ */ new Set();
      const faltas = a.faltas.filter((f) => f?.lectura_ok === true && identificador(f.id) && texto(f.cliente) && texto(f.motivo, 160) && !vistas.has(f.cliente) && vistas.add(f.cliente));
      asesores.push({
        id: a.id,
        nombre: a.nombre,
        estado: a.estado,
        motivo: texto(a.motivo, 160) ? a.motivo : "",
        recibidos: a.recibidos,
        contactados: a.contactados,
        relevos: entero(a.relevos) ? a.relevos : 0,
        faltas: faltas.map(({ id, cliente, motivo }) => ({ id, cliente, motivo })),
        descartadas: a.faltas.length - faltas.length
      });
    }
    return { datos: { asesores } };
  },
  clientes(s, previa, l, ahora, vigente2) {
    if (!vigente2.equipo) return { motivo: "Falta la lista del equipo para comprobarlos" };
    if (!Array.isArray(s.lista)) return { motivo: "No lleg\xF3 la lista de clientes" };
    if (!s.lista.length && previa?.lista.length && dia(Date.parse(previa.leida_en)) === dia(ahora)) return { motivo: "La lista de hoy lleg\xF3 vac\xEDa" };
    if (repetidos(s.lista.map((c) => c?.id))) return { motivo: "Hay un cliente repetido" };
    const ids = new Set(vigente2.equipo.asesores.map((a) => a.id));
    const lista = [];
    for (const c of s.lista) {
      if (!identificador(c?.id) || !texto(c.nombre, 30) || !/^\d{4}$/.test(c.fin4) || !texto(c.canal, 30) || !Number.isFinite(Date.parse(c.llegada_en))) return { motivo: "Un cliente lleg\xF3 con datos ilegibles" };
      if (!["espera", "contactado", "no_cliente"].includes(c.estado) || !Array.isArray(c.asesores)) return { motivo: `Estado desconocido en ${c.nombre} \xB7 ${c.fin4}` };
      if (c.asesores.some((a) => !ids.has(a))) return { motivo: `${c.nombre} \xB7 ${c.fin4} est\xE1 con alguien que no es del equipo` };
      lista.push({
        id: c.id,
        nombre: c.nombre,
        fin4: c.fin4,
        canal: c.canal,
        llegada_en: c.llegada_en,
        asesores: [...new Set(c.asesores)],
        estado: c.estado,
        porque: texto(c.porque) ? c.porque : "Sin motivo registrado",
        detalle: texto(c.detalle, 160) ? c.detalle : "",
        reloj_en: Number.isFinite(Date.parse(c.reloj_en)) ? c.reloj_en : c.llegada_en,
        minutos: c.estado === "contactado" && entero(c.minutos) ? c.minutos : null
      });
    }
    return { datos: { lista } };
  }
};
function revisarLectura(l, previa = null, ahora = Date.now()) {
  const no2 = /* @__PURE__ */ __name((m) => ({ estado: "rechazada", motivos: [m], vigente: previa }), "no");
  if (l === null || typeof l !== "object" || Array.isArray(l)) return no2("No lleg\xF3 una lectura, lleg\xF3 otra cosa");
  if (!identificador(l.id)) return no2("La lectura no trae un identificador v\xE1lido");
  if (typeof l.leida_en !== "string" || !/T.*(Z|[+-]\d\d:\d\d)$/.test(l.leida_en) || !Number.isFinite(Date.parse(l.leida_en))) return no2("La hora de la lectura no es v\xE1lida o no dice su zona");
  const t = Date.parse(l.leida_en);
  if (t > ahora + 2 * MIN) return no2("La lectura viene del futuro: revisa el reloj del Mac");
  if (t < ahora - 10 * MIN) return no2("La lectura es vieja");
  if (previa && t <= Date.parse(previa.leida_en)) return no2("Ya hay una lectura m\xE1s reciente");
  if (traeDatosPersonales(l)) return no2("La lectura trae un tel\xE9fono o correo completo");
  const vigente2 = { leida_en: l.leida_en }, avisos = [];
  for (const [nombre, revisar] of Object.entries(SECCIONES)) {
    const s = l[nombre], antes = previa?.[nombre] ?? null;
    if (nombre === "etapas" && s === void 0 && !antes) {
      vigente2.etapas = null;
      continue;
    }
    let r = { motivo: "No se pudo leer" };
    if (s !== null && typeof s === "object" && !s.error) try {
      r = revisar(s, antes, l, ahora, vigente2);
    } catch {
      r = { motivo: "Lleg\xF3 con un formato que no se entiende" };
    }
    vigente2[nombre] = r.datos ? { ...r.datos, leida_en: l.leida_en } : antes;
    if (r.motivo) avisos.push({ seccion: nombre, motivo: r.motivo });
  }
  vigente2.avisos = avisos;
  return { estado: avisos.length ? "revision" : "aceptada", motivos: avisos.map((a) => `${a.seccion}: ${a.motivo}`), vigente: vigente2 };
}
__name(revisarLectura, "revisarLectura");
function resumen(e, tipo = null) {
  const c = (e?.etapas?.conteos ?? []).filter((x) => !tipo || x.tipo === tipo);
  const filas = ETAPAS.map((etapa) => ({ etapa, n: suma(c.filter((x) => x.etapa === etapa).map((x) => x.n)), detenidos: suma(c.filter((x) => x.etapa === etapa).map((x) => x.detenidos)) }));
  const proceso = filas.slice(0, 6);
  return {
    filas,
    proceso: suma(proceso.map((f) => f.n)),
    detenidos: suma(proceso.map((f) => f.detenidos)),
    ganados: filas[6].n,
    perdidos: filas[7].n,
    atora: proceso.reduce((a, b) => b.detenidos > a.detenidos ? b : a)
  };
}
__name(resumen, "resumen");
var ACCIONES = {
  apagar: "Apagar asesor",
  prender: "Prender asesor",
  reiniciar_faltas: "Reiniciar faltas",
  quitar_falta: "Quitar falta",
  asignar: "Asignar cliente",
  al_reparto: "Mandar al reparto",
  ya_atendido: "Ya lo atendi\xF3",
  no_es_cliente: "No es cliente"
};
var CAMPOS = { apagar: ["asesor"], prender: ["asesor"], reiniciar_faltas: ["asesor"], quitar_falta: ["asesor", "falta"], asignar: ["cliente", "asesor"], ya_atendido: ["cliente", "asesor"], al_reparto: ["cliente"], no_es_cliente: ["cliente"] };
var datosDeOrden = /* @__PURE__ */ __name((o) => Object.fromEntries(CAMPOS[o.accion].map((k) => [k, o[k]])), "datosDeOrden");
var objetoDeOrden = /* @__PURE__ */ __name((d) => d.cliente ?? d.asesor, "objetoDeOrden");
function revisarOrden(o, e, ahora = Date.now()) {
  if (o === null || typeof o !== "object") return "La orden no es v\xE1lida";
  if (typeof o.id !== "string" || !/^[0-9a-f-]{36}$/.test(o.id)) return "La orden no trae identificador";
  if (typeof o.accion !== "string" || !Object.hasOwn(ACCIONES, o.accion)) return "Esa acci\xF3n no existe";
  if (!texto(o.motivo, 200) || o.motivo.trim().length < 3) return "Escribe el motivo";
  if (traeDatosPersonales({ motivo: o.motivo })) return "Quita el tel\xE9fono o correo del motivo";
  const asesor = e?.equipo?.asesores.find((a) => a.id === o.asesor), cliente = e?.clientes?.lista.find((c) => c.id === o.cliente);
  const usa = CAMPOS[o.accion];
  if (usa.includes("asesor") && !asesor) return "No encuentro a ese asesor";
  if (usa.includes("cliente") && !cliente) return "No encuentro a ese cliente";
  if (usa.includes("asesor") && ahora - Date.parse(e.equipo.leida_en) > 5 * MIN || usa.includes("cliente") && ahora - Date.parse(e.clientes.leida_en) > 5 * MIN) return "Los datos tienen m\xE1s de 5 minutos. Espera la siguiente lectura";
  if (o.accion === "apagar" && asesor.estado === "apagado") return `${asesor.nombre} ya est\xE1 apagado`;
  if (o.accion === "prender" && asesor.estado === "activo") return `${asesor.nombre} ya est\xE1 activo`;
  if (o.accion === "reiniciar_faltas" && !asesor.faltas.length) return `${asesor.nombre} no tiene faltas hoy`;
  if (o.accion === "quitar_falta" && !asesor.faltas.some((f) => f.id === o.falta)) return "Esa falta ya no existe";
  if (o.accion === "asignar" && asesor.estado !== "activo") return `${asesor.nombre} no est\xE1 recibiendo clientes`;
  if (o.accion === "al_reparto" && cliente.estado === "contactado") return "Un asesor ya platica con este cliente: no se reasigna";
  return null;
}
__name(revisarOrden, "revisarOrden");

// src/entrada.js
var MIN2 = 6e4;
var DIA = 24 * 60 * MIN2;
var GALLETA = "__Host-jl";
var DUENO = "mario";
var enc = new TextEncoder();
var b64 = /* @__PURE__ */ __name((u) => btoa(String.fromCharCode(...u)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, ""), "b64");
var malo = /* @__PURE__ */ __name(() => {
  throw new Error("formato");
}, "malo");
var bytes = /* @__PURE__ */ __name((s) => typeof s === "string" && /^[\w-]{1,4000}$/.test(s) && s.length % 4 !== 1 ? Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0)) : malo(), "bytes");
var sha = /* @__PURE__ */ __name(async (x) => new Uint8Array(await crypto.subtle.digest("SHA-256", typeof x === "string" ? enc.encode(x) : x)), "sha");
var huella = /* @__PURE__ */ __name(async (x) => b64(await sha(x)), "huella");
var iguales = /* @__PURE__ */ __name((a, b) => {
  let d = a.length ^ b.length;
  for (let i = 0; i < a.length; i++) d |= a[i] ^ b[i];
  return d === 0;
}, "iguales");
var configurado = /* @__PURE__ */ __name((env) => typeof env.LLAVE_BOT === "string" && env.LLAVE_BOT.length >= 32, "configurado");
async function identidad(req, env, ahora) {
  const credencial = req.headers.get("authorization");
  if (credencial !== null) return configurado(env) && iguales(await sha(credencial), await sha(`Bearer ${env.LLAVE_BOT}`)) ? { rol: "bot" } : null;
  const sesion = (req.headers.get("cookie") ?? "").split(/;\s*/).find((c) => c.startsWith(`${GALLETA}=`))?.slice(GALLETA.length + 1);
  if (!sesion || !/^[\w-]{43}$/.test(sesion)) return null;
  const f = await env.DB.prepare("SELECT p.id, p.nombre, p.rol, e.id AS equipo FROM sesiones s JOIN equipos e ON e.id = s.equipo JOIN personas p ON p.id = e.persona WHERE s.huella = ? AND s.vence > ?").bind(await huella(sesion), ahora).first();
  return f ? {
    rol: f.rol,
    persona: f.id,
    nombre: f.nombre,
    equipo: f.equipo,
    dueno: f.id === DUENO,
    ordena: f.rol === "direccion" && env.ORDENES === "si"
  } : null;
}
__name(identidad, "identidad");
async function abrirSesion(db, equipo, ahora) {
  const s = b64(crypto.getRandomValues(new Uint8Array(32)));
  await db.prepare("DELETE FROM sesiones WHERE vence <= ?").bind(ahora).run();
  await db.prepare("INSERT INTO sesiones VALUES (?, ?, ?)").bind(await huella(s), equipo, ahora + DIA).run();
  return { estado: 200, datos: { estado: "dentro" }, galleta: `${GALLETA}=${s}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=${DIA / 1e3}` };
}
__name(abrirSesion, "abrirSesion");
async function firmar(env, t) {
  const k = await crypto.subtle.importKey("raw", await sha(`reto:${env.LLAVE_BOT}`), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", k, t));
}
__name(firmar, "firmar");
async function nuevoReto(env, ahora) {
  const t = new Uint8Array(24);
  crypto.getRandomValues(t.subarray(0, 16));
  new DataView(t.buffer).setBigUint64(16, BigInt(ahora));
  return b64(new Uint8Array([...t, ...await firmar(env, t)]));
}
__name(nuevoReto, "nuevoReto");
async function retoVigente(env, reto, ahora) {
  const r = bytes(reto);
  if (r.length !== 56 || !iguales(r.subarray(24), await firmar(env, r.subarray(0, 24)))) return false;
  const edad = ahora - Number(new DataView(r.buffer).getBigUint64(16));
  return edad >= 0 && edad < 5 * MIN2;
}
__name(retoVigente, "retoVigente");
var gastar = /* @__PURE__ */ __name(async (db, que, ahora) => (await db.prepare("INSERT INTO usados VALUES (?, ?) ON CONFLICT DO NOTHING").bind(que, ahora).run()).meta.changes === 1, "gastar");
var ALGORITMOS = { "-7": [{ name: "ECDSA", namedCurve: "P-256" }, { name: "ECDSA", hash: "SHA-256" }], "-257": [{ name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, { name: "RSASSA-PKCS1-v1_5" }] };
async function revisarRespuesta(c, tipo, url, env, ahora) {
  const cliente = bytes(c.cliente), datos = bytes(c.datos), j = JSON.parse(new TextDecoder().decode(cliente));
  if (j === null || typeof j !== "object") malo();
  if (j.type !== tipo || j.origin !== url.origin || j.crossOrigin === true || !await retoVigente(env, j.challenge, ahora)) return null;
  if (datos.length < 37 || !iguales(datos.subarray(0, 32), await sha(url.hostname)) || (datos[32] & 5) !== 5) return null;
  return { cliente, datos, reto: j.challenge, contador: new DataView(datos.buffer).getUint32(33) };
}
__name(revisarRespuesta, "revisarRespuesta");
function sinDer(der) {
  let p = 2;
  const numero = /* @__PURE__ */ __name(() => {
    if (der[p] !== 2) malo();
    let v = der.subarray(p + 2, p + 2 + der[p + 1]);
    p += 2 + der[p + 1];
    while (v.length > 32 && v[0] === 0) v = v.subarray(1);
    if (!v.length || v.length > 32) malo();
    const o = new Uint8Array(32);
    o.set(v, 32 - v.length);
    return o;
  }, "numero");
  if (der[0] !== 48 || der[1] !== der.length - 2) malo();
  const r = new Uint8Array([...numero(), ...numero()]);
  return p === der.length ? r : malo();
}
__name(sinDer, "sinDer");
var no = /* @__PURE__ */ __name((error, estado = 401) => ({ estado, datos: { error } }), "no");
var limpiarCodigo = /* @__PURE__ */ __name((s) => typeof s === "string" ? s.replace(/[\s-]/g, "").slice(0, 100) : "", "limpiarCodigo");
async function alta(c, url, env, ahora) {
  const r = await revisarRespuesta(c, "webauthn.create", url, env, ahora), id = bytes(c.id), alg = Object.hasOwn(ALGORITMOS, String(c.alg)) && ALGORITMOS[c.alg];
  if (!r || !alg || !(r.datos[32] & 64) || r.datos.length < 55 + id.length || new DataView(r.datos.buffer).getUint16(53) !== id.length || !iguales(r.datos.subarray(55, 55 + id.length), id)) return no("No se pudo registrar este equipo");
  await crypto.subtle.importKey("spki", bytes(c.publica), alg[0], false, ["verify"]);
  const codigo = limpiarCodigo(c.codigo), inicial = limpiarCodigo(env.CODIGO_ALTA).toLowerCase();
  const esInicial = inicial.length >= 20 && iguales(await sha(codigo.toLowerCase()), await sha(inicial));
  if (await env.DB.prepare("SELECT 1 AS si FROM equipos WHERE id = ?").bind(c.id).first()) return no("Ese equipo ya est\xE1 registrado", 409);
  const h = esInicial ? `codigo:${await huella(inicial)}` : await huella(codigo.toUpperCase());
  const equipo = [c.id, c.publica, Number(c.alg), r.contador, ahora], q = /* @__PURE__ */ __name((sql, ...v) => env.DB.prepare(sql).bind(...v), "q");
  const pasos = esInicial ? [
    q("INSERT INTO personas VALUES (?, 'Mario', 'direccion') ON CONFLICT DO NOTHING", DUENO),
    q("INSERT INTO equipos SELECT ?, id, ?, ?, ?, ? FROM personas WHERE id = ? AND NOT EXISTS (SELECT 1 FROM usados WHERE que = ?)", ...equipo, DUENO, h),
    q("INSERT INTO usados SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM usados WHERE que = ?)", h, ahora, h)
  ] : [
    q("INSERT INTO equipos SELECT ?, p.id, ?, ?, ?, ? FROM invitaciones i JOIN personas p ON p.id = i.persona WHERE i.huella = ? AND i.vence > ?", ...equipo, h, ahora),
    q("DELETE FROM invitaciones WHERE huella = ?", h)
  ];
  const hecho = await env.DB.batch(pasos);
  if (hecho[esInicial ? 1 : 0].meta.changes !== 1) return no(esInicial ? "Ese c\xF3digo ya se us\xF3. Pon uno nuevo en Cloudflare" : inicial && inicial.length < 20 ? "La clave CODIGO_ALTA de Cloudflare es muy corta. C\xE1mbiala por una de 20 letras y n\xFAmeros o m\xE1s" : "El c\xF3digo no es correcto o ya venci\xF3");
  return abrirSesion(env.DB, c.id, ahora);
}
__name(alta, "alta");
async function entrar(c, url, env, ahora) {
  const r = await revisarRespuesta(c, "webauthn.get", url, env, ahora);
  const e = r && typeof c.id === "string" && await env.DB.prepare("SELECT publica, alg, contador FROM equipos WHERE id = ?").bind(c.id).first();
  if (!e) return no("No reconozco este equipo");
  const [importar, verificar] = ALGORITMOS[e.alg], f = bytes(c.firma);
  const llave = await crypto.subtle.importKey("spki", bytes(e.publica), importar, false, ["verify"]);
  const firmado = new Uint8Array([...r.datos, ...await sha(r.cliente)]);
  if (!await crypto.subtle.verify(verificar, llave, e.alg === -7 ? sinDer(f) : f, firmado)) return no("No reconozco este equipo");
  if (!await gastar(env.DB, `reto:${r.reto}`, ahora)) return no("Intenta otra vez");
  if ((r.contador || e.contador) && !(await env.DB.prepare("UPDATE equipos SET contador = ? WHERE id = ? AND contador < ?").bind(r.contador, c.id, r.contador).run()).meta.changes) return no("No reconozco este equipo");
  await env.DB.prepare("DELETE FROM usados WHERE que LIKE 'reto:%' AND usado_en < ?").bind(ahora - 10 * MIN2).run();
  return abrirSesion(env.DB, c.id, ahora);
}
__name(entrar, "entrar");
var LETRAS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
async function invitar(c, env, ahora) {
  let persona = c.persona;
  if (persona === void 0) {
    if (typeof c.nombre !== "string" || !/^\p{L}[\p{L} .]{1,29}$/u.test(c.nombre.trim())) return no("Escribe un nombre", 422);
    if (!["direccion", "consulta"].includes(c.rol)) return no("Elige qu\xE9 puede hacer", 422);
    persona = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO personas VALUES (?, ?, ?)").bind(persona, c.nombre.trim(), c.rol).run();
  } else if (typeof persona !== "string" || !await env.DB.prepare("SELECT 1 AS si FROM personas WHERE id = ?").bind(persona).first()) return no("No encuentro a esa persona", 404);
  const codigo = [...crypto.getRandomValues(new Uint8Array(20))].map((x) => LETRAS[x % 32]).join("");
  await env.DB.prepare("DELETE FROM invitaciones WHERE persona = ? OR vence <= ?").bind(persona, ahora).run();
  await env.DB.prepare("INSERT INTO invitaciones VALUES (?, ?, ?)").bind(await huella(codigo), persona, ahora + DIA).run();
  return { estado: 201, datos: { codigo: codigo.match(/.{5}/g).join("-") } };
}
__name(invitar, "invitar");
async function quitar(c, env) {
  const borrar = /* @__PURE__ */ __name(async (sql, x) => (await env.DB.prepare(sql).bind(x).run()).meta.changes, "borrar");
  if (typeof c.equipo === "string") {
    if (!await borrar("DELETE FROM equipos WHERE id = ? AND (persona <> 'mario' OR (SELECT count(*) FROM equipos WHERE persona = 'mario') > 1)", c.equipo)) return no("No se puede quitar ese equipo", 409);
  } else {
    if (typeof c.persona !== "string" || c.persona === DUENO || !await borrar("DELETE FROM personas WHERE id = ?", c.persona)) return no("No se puede quitar a esa persona", 409);
    await borrar("DELETE FROM invitaciones WHERE persona = ?", c.persona);
    await borrar("DELETE FROM equipos WHERE persona = ?", c.persona);
  }
  await env.DB.prepare("DELETE FROM sesiones WHERE equipo NOT IN (SELECT id FROM equipos)").run();
  return { estado: 200, datos: { estado: "quitado" } };
}
__name(quitar, "quitar");
async function entrada(ruta, c, quien, url, env, ahora) {
  if (["POST /api/entrada/reto", "POST /api/entrada/alta", "POST /api/entrada/entrar"].includes(ruta)) {
    if (!configurado(env)) return no("Falta configurar el servidor", 503);
    if (ruta.endsWith("reto")) return { estado: 200, datos: { reto: await nuevoReto(env, ahora) } };
    try {
      return ruta.endsWith("alta") ? await alta(c, url, env, ahora) : await entrar(c, url, env, ahora);
    } catch (e) {
      if (e?.message === "formato" || ["SyntaxError", "DataError", "InvalidCharacterError"].includes(e?.name)) return no("No se pudo comprobar este equipo");
      throw e;
    }
  }
  if (ruta === "POST /api/entrada/salir" && quien?.persona) {
    await env.DB.prepare("DELETE FROM sesiones WHERE equipo IN (SELECT id FROM equipos WHERE persona = ?)").bind(quien.persona).run();
    return { estado: 200, datos: { estado: "fuera" }, galleta: `${GALLETA}=; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=0` };
  }
  if (!quien?.dueno) return null;
  if (ruta === "POST /api/entrada/invitar") return invitar(c, env, ahora);
  if (ruta === "POST /api/entrada/quitar") return quitar(c, env);
  if (ruta === "GET /api/entrada/personas") {
    const p = (await env.DB.prepare("SELECT id, nombre, rol FROM personas ORDER BY rowid").all()).results, e = (await env.DB.prepare("SELECT id, persona, creado_en FROM equipos ORDER BY creado_en").all()).results;
    return { estado: 200, datos: { personas: p.map((x) => ({ ...x, equipos: e.filter((y) => y.persona === x.id).map((y) => ({ id: y.id, creado_en: y.creado_en, este: y.id === quien.equipo })) })) } };
  }
  return null;
}
__name(entrada, "entrada");

// src/worker.js
var MIN3 = 6e4;
var json = /* @__PURE__ */ __name((d, status = 200) => Response.json(d, { status, headers: { "cache-control": "no-store" } }), "json");
var fechaMx = /* @__PURE__ */ __name((ms) => new Intl.DateTimeFormat("en-CA", { timeZone: "America/Mexico_City" }).format(ms), "fechaMx");
async function cuerpo(req) {
  if (!req.headers.get("content-type")?.startsWith("application/json")) return void 0;
  if (Number(req.headers.get("content-length") ?? 0) > 2e5) return void 0;
  const t = await req.text();
  if (t.length > 2e5) return void 0;
  try {
    return JSON.parse(t);
  } catch {
    return void 0;
  }
}
__name(cuerpo, "cuerpo");
async function vigente(db) {
  const f = await db.prepare("SELECT lectura_id, datos FROM vigente WHERE uno = 1").first();
  return f ? { id: f.lectura_id, datos: JSON.parse(f.datos) } : { id: null, datos: null };
}
__name(vigente, "vigente");
async function vencer(db, ahora) {
  await db.prepare("UPDATE ordenes SET estado = 'caducada' WHERE estado = 'pendiente' AND caduca_en <= ?").bind(ahora).run();
  await db.prepare("UPDATE ordenes SET estado = 'revision', resultado = 'El bot la tom\xF3 y no confirm\xF3' WHERE estado = 'tomada' AND tomada_en <= ?").bind(ahora - 10 * MIN3).run();
}
__name(vencer, "vencer");
async function verEstado(db, quien, ahora) {
  await vencer(db, ahora);
  const { results } = await db.prepare("SELECT id, accion, datos, motivo, autor, creada_en, estado, resultado FROM ordenes ORDER BY creada_en DESC LIMIT 50").all();
  return json({ yo: { nombre: quien.nombre, ordena: quien.ordena, dueno: quien.dueno }, estado: (await vigente(db)).datos, ordenes: results.map((o) => ({ ...o, datos: JSON.parse(o.datos) })) });
}
__name(verEstado, "verEstado");
async function recibirLectura(db, l, ahora) {
  const actual = await vigente(db);
  if (l?.id && l.id === actual.id) return json({ estado: "repetida" });
  const r = revisarLectura(l, actual.datos, ahora);
  if (r.estado !== "aceptada") await db.prepare("INSERT OR IGNORE INTO incidencias VALUES (?, ?, ?, ?)").bind(crypto.randomUUID(), ahora, r.estado, JSON.stringify(r.motivos)).run();
  if (r.estado === "rechazada") return json({ estado: r.estado, motivos: r.motivos }, 422);
  await db.prepare("INSERT INTO vigente VALUES (1, ?, ?, ?) ON CONFLICT (uno) DO UPDATE SET lectura_id = excluded.lectura_id, leida_en = excluded.leida_en, datos = excluded.datos WHERE excluded.leida_en > vigente.leida_en").bind(l.id, Date.parse(l.leida_en), JSON.stringify(r.vigente)).run();
  if (r.estado === "aceptada") {
    const { filas } = resumen(r.vigente), eq = r.vigente.equipo.asesores;
    const d = { etapas: filas, recibidos: eq.reduce((a, x) => a + x.recibidos, 0), contactados: eq.reduce((a, x) => a + x.contactados, 0), faltas: eq.reduce((a, x) => a + x.faltas.length, 0) };
    await db.prepare("INSERT INTO dias VALUES (?, ?) ON CONFLICT (fecha) DO UPDATE SET datos = excluded.datos").bind(fechaMx(Date.parse(l.leida_en)), JSON.stringify(d)).run();
  }
  return json({ estado: r.estado, motivos: r.motivos });
}
__name(recibirLectura, "recibirLectura");
async function recibirOrden(db, o, autor, ahora) {
  const igual = typeof o?.id === "string" && await db.prepare("SELECT accion, datos, motivo, estado FROM ordenes WHERE id = ?").bind(o.id).first();
  if (igual) return igual.accion === o.accion && igual.datos === JSON.stringify(datosDeOrden(o)) && igual.motivo === o.motivo ? json({ estado: igual.estado }) : json({ error: "Ese identificador ya se us\xF3 en otra orden" }, 409);
  const error = revisarOrden(o, (await vigente(db)).datos, ahora);
  if (error) return json({ error }, 422);
  await vencer(db, ahora);
  const d = datosDeOrden(o);
  const r = await db.prepare(`INSERT INTO ordenes (id, accion, objeto, datos, motivo, autor, creada_en, caduca_en) SELECT ?, ?, ?, ?, ?, ?, ?, ?
    WHERE NOT EXISTS (SELECT 1 FROM ordenes WHERE objeto IN (?, ?) AND estado IN ('pendiente', 'tomada')) ON CONFLICT DO NOTHING`).bind(o.id, o.accion, objetoDeOrden(d), JSON.stringify(d), o.motivo, autor, ahora, ahora + 15 * MIN3, d.cliente ?? "", d.asesor ?? "").run();
  return r.meta.changes ? json({ estado: "pendiente" }, 201) : json({ error: "Ya hay una orden en camino para ese cliente o asesor" }, 409);
}
__name(recibirOrden, "recibirOrden");
async function tomarOrden(db, ahora) {
  await vencer(db, ahora);
  const { datos: e } = await vigente(db);
  for (; ; ) {
    const o = await db.prepare(`UPDATE ordenes SET estado = 'tomada', tomada_en = ? WHERE id = (SELECT id FROM ordenes WHERE estado = 'pendiente' ORDER BY creada_en LIMIT 1) AND estado = 'pendiente'
      RETURNING id, accion, datos, motivo`).bind(ahora).first();
    if (!o) return json({ orden: null });
    const datos = JSON.parse(o.datos), error = revisarOrden({ ...datos, id: o.id, accion: o.accion, motivo: o.motivo }, e, ahora);
    if (!error) return json({ orden: { ...o, datos } });
    await db.prepare("UPDATE ordenes SET estado = 'fallida', resultado = ? WHERE id = ?").bind(`No se hizo: ${error}`, o.id).run();
  }
}
__name(tomarOrden, "tomarOrden");
async function cerrarOrden(db, id, r) {
  if (!["hecha", "fallida"].includes(r?.estado)) return json({ error: "Resultado no v\xE1lido" }, 422);
  const detalle = typeof r.detalle !== "string" ? "" : traeDatosPersonales(r.detalle) ? "El bot mand\xF3 un detalle con datos personales y no se guard\xF3" : r.detalle.slice(0, 200);
  const c = await db.prepare("UPDATE ordenes SET estado = ?, resultado = ? WHERE id = ? AND estado IN ('tomada', 'revision')").bind(r.estado, detalle, id).run();
  if (c.meta.changes) return json({ estado: r.estado });
  const o = await db.prepare("SELECT estado FROM ordenes WHERE id = ?").bind(id).first();
  return o?.estado === r.estado ? json({ estado: o.estado }) : json({ error: "Esa orden no estaba en curso" }, 409);
}
__name(cerrarOrden, "cerrarOrden");
var worker_default = {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (!url.pathname.startsWith("/api/")) return env.ASSETS.fetch(req);
    const ahora = Date.now(), pide = `${req.method} ${url.pathname}`;
    try {
      const quien = await identidad(req, env, ahora);
      let c;
      if (req.method === "POST") {
        if (quien?.rol !== "bot" && req.headers.get("origin") !== url.origin) return json({ error: "Origen no permitido" }, 403);
        c = await cuerpo(req);
        if (c === void 0 || c === null || typeof c !== "object") return json({ error: "No se pudo leer el env\xEDo" }, 400);
      }
      const p = await entrada(pide, c, quien, url, env, ahora);
      if (p) {
        const res = json(p.datos, p.estado);
        if (p.galleta) res.headers.set("set-cookie", p.galleta);
        return res;
      }
      if (!quien) return json({ error: "Sin acceso" }, 401);
      if (pide === "GET /api/estado" && quien.persona) return await verEstado(env.DB, quien, ahora);
      if (pide === "POST /api/ordenes" && quien.ordena) return await recibirOrden(env.DB, c, quien.nombre, ahora);
      if (pide === "POST /api/bot/lectura" && quien.rol === "bot") return await recibirLectura(env.DB, c, ahora);
      if (pide === "POST /api/bot/tomar" && quien.rol === "bot") return await tomarOrden(env.DB, ahora);
      const m = quien.rol === "bot" && pide.match(/^POST \/api\/bot\/ordenes\/([0-9a-f-]{36})$/);
      if (m) return await cerrarOrden(env.DB, m[1], c);
      return json({ error: "No existe" }, 404);
    } catch (e) {
      console.error("Falla interna", e?.name);
      return json({ error: "Algo fall\xF3. Intenta otra vez." }, 500);
    }
  }
};
export {
  worker_default as default
};
//# sourceMappingURL=worker.js.map
