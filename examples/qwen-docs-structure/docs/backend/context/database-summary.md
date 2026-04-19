# Database and Liquibase Summary

- Database-related dependencies are added through the platform.
- Liquibase follows project conventions for dependency placement and changelog
  location.
- Schema changes must be implemented with explicit migrations.
- New DB-related configuration must be placed in the correct profile-aware
  section of `application.yaml`.
