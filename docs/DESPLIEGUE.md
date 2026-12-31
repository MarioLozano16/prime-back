# Despliegue

`render.yaml` describe todo; el Blueprint `jlprime` lo aplica en cada push a `main`.

- `jlprime-db`: plan `0.1c-256mb`, Oregon, PostgreSQL 17, 1 GB, sin acceso desde internet.
- `jlprime-api`: Docker, plan `0.5c-512mb`; no se duerme.
- Costos vistos en Render el 22 dic 2026: API sin dormir $7 al mes; base desde $7.50 con 5 GB.
- Front: Vercel, proyecto `prime-front`, variable `JLPRIME_API_URL`.

Respaldo: agregar la IP propia en *Access Control* de la base, `pg_dump -Fc "$URL_EXTERNA" > respaldo.dump`, y volver a quitar la IP. Restaurar: `pg_restore --no-owner -d "$URL_NUEVA" respaldo.dump`. El procedimiento se ensaya en cada publicación con datos ficticios (trabajo `restauracion` de GitHub); con un respaldo real de producción, todavía no.

Volver atrás: en Render, *Rollback* al despliegue anterior. Las migraciones de Flyway no se deshacen: se corrige con una nueva.
