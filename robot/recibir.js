/** Dentro del servidor: toma de la entrada la sesión que mandó entrar.js y se la da al robot, que la prueba antes de aceptarla. */
let x = ""; for await (const b of process.stdin) x += b;
const r = await fetch(`http://127.0.0.1:${process.env.PORT || 10000}/sesion`, { method: "POST", headers: { authorization: `Bearer ${process.env.ROBOT_SECRETO}`, "content-type": "application/json" }, body: x });
console.log(r.ok ? "Sesión lista: el robot ya entró a 21Online." : `No se pudo: ${(await r.json()).error}`); process.exit(r.ok ? 0 : 1);
