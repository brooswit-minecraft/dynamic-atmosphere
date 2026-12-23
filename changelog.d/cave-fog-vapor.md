bump: minor

### Changed
- Cave fog is now ordinary vapor from cave water: damp caves fill with it and dry caves stay clear. Caves no longer fill with cave mist on their own; breaking dripstone and cave spider deaths still release it.
- Vapor at least eight blocks under the surface no longer starts local rain or lightning, so cave fog stays fog.

### Added
- Worldgen atmosphere rules accept an optional `max_fullness` that skips seeding once the destination cell is that full.
