bump: minor

### Changed
- Atmospheric material storage uses chunk sections and indexed neighbor batches to reduce spread overhead. The default simulation interval is 20 ticks. The previous 120-tick default migrates on upgrade, and custom intervals and per-material budgets remain configurable.
