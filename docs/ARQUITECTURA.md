# Arquitectura

WhatsApp → Meta → webhook (firma) → tabla `entrada` → `Recepcion` → `Coordinador` (cliente y caso) → tabla `turno` → **`Agente` (IA con herramientas)** → `Motor` (reparto) → tabla `salida` → `Buzon` (revalida y envía) → Meta.

- Todo cambio de reparto toma un cerrojo de PostgreSQL, así que dos copias de la app no se pisan.
- Un envío dudoso no se repite: queda como fallido y avisa.
- El navegador solo habla con el front; Next reenvía `/api/v1` a la API. El WebSocket solo dice «cambió algo».

## El agente de IA

La IA es el centro de la atención: entiende, conversa, decide qué herramienta usar y redacta. El backend valida cada acción antes de ejecutarla.

1. `Coordinador.llega` guarda el mensaje y abre un turno. Espera 3 s por si el cliente sigue escribiendo.
2. `Agente` arma el contexto desde PostgreSQL (últimos 30 mensajes y ficha del CRM) y llama a OpenAI Responses con las 16 herramientas de `Herramientas`.
3. Cada herramienta corre en su transacción, solo sobre el cliente de esa conversación, y queda en la tabla `accion`.
4. Antes de enviar se revisa la respuesta: si trae precio, enlace, clave, teléfono o visita confirmada que no exista, se corrige una vez; si insiste, se descarta.
5. Si el cliente escribió mientras tanto, se rehace. Si una persona intervino, la IA calla.

- **La IA no elige asesor ni cambia plazos:** pide el reparto y `Motor` aplica las reglas de siempre. Aceptación, faltas y reasignación por tiempo las vigila `Motor` cada 20 s, sin depender de la IA.
- **Respaldo:** sin llave, sin saldo, con error o al llegar al tope, contestan las reglas fijas y el cliente se reparte igual.
- **Costo:** `consumo` apunta cada llamada; topes en Ajustes (`ia_tope_dia_usd`, `ia_turnos_cliente_dia`). El costo se calcula por arriba, sin descontar la caché.
- **Voz:** la nota de voz se baja de Meta y se transcribe; el audio no se guarda.
- **Reportes:** 9:00 y 20:30. Las cifras salen de la base; la IA solo las explica.
- **Prompts:** `AGENTE` y uno por tipo de cliente, editables con versiones. Las reglas de seguridad están en el código.
- **Oficina ficticia:** clientes, asesores y propiedades con `prueba = true`. No se mezclan con los reales y nada sale a WhatsApp.

## Centro de Inteligencia (diseño Salvia)

- `GET /resumen`: prospectos, contactados, visitas y cierres por día, contra el periodo anterior de igual duración. El asesor ve solo lo suyo.
- `GET /inteligencia` y `/inteligencia/actividad`: estado del agente, consumo medido del mes y acciones auditadas, sin argumentos ni razonamiento interno.
- `POST /inteligencia/consultas`: asistente de Dirección. Con `tema` responde el sistema sin IA; sin él, la IA recibe una copia de solo lectura. Hoy no tiene herramientas: no puede asignar, confirmar ni enviar. Las referencias que cita se comprueban contra los datos entregados.
- El ajuste `saludo` cambia el primer mensaje; un guion deja el normal.
- Para darle una acción: un componente que implemente `AccionDireccion` y el ajuste `ia_acciones` en «si». `Propuestas` guarda, confirma y audita.

## Dos modelos

`Modelos` elige con reglas fijas, sin preguntarle a la IA, y el motivo queda en el turno.

- `gpt-6-luna`: conversación habitual, consultas directas y reportes.
- `gpt-6.2-sol`: temas delicados (quejas, legales, fiscales), mensajes largos o con varias preguntas, inversionistas, consultas de análisis y corrección de una respuesta descartada.
- Si el avanzado falla, el segundo intento va con el económico. Con el 80 % del presupuesto gastado se usa solo el económico.
