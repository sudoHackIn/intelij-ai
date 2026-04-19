# Spring Configuration Standard

## Structure

`application.yaml` is grouped by purpose and environment.

## Profiles

Profile-specific configuration uses `spring.config.activate.on-profile`.

Recommended approach:

- keep shared defaults outside profile blocks
- keep profile blocks small and explicit
- group related properties together
- avoid scattering the same feature config across unrelated sections

## Adding new properties

When adding config:

- place it in the feature group that owns the property
- decide whether it is shared or profile-specific
- follow existing grouping before introducing a new top-level section
