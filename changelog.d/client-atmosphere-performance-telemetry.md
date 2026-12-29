bump: patch

### Added
- Optional sampled client performance histograms for atmosphere volume draw time, visible cell/slice/vertex counts, illumination maintenance time, pending skylight sections and dirty meshes. Uses the existing consent-gated Sickos Observability API when installed and active, without a hard dependency, player labels, session replay, direct network calls or measurements on the per-vertex hot path.
