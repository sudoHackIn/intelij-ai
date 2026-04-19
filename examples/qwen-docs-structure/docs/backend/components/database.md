# Database Component Guide

Use this document when a task changes datasource integration, database
dependencies, or DB-related configuration.

## Typical ownership

- boot module owns runtime DB dependencies
- shared contracts can live in lower-level modules only when needed

## Typical topics

- datasource dependency placement
- Spring datasource properties
- profile-specific DB configuration
- local versus stand configuration

## Checklist

- dependency added through platform
- dependency placed in the correct module
- YAML properties grouped correctly
- stand and local behavior considered
