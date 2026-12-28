"""Draft the GitHub release notes right after the CHANGELOG cut.

  py -3.13 tools/gen-release-notes.py

The shared Hush release driver runs this at the end of its cut, after tools/release_text.py cut and
guide, for the version gradle.properties then holds. It builds the notes the publish step will post
(release_text.py github-notes) from the section the cut just wrote and leaves them in
build/release-notes/notes-draft-<version>.md, which git ignores. A bullet the notes have no place for,
a dash, or a sentence the in-app update check would read the wrong Facebook build from stops the
release here, before the bundle, the tests and the walk, rather than at publish after all of them.

Hushfacebook carries no release notes inside its extension (ReleaseCheck.java reads them from GitHub),
so there is nothing to embed and nothing tracked changes.
"""

import argparse
import re
import sys
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, str(Path(__file__).resolve().parent))

import release_text  # noqa: E402


def draft(root: Path) -> tuple[Path, str]:
    properties = release_text.read(root / "gradle.properties")
    current = re.search(r"(?m)^version\s*=\s*(\d+\.\d+\.\d+)\s*$", properties)
    if not current:
        release_text.fail("gradle.properties has no version = X.Y.Z line")
    version = current.group(1)
    notes, said = release_text.github_notes(root, version)
    out = root / "build" / "release-notes" / f"notes-draft-{version}.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    release_text.write(out, notes)
    return out, said


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=str(release_text.ROOT), help=argparse.SUPPRESS)
    root = Path(parser.parse_args().root)
    out, said = draft(root)
    print(f"[release] {said}; the draft is {out.relative_to(root).as_posix()}")


if __name__ == "__main__":
    main()
