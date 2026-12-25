bump: patch

### Fixed
- Prevent server stalls from large atmosphere dirty sets and competing material updates: drain bounded, fair batches, retain unscheduled work, and flush a departing chunk's current state before autosave, eviction and shutdown.
