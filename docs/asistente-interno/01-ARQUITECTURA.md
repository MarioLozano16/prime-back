# Arquitectura

```
WhatsApp → Webhook (firma) → ¿a qué número llegó?
   ├─ al de las fichas, y es texto o voz de alguien autorizado que no contesta una ficha
   │      → asistente_entrada → Cola → Asistente → asistente_envio → misma persona
   └─ todo lo demás (botones, respuestas a fichas, desconocidos) → camino de siempre, sin cambios
```

| Pieza | Qué hace |
|---|---|
| `Linea` | Interruptores, número propio y envío |
| `Cola` | Comprueba a la persona, sus límites y su horario; contesta en orden; vuelve a comprobar antes de enviar |
| `Accesos`, `Permisos` | Lista de personas, roles y permisos |
| `Interprete` | Resuelve sin IA lo claro: claves, enlaces, «la segunda», guardias |
| `Asistente` | Motor: reglas primero, IA después, y validación de lo que escribió la IA |
| `Caja` | Las 37 herramientas, cada una con su permiso |
| `Oficina` | Reportes de Dirección y pendientes: usa los mismos cálculos que las pantallas de Salvia |
| `Solicitudes` | Lo que alguien pide o se anota; no ejecuta nada |
| `Buscador`, `Formato` | Búsqueda y textos |
| `Memoria` | Lo reciente de cada persona |
| `Conocimiento` | Documentos aprobados |
| `Origen` | De dónde salen los datos: `OrigenSalvia` (real, solo lectura) u `OrigenEjemplo` (inventado, para el simulador) |

El simulador usa el mismo motor y no pasa por la cola: no puede enviar.

Tablas propias: `asistente_*` y `propiedad_historia`. Esta última la llena un disparador que solo observa altas, precios y estados de `propiedad`. De lo demás, solo se comparten `consumo` (gasto de IA), `prompt` (clave `INTERNO`) y `auditoria`.
