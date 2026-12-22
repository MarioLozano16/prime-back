# Despliegue

`render.yaml` describe todo; el Blueprint `jlprime` lo aplica en cada push a `main`.

- `jlprime-db`: gratis, Oregon, PostgreSQL 17, sin acceso desde internet. **Se borra el 21 de enero de 2027** si no se sube de plan.
- `jlprime-api`: Docker, gratis, 512 MB. El plan gratis se duerme sin tráfico: los relojes del reparto se detienen y el primer mensaje tarda. **No sirve como producción definitiva.**
- Costos vistos en Render el 22 dic 2026: API sin dormir $7 al mes; base desde $7.50 con 5 GB.
- Front: Vercel, proyecto `prime-front`, variable `JLPRIME_API_URL`.

Respaldo: agregar la IP propia en *Access Control* de la base, `pg_dump -Fc "$URL_EXTERNA" > respaldo.dump`, y volver a quitar la IP. Restaurar: `pg_restore --no-owner -d "$URL_NUEVA" respaldo.dump`. Sin ensayar todavía.

Volver atrás: en Render, *Rollback* al despliegue anterior. Las migraciones de Flyway no se deshacen: se corrige con una nueva.
