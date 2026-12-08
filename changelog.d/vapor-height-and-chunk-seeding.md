bump: minor

### Changed
- Vapor drifts more strongly toward its temperature-dependent resting height. Tune `vapor.restHeightBias` (default 0.75) in the server config.
- Newly generated chunks run four initial checks per matching block-to-atmosphere rule, at dawn, noon, dusk and midnight. Progress resumes after unload or restart.
