# Service UI Structure Standard

- Keep UI-specific dependencies inside `service-ui` unless explicitly shared.
- Follow existing UI module boundaries before introducing a new package or
  module split.
- Treat backend and UI ownership as separate unless the project already couples
  them in one module.
