# Backend Core Summary

This backend is a multi-module Gradle Spring Boot application.

- Modules are intentionally split by responsibility.
- The application boot module owns the main Spring Boot class.
- Runtime-heavy dependencies belong in the boot module unless there is a clear
  architectural reason otherwise.
- Database integration and migrations must follow the documented DB and
  Liquibase conventions.
- Every new library must fit the existing module boundaries before being added.
