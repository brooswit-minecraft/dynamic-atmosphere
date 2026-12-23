"""Reads the checked-in Modrinth publishing setting from distribution.properties.

The setting is either `enabled` or `disabled`; anything else (a typo, a missing line, a value set
twice) fails, so a release never guesses whether to publish to Modrinth.

Usage:
  python3 scripts/modrinth_publishing.py --mod-only true|false
      Prints `enabled=true` or `enabled=false` for $GITHUB_OUTPUT. Fails when Modrinth publishing
      is disabled and an integrated release was asked for, because the modpack update depends on
      the Modrinth read-back.
  python3 scripts/modrinth_publishing.py --require-enabled
      Fails unless Modrinth publishing is enabled.
"""
from pathlib import Path
import sys

SETTING = "modrinth_publishing"
VALUES = {"enabled": True, "disabled": False}
DEFAULT_FILE = Path(__file__).resolve().parents[1] / "distribution.properties"


def modrinth_enabled(text):
    values = []
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        key, sep, value = line.partition("=")
        if sep and key.strip() == SETTING:
            values.append(value.strip())
    if len(values) != 1:
        raise SystemExit(f"distribution.properties must set {SETTING} exactly once (found {len(values)})")
    if values[0] not in VALUES:
        raise SystemExit(f"{SETTING} must be enabled or disabled, not {values[0]!r}")
    return VALUES[values[0]]


def main(argv, path=DEFAULT_FILE):
    enabled = modrinth_enabled(Path(path).read_text())
    if argv[:1] == ["--require-enabled"] and len(argv) == 1:
        if not enabled:
            raise SystemExit("Modrinth publishing is disabled in distribution.properties; nothing was sent to Modrinth")
        return "enabled=true"
    if argv[:1] == ["--mod-only"] and len(argv) == 2 and argv[1] in ("true", "false"):
        if not enabled and argv[1] == "false":
            raise SystemExit(
                "Integrated release refused: it updates the modpack from the Modrinth read-back, and "
                "Modrinth publishing is disabled in distribution.properties. Run a mod-only release instead.")
        return f"enabled={'true' if enabled else 'false'}"
    raise SystemExit(__doc__)


if __name__ == "__main__":
    print(main(sys.argv[1:]))
