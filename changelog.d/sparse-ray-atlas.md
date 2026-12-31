bump: patch

### Changed
- Experimental ray-marched fog refreshes only changed-or-occupied CPU atlas cells in sparse fields; dense fields retain full traversal. Pigment, extinction, configured quality, and full GPU texture uploads are unchanged.
