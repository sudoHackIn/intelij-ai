# Backend DB Migration

Use this skill when the task changes database schema, Liquibase changelogs, or
DB-related configuration.

## Read first

- `docs/backend/components/database.md`
- `docs/backend/components/liquibase.md`
- `docs/backend/standards/dependency-management.md`
- `docs/backend/standards/spring-config.md`

## Workflow

1. Identify the owning backend module.
2. Confirm where Liquibase and runtime DB dependencies belong.
3. Add or update the changelog in the project-approved location.
4. Add any required dependencies through the platform.
5. Add or adjust `application.yaml` properties in the correct profile section.
6. Verify naming, dependency scope, and configuration grouping.

## Expected result

- migration is in the correct location
- dependencies are placed correctly
- configuration follows project rules
