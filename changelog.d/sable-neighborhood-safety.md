bump: patch

### Fixed
- Defer autonomous atmospheric block changes until the surrounding physics-neighborhood chunks are fully loaded, rather than forcing synchronous chunk generation with Sable installed. Failed changes retain or refund their material.
