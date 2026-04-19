# Recommendations

This example is designed for repositories where:

- developers may open the project from the git root
- backend work is the main area, but `service-ui` also exists
- some tasks are operational and require SSH, logs, service restart, or stand verification

## Main idea

Do not try to put the whole project encyclopedia into `QWEN.md`.

Use `QWEN.md` for:

- always-on context
- short architectural summaries
- strong conventions that are easy to violate
- routing instructions that tell the agent which detailed document to read for a given task

Use `docs/` for:

- detailed architecture notes
- library integration guides
- component-specific configuration
- full operational runbooks

Use local `QWEN.md` files in subdirectories when:

- developers often run Qwen from that area
- that area has extra context that should always be active there
- the extra context is not useful for the whole repository

Use skills when the task is a repeated workflow, not just a pile of facts.

Good skill candidates:

- add DB migration
- debug stand issue
- restart a service and verify recovery
- add a new backend module

Bad skill candidates:

- generic encyclopedia about every library in the repo
- huge architecture dump with no clear workflow

## Recommended split

### Root `QWEN.md`

Keep only:

- repo-level map
- short backend summary
- short UI summary
- short ops summary
- routing instructions to detailed docs

### `docs/backend/context/*.md`

Put short always-on backend memory here:

- module taxonomy
- Gradle dependency rules
- Spring config and profile structure
- DB and Liquibase summary

These files are good import targets from root `QWEN.md`.

### `docs/backend/standards/*.md`

Put deep backend standards here:

- naming of Gradle modules
- module categories and boundaries
- dependency management through platform
- where runtime dependencies belong
- full Spring configuration conventions

### `docs/backend/components/*.md`

Put per-technology documentation here:

- database
- liquibase
- kafka
- redis
- any internal or external library integration guide

Each component document should answer:

- where to add dependencies
- which module usually owns the integration
- which application properties are required
- what mistakes are common

### `docs/ops/runbooks/*.md`

Put concrete operational instructions here:

- how to connect to a stand
- how to inspect logs
- how to restart services
- how to verify the application after restart

These are good sources for ops-oriented skills.

## Practical import policy

Import into `QWEN.md` only files that are:

- short
- stable
- broadly useful
- likely to help on many tasks

Do not import:

- large READMEs that mostly contain navigation
- long library manuals
- infrequent troubleshooting guides
- external docs by URL alone

Markdown links like `[Database](./docs/backend/components/database.md)` are not
automatic imports. If you want the file content to be loaded into memory, use:

```md
@./docs/backend/context/database-summary.md
```

## Debugging what was loaded

For imported memory files:

- use `/memory refresh`
- use `/memory show`

For regular file references or markdown links:

- they are not auto-loaded
- the agent must explicitly open them as a tool action

## Suggested adoption path

1. Start with one root `QWEN.md`.
2. Add 3 to 5 short imported summary files.
3. Move deep material into `docs/`.
4. Add local `backend/QWEN.md`, `service-ui/QWEN.md`, or `ops/QWEN.md` only if developers actually run Qwen there.
5. Add skills only after you notice repeated workflows.
