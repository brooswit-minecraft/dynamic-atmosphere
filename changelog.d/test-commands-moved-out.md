bump: minor

### Removed
- Test-only commands are no longer in the mod: `/dynamicatmosphere demo`, everything under `/dynamicatmosphere wind`, and the client command `/dynamicatmosphereclient probe`. They now live in a separate QA fixture mod that is built for testing and never released. The `particles` counter that only `demo` raised is gone from `/dynamicatmosphere status`.
- Nothing you play with or configure changes: wind, darkness, vapor and every other feature, all config settings, and the operator commands `/dynamicatmosphere status`, `/dynamicatmosphere smoke status` and `/dynamicatmosphere delete-material-data` work as before.
