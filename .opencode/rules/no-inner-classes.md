# No inner or nested classes

- One top-level class per file. Do NOT declare inner, nested or anonymous-extension types.
- DTOs, exceptions and helpers are separate top-level types in their own package:
  `adapters/**.dto`, `core/exception`, `core/model`.
- Keep Kafka payload DTOs as top-level classes under `core/model/shared/` (they are
  duplicated verbatim across modules — see AGENTS.md, Architecture notes).
