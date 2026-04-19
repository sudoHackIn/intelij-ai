# Spring Config Summary

- `application.yaml` follows a project-specific structure.
- Profile-specific groups are organized with
  `spring.config.activate.on-profile`.
- Shared defaults stay outside profile blocks.
- Profile blocks must stay focused and easy to diff.
- New properties should be added to the correct group instead of being appended
  arbitrarily.
