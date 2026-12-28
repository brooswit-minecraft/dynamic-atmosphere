bump: minor

### Added
- A loaded-only, server-owned temperature field. Lava and ice can warm and cool neighboring free air cells; only exposed cells follow the day and moon boundary. Heat conducts between free cells without creating or consuming gas.
- Cold free space holds up to twice the normal atmospheric material; very hot space holds as little as one sixty-fourth. Layered material amounts and stored amount limits remain unchanged, and existing pressure handles trapped hot gas.
- A bounded, deferred thermal scheduler keeps producer amounts intact while new temperature facts are pending; only verified positive-volume cells can authorize destructive pressure. Inactive exact-baseline entries may be discarded, while nonbaseline energy remains until the chunk unloads.

### Changed
- Network protocol 21 and the disposable visual cache accept the wider effective capacity; update matching clients and servers together. The current thermal field is transient across chunk unloads and does not yet replace old weather, resting-height, or entity-temperature consumers.
