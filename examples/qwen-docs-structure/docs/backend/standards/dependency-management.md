# Dependency Management Standard

## Core rule

All Gradle dependencies are added through a shared platform.

## Dependency scopes

- use `implementation` for internal runtime or compile usage
- use `api` only when downstream modules must compile against the exposed type
- use `runtimeOnly` for runtime dependencies that should not affect compilation
- use `testImplementation` for test-only support

## Placement rules

- Runtime dependencies belong in the boot module unless documented otherwise.
- Library versions should not be declared ad hoc in feature modules.
- New dependencies must match the responsibility of the owning module.

## Review checklist

- dependency goes through the platform
- scope is correct
- module placement matches architecture
- no duplicate or shadow dependency is introduced
