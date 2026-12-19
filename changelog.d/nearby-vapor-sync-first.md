bump: patch

### Fixed
- Prioritize vapor changes in the chunks around the player within each new ordinary sync plan, so a nearby update goes out in that plan's first turn instead of waiting up to nine turns behind the rest of the view. A plan already being sent is not interrupted: a nearby change made while an earlier backlog is still draining waits for the next plan. Sync budget, cadence and packet batching are unchanged.
