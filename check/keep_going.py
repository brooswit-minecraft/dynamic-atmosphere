"""Lets the boot check go on after a stage fails, so one run shows every failing stage; it still fails at the end."""
from pathlib import Path

path = Path("scripts/boot-layered-blocks.py")
text = path.read_text()
old = '\n\nif __name__ == "__main__":\n    main()\n'
if text.count(old) != 1:
    raise SystemExit("expected exactly one main call")
path.write_text(text.replace(old, '''

def _keep_going(name, stage):
    def run(*args):
        try:
            stage(*args)
            print(f"STAGE OK {name}", flush=True)
        except Exception as problem:
            print(f"STAGE FAILED {name}: {str(problem)[:1500]}", flush=True)
            FAILED.append(name)
    return run


if __name__ == "__main__":
    FAILED = []
    for _name in [name for name in globals() if name.startswith("boot_")]:
        globals()[_name] = _keep_going(_name, globals()[_name])
    main()
    if FAILED:
        raise SystemExit(f"Failed stages: {FAILED}")
'''))
