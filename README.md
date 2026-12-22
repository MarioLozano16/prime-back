# JL Prime · API

Reparto de clientes, bot de WhatsApp y CRM de CENTURY 21 JL Prime. Spring Boot 4, Java 21 y PostgreSQL 17.

- `reparto/`: motor, horarios, citas y tareas. `bot/`: lo que entiende y contesta. `canal/`: WhatsApp Cloud API. `seguridad/`: acceso. `web/`: API del CRM.
- Probar: `./mvnw verify` (levanta su propio PostgreSQL; nada sale a internet).
- La aplicación anterior de Cloudflare está en el historial (commit `2d83044`).
- Estado y pendientes: [docs/ESTADO-ACTUAL.md](docs/ESTADO-ACTUAL.md).
