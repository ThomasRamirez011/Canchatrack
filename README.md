# CanchaTrack

Sistema web para la gestión de una escuela formativa de baloncesto (Universidad de Pamplona · Ingeniería de Software II).

```
CANCHATRACK/
├─ web/                Frontend (Next.js + React + TypeScript + Tailwind), exportación estática en GitHub Pages
│  └─ src/             pantallas y cliente de la API (src/lib/api.ts)
├─ api/                Backend (Spring Boot 4, Java 21), monolito modular hexagonal
│  ├─ src/main/java/…/<módulo>/   players · attendance · evaluations · competitions · payments · audit · …
│  ├─ src/main/resources/db/migration/   migraciones Flyway (V1…V24)
│  ├─ src/test/        unitarias, ArchUnit e integración (Testcontainers)
│  └─ Dockerfile       imagen de producción
├─ openapi.yaml        contrato OpenAPI 3.1 (se escribe antes que el código; lo verifica OpenApiContractTest)
├─ docker-compose.yml  PostgreSQL local (y el backend en contenedor con el perfil `app`)
├─ prototipo-figma/    prototipo original de Figma Make (histórico; web/ es el frontend vigente)
├─ cd/                 comprobación posterior al despliegue
└─ .github/            CI/CD (backend-ci, ci-security, frontend-pages, deploy) y Dependabot
```

## Cómo empezar

```bash
docker compose up -d                 # PostgreSQL 16 local (puerto con DB_PORT si el 5432 está ocupado)
cd api && mvn spring-boot:run        # API en http://localhost:8080  (perfil dev)
cd web && pnpm install && pnpm dev   # web en http://localhost:3000
```

Pruebas del backend: `cd api && mvn verify` (requiere Docker para las pruebas de integración).
Más detalle en [`api/README.md`](api/README.md) y [`web/README.md`](web/README.md).

## Despliegue

- **Backend:** imagen Docker (`api/`) publicada en GHCR y desplegada en Render con aprobación humana (`.github/workflows/deploy.yml`).
- **Frontend:** `web/` se publica en GitHub Pages con `.github/workflows/frontend-pages.yml`.
