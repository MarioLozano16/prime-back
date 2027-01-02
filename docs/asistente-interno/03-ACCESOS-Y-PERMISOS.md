# Accesos, roles y permisos

Una persona entra solo si su número completo está en la lista, su acceso está activo y vigente, y está dentro de sus días y horario. Si tiene usuario de Salvia y se le quita, pierde también el asistente.

| Estado | Qué pasa al escribir |
|---|---|
| Activo | Se atiende |
| Suspendido o vencido | Un aviso al día |
| Fuera de horario o en su límite | Un aviso al día |
| Pendiente o revocado | Lo mismo que a un desconocido |
| Número desconocido | El camino de siempre: el número de la oficina, una vez al día |

Roles: Administrador, Dirección, Administración, Gerencia, Asesor, Recepción, Marketing, Capacitación, Usuario temporal (obliga a poner vencimiento) y Personalizado (sin permisos). Dirección puede crear otros. El detalle está en `17-MATRIZ-DE-PERMISOS.md`. Cada rol tiene permisos y límites que se cambian en el panel, salvo Administrador, que tiene todo.

**Permisos efectivos = los del rol + los permitidos a la persona − los negados.** Negar gana siempre. Lo que nadie permitió está negado.

Cambiar permisos vale desde el siguiente mensaje, borra lo que recordaba de esa persona y cancela la respuesta que estuviera por salir. Solo una cuenta de Administrador de Salvia da ese rol.

**Nadie se da permisos a sí mismo.** Una cuenta de Salvia que no sea de Dirección no puede crear, cambiar ni reactivar su propio acceso, ni cambiar el rol que ella misma tiene. Se reconoce por su usuario, su correo o su nombre completo.

El rol en Salvia y el rol aquí son cosas distintas: tener uno no da el otro. Nadie entra por aparecer en un registro del CRM.

Cada cambio queda en el historial de la persona: quién, cuándo y qué cambió.
