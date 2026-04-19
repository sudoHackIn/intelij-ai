# Liquibase Guide

Use this document when a task changes schema, adds a changelog, or adjusts
Liquibase configuration.

## Conventions

- Liquibase dependencies are added through the shared platform.
- Dependency placement follows the boot-module runtime rule unless your project
  documents a different owner.
- Changelog location and naming must stay consistent across the project.

## Typical tasks

- add a new migration
- wire Liquibase into a new service
- add profile-specific migration settings
- debug migration startup failure

## Checklist

- changelog created in the correct location
- naming matches project convention
- dependency added through platform
- YAML properties added in the correct profile section
