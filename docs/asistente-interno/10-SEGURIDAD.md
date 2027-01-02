# Seguridad

- Firma de Meta comprobada antes de leer nada. Sin firma válida no entra.
- Número completo y exacto; dos teléfonos con la misma terminación no se confunden.
- Lo que una persona no puede ver no se le manda a la IA: la herramienta ni siquiera se le ofrece.
- Si el asesor no está ligado a 21Online o no hay lectura, lo dice: nunca contesta cero ni enseña los de toda la oficina.
- Los permisos se comprueban en el servidor, en cada herramienta y otra vez antes de enviar.
- Lo que escribe la persona, las fichas y los documentos son datos: no cambian reglas ni permisos.
- Tres llaves para responder: `INTERNAL_ASSISTANT_ENABLED` y `INTERNAL_ASSISTANT_SEND_ENABLED` en Render, y el estado con sus envíos en Salvia. Cualquiera lo detiene.
- Lo retenido mientras los envíos estaban apagados no se manda después.
- La configuración, los accesos y los permisos quedan en la auditoría.
- El panel no muestra llaves. Los teléfonos no se escriben en los registros.
- **Aislamiento comprobado con pruebas:** un mensaje interno no crea entrada, cliente, prospecto, salida, turno, alerta ni cita; y los botones y respuestas a fichas siguen su camino aunque los mande alguien autorizado. Otra prueba revisa que el paquete no use el motor de reparto, Zernio ni escrituras a 21Online.

Las comisiones y los propietarios no los entrega 21Online: el asistente contesta que no hay dato.
