bump: minor

### Changed

- **Filled water and lava buckets throw what they hold.** Using one sends exactly its 1 to 8 levels the way the player faces, with normal gravity, and they become liquid only where they land. The bucket is emptied only once the liquid is really on its way. Sneak to pour at once as before. Dispensers throw too when the block in front is open and dry. Server config `bucketThrow`: `enabled` (true), `dispensers` (true), `speed` (0.75), `maxPerDimension` (256).
