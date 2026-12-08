bump: minor

### Changed
- Every due atmospheric cell propagates. Existing cell gameplay checks use the separate runtime.gameplayIntervalTicks setting (default 800), serviced on propagation turns.
- Atmospheric surface-spawn eligibility applies only to vanilla zombies. Other mobs use their ordinary spawn checks.
