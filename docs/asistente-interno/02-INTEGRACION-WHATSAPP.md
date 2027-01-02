# WhatsApp

Se usa la misma aplicación de Meta, el mismo webhook y el mismo número propio de las fichas. No se tocan las suscripciones de Meta. El número institucional no pasa por aquí.

Con `INTERNAL_ASSISTANT_SHARED_NUMBER=true` y sin otro número, toma el de las fichas. Sin esa variable, no enciende en ese número. Quién atiende cada mensaje: `18-CONVIVENCIA-CON-LAS-FICHAS.md`.

- Un mensaje repetido por Meta se atiende una vez.
- Solo se contesta al número que escribió, nunca a otro.
- Un envío se reintenta solo cuando es seguro que no salió.
- Un número desconocido recibe lo de siempre: una vez al día, el número de la oficina. No gasta IA y no se registra.
- Recordatorios: WhatsApp solo deja escribir a quien escribió en las últimas 24 horas. Si no, el recordatorio sale cuando esa persona vuelva a escribir.
- Notas de voz: programadas, solo para quien tenga permiso y apagadas en Configuración. Imágenes y documentos: no se leen; lo dice.
