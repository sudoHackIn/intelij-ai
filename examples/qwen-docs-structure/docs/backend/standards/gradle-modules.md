# Gradle Modules Standard

## Goals

- keep module boundaries explicit
- make dependency flow readable
- avoid leaking runtime concerns into generic modules

## Naming

Module names should reflect responsibility, not implementation detail.

Common categories may include:

- boot or application module
- API module
- domain module
- integration module
- infrastructure module
- test support module

## Placement rules

- The boot module owns the main Spring Boot class.
- Runtime dependencies belong in the boot module by default.
- Shared abstractions belong in stable, low-level modules.
- Integration-specific code should not leak into domain-focused modules.

## Before creating a new module

Check whether:

- an existing module already owns the responsibility
- the new code introduces a stable boundary
- the new module reduces coupling instead of adding ceremony
