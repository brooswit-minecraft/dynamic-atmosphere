bump: minor

### Changed
- Vapor drifts more strongly toward its temperature-dependent resting height. Tune `vapor.restHeightBias` (default 0.75) in the server config.
- Newly generated chunks run `runtime.generationChecksPerBlock` initial attempts for each matching block-to-atmosphere rule (default 30, zero disables). Progress resumes after unload or restart.
