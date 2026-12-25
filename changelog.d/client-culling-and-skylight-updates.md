bump: patch

### Changed
- Fog outside the camera's view is skipped in groups instead of volume by volume, so looking away from large fog banks costs far fewer visibility checks.
- With world lighting on, a block change rebuilds only the skylight it can reach instead of every section in the surrounding chunks, and an ordinary torch away from context-dependent blocks no longer rebuilds skylight at all.
