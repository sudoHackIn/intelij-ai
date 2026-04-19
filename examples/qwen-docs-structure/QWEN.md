# Project Context

This repository contains three main work areas:

- backend application code
- `service-ui` module with its own UI conventions
- operational workflows for stand deployment and debugging

@./docs/project/repo-map.md
@./docs/backend/context/backend-core.md
@./docs/backend/context/gradle-summary.md
@./docs/backend/context/spring-config-summary.md
@./docs/backend/context/database-summary.md
@./docs/ui/context/ui-core.md
@./docs/ops/context/ops-core.md

## Routing

If a task changes backend module structure, dependency placement, or application
configuration, read files under `./docs/backend/`.

If a task changes `service-ui`, read files under `./docs/ui/`.

If a task requires SSH access, log inspection, or service restart on a stand,
read files under `./docs/ops/runbooks/`.

If a task integrates a specific library, read the matching document under
`./docs/backend/components/`.
