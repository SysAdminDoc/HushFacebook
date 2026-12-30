"""Release text for Hushfacebook: the CHANGELOG cut, the translation check, GitHub notes and the index.

  py -3.13 tools/release_text.py cut --version 0.9.0 --summary FILE [--date 2026-10-09]
  py -3.13 tools/release_text.py bump --version 0.9.0
  py -3.13 tools/release_text.py guide
  py -3.13 tools/release_text.py check-translations
  py -3.13 tools/release_text.py github-notes --version 0.9.0 --out FILE [--intro FILE]
  py -3.13 tools/release_text.py index --version 0.9.0 --created 2026-10-09T17:03:42
        --bundle-summary FILE --readme-summary FILE --runtime N --patch N [--device-line TEXT] [--bundle FILE]

Each command checks its inputs and writes nothing when a check fails. scripts/release/release.ps1
runs them in order, and each one can also run alone. The shared Hush release driver
(with its Hushfacebook profile) runs cut, guide, github-notes and
index, and moves the version in gradle.properties and the badge itself.

cut          Renames "## Unreleased" to "## X.Y.Z (date)" and puts the summary first as a
             plain bullet (no label, which is how a Facebook change is written), which Morphe
             Manager shows and the GitHub notes open with. A leftover "**Facebook:** " label on any
             Unreleased bullet is dropped by the cut.
bump         The version in gradle.properties and the README's version badge.
guide        The cut's upkeep beyond the CHANGELOG, from the version gradle.properties already
             holds: the badge's alt text, the adopted sources' fixture evidence in
             sources/facebook-sources.json moved to this release's receipt and the declared
             builds, and the translation check.
check-translations
             Every table in extensions/shared/library/src/main/l10n translates the same strings,
             and L10nTranslations.java is what scripts/gen-l10n.py makes of them.
github-notes The notes for a GitHub release, from the CHANGELOG section: every Facebook bullet kept,
             any leftover Facebook label taken off, bold turned into backticks, Tooling bullets left
             in the CHANGELOG only. --intro opens them with that text in place of the section's
             summary bullet. The in-app update check (ReleaseCheck.java) reads the Facebook
             build a release targets from the notes, so How to update opens with "This release
             targets Facebook <newest declared build>." and no earlier sentence may name another.
index        patches-bundle.json, the README's latest-release sentence and the bug form's version
             placeholder, for the release that was just published. The bundle description is
             the release facts, then the section's ### groups, which Morphe Manager shows for the
             release an app was patched with. --device-line ends the validation paragraph with the
             whole-app walk the bundle passed. --bundle names the shipped bundle the signer is read
             from, build/release-assets/<version>/patches-<version>.mpp unless given.
"""

import argparse
import base64
import binascii
import contextlib
import datetime
import importlib.util
import io
import json
import re
import tempfile
from pathlib import Path
from typing import NoReturn

ROOT = Path(__file__).resolve().parents[1]
REPOSITORY = "SysAdminDoc/Hushfacebook"
PACKAGE = "com.facebook.katana"
LITE_PACKAGE = "com.facebook.lite"
VERSION = re.compile(r"^\d+\.\d+\.\d+$")
DASHES = ("—", "–")
# A bullet with no label is a Facebook change: the repo patches one app, so a "Facebook:" label only
# repeated it. A bullet may still carry that label (or "Facebook - <area>"), which counts the same, and
# "Tooling" marks the development-only ones. Any other label is refused, since it names no change to the app.
APP = "Facebook"
BULLET = re.compile(r"^\* (?:\*\*(?P<scope>Facebook(?: - [^*]+)?|Tooling):\*\* )?(?P<text>\S.*)$")
OTHER_LABEL = re.compile(r"^\* \*\*[^*]+:\*\* ")
# A change no phone has shown yet ("Checked in tests, not yet on a phone."): the CHANGELOG keeps it with
# that note, but the release notes and Manager's description leave it out, so they promise nothing a
# phone hasn't shown. A device check that sees it takes the note off, and the bullet goes in.
UNSEEN = re.compile(r"\bnot yet (?:checked )?on a (?:phone|big screen)\b", re.IGNORECASE)
GROUPS = {"Added": "New in this release", "Fixed": "Fixes", "Changed": "Other changes", "Removed": "Removed",
          "Reported issues": "Reported issues"}
ABI_NAMES = {"ARM64_V8A": "arm64-v8a", "ARMEABI_V7A": "armeabi-v7a", "X86_64": "x86_64", "X86": "x86"}

# ReleaseCheck.java's reading of release notes, kept in step with it: the first sentence holding a
# target phrase counts, and the newest Facebook version in it.
TARGET_PHRASE = re.compile(r"(?i)\b(?:targets?|applied\b[^.\n]{0,60}?\bto)\s+Facebook\s+(?=\d)")
FACEBOOK_VERSION = re.compile(r"(?<![\d.])\d{1,4}(?:\.\d{1,6}){2,5}(?!\d)")
SENTENCE_END = re.compile(r"\.(?=\s|$)|\n")


def fail(message: str) -> NoReturn:
    raise SystemExit(f"[release] {message}")


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8").replace("\r\n", "\n")


def write(path: Path, text: str) -> None:
    path.write_text(text, encoding="utf-8", newline="\n")


def read_paragraph(path: str, what: str) -> str:
    text = read(Path(path)).strip()
    if not text:
        fail(f"{what} is empty: {path}")
    if "\n" in text:
        fail(f"{what} is one paragraph on one line: {path}")
    if any(d in text for d in DASHES):
        fail(f"{what} has an em or en dash: {path}")
    return text


def version_key(version: str) -> tuple:
    return tuple(int(part) for part in version.split("."))


def spoken(items: list[str]) -> str:
    return items[0] if len(items) == 1 else ", ".join(items[:-1]) + " and " + items[-1]


def section_bounds(text: str, heading: str) -> tuple[int, int] | None:
    """Where the body under the "## <heading>" line starts and ends, or None."""
    match = re.search(rf"^## {re.escape(heading)}\n", text, re.MULTILINE)
    if not match:
        return None
    following = re.search(r"^## ", text[match.end():], re.MULTILINE)
    return match.end(), match.end() + following.start() if following else len(text)


def parse_section(body: str, name: str) -> tuple[list[str], list[tuple[str, str, str]]]:
    """The bullets before the first ### heading, and (heading, scope, text) for every other bullet."""
    loose, grouped = [], []
    heading = None
    for line in body.split("\n"):
        if not line.strip():
            continue
        if line.startswith("### "):
            heading = line[4:].strip()
            continue
        bullet = BULLET.match(line)
        if bullet and not bullet.group("scope") and OTHER_LABEL.match(line):
            fail(f"a {name} bullet is labeled for something other than Tooling, so Morphe Manager can't show it as a "
                 f"{APP} change (leave the label off): {line[:80]}")
        if not bullet:
            fail(f"a {name} bullet runs over more than one line, join it: {line[:80]}")
        if any(d in line for d in DASHES):
            fail(f"a {name} bullet has an em or en dash: {line[:80]}")
        if heading is None:
            loose.append(line)
        else:
            grouped.append((heading, bullet.group("scope") or APP, bullet.group("text")))
    return loose, grouped


def cut(root: Path, version: str, summary: str, date: str | None = None) -> str:
    if not VERSION.match(version):
        fail(f"{version} isn't X.Y.Z")
    date = date or datetime.date.today().isoformat()
    try:
        datetime.date.fromisoformat(date)
    except ValueError:
        fail(f"{date} isn't a date written YYYY-MM-DD")
    changelog = root / "CHANGELOG.md"
    text = read(changelog)
    if re.search(rf"^## {re.escape(version)}\b", text, re.MULTILINE):
        fail(f"CHANGELOG already has {version}")
    bounds = section_bounds(text, "Unreleased")
    if bounds is None:
        fail("CHANGELOG has no ## Unreleased")
    start, end = bounds
    loose, grouped = parse_section(text[start:end], "Unreleased")
    if loose:
        fail("an Unreleased bullet sits outside a ### heading, put it under one: " + loose[0][:80])
    if not grouped:
        fail("Unreleased has no bullets")
    if summary.startswith("* ") or OTHER_LABEL.match("* " + summary):
        fail("the summary is the bullet's text alone; cut writes the bullet")
    heading = f"## {version} ({date})"
    # A bullet that still opens with "**Facebook:** " loses the label here, so released text never has it.
    body = re.sub(rf"(?m)^\* \*\*{APP}:\*\* ", "* ", text[start:end].lstrip("\n"))
    new = text[: start - len("## Unreleased\n")] + heading + "\n\n* " + summary + "\n\n" + body + text[end:]
    write(changelog, new)
    return f"{len(grouped)} bullets and the summary under {heading}"


def bump(root: Path, version: str) -> str:
    if not VERSION.match(version):
        fail(f"{version} isn't X.Y.Z")
    properties_path, readme_path = root / "gradle.properties", root / "README.md"
    properties = read(properties_path)
    current = re.search(r"(?m)^version\s*=\s*(\S+)\s*$", properties)
    if not current:
        fail("gradle.properties has no version line")
    if current.group(1) == version:
        fail(f"gradle.properties already says {version}")
    if version_key(version) <= version_key(current.group(1)):
        fail(f"{version} isn't newer than {current.group(1)}")
    properties = swap(properties, r"^version[ \t]*=[ \t]*\S+[ \t]*$", f"version = {version}", "gradle.properties")
    readme = read(readme_path)
    readme = swap(readme, r"img\.shields\.io/badge/version-\d+(?:\.\d+)+-", f"img.shields.io/badge/version-{version}-",
                  "README.md badge")
    readme = swap(readme, r'\balt="Version \d+(?:\.\d+)+"', f'alt="Version {version}"', "README.md badge text")
    write(properties_path, properties)
    write(readme_path, readme)
    return f"gradle.properties and the README badge say {version}, up from {current.group(1)}"


# An adopted source's fixture evidence: the receipt of the release that patched every declared build,
# and those builds. The release that's being cut publishes the next receipt, so the cut moves it there.
LEDGER_EVIDENCE = re.compile(
    r'(?P<head>"receipt": "https://github\.com/' + re.escape(REPOSITORY) + r'/releases/download/)'
    r'v\d+\.\d+\.\d+/release-receipt-\d+\.\d+\.\d+\.json(?P<mid>",\s*"builds": \[)(?P<builds>[^\]]*)(?P<end>\])',
    re.IGNORECASE)


def declared_builds(root: Path) -> list[str]:
    """Each declared Facebook build as the source ledger names it, "591.1.0.61.56 (708120120)", newest first."""
    _, targets = catalog_targets(root)
    builds = []
    for version, codes in targets:
        if codes:
            builds.extend(f"{version} ({code})" for code in codes.values())
        else:
            builds.append(version)
    return builds


def guide(root: Path) -> str:
    """What the shared driver's cut leaves to the repository, run after it moved gradle.properties."""
    properties = read(root / "gradle.properties")
    current = re.search(r"(?m)^version\s*=\s*(\d+\.\d+\.\d+)\s*$", properties)
    if not current:
        fail("gradle.properties has no version = X.Y.Z line")
    version = current.group(1)
    readme_path = root / "README.md"
    readme = swap(read(readme_path), r'\balt="Version \d+(?:\.\d+)+"', f'alt="Version {version}"', "README.md badge text")
    ledger_path = root / "sources" / "facebook-sources.json"
    ledger = read(ledger_path) if ledger_path.is_file() else None
    moved = 0
    if ledger is not None:
        builds = declared_builds(root)

        def evidence(match: re.Match) -> str:
            nonlocal moved
            moved += 1
            indent = re.search(r"\n([ \t]*)\S", match.group("builds"))
            closing = re.search(r"\n([ \t]*)$", match.group("builds"))
            if not indent or not closing:
                fail("sources/facebook-sources.json lists an adopted source's builds on one line; the cut writes one per line")
            items = ",".join(f"\n{indent.group(1)}{json.dumps(build)}" for build in builds)
            return (f"{match.group('head')}v{version}/release-receipt-{version}.json{match.group('mid')}"
                    f"{items}\n{closing.group(1)}{match.group('end')}")

        ledger = LEDGER_EVIDENCE.sub(evidence, ledger)
        try:
            json.loads(ledger)
        except ValueError as error:
            fail(f"sources/facebook-sources.json wouldn't read as JSON after the move: {error}")
    # Read before anything is written, so a table out of step leaves the README and the ledger as they were.
    translations = check_translations(root)
    write(readme_path, readme)
    if ledger is not None:
        write(ledger_path, ledger)
    return (f"the README badge reads {version}; {moved} adopted source{'s' if moved != 1 else ''} name "
            f"release-receipt-{version}.json; {translations}")


def load_generator(root: Path):
    path = root / "scripts" / "gen-l10n.py"
    if not path.is_file():
        fail(f"no translation generator at {path}")
    spec = importlib.util.spec_from_file_location("hushfacebook_gen_l10n", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.L10N = str(root / "extensions" / "shared" / "library" / "src" / "main" / "l10n")
    return module


def check_translations(root: Path) -> str:
    generator = load_generator(root)
    tables_dir = Path(generator.L10N)
    paths = sorted(tables_dir.glob("*.tsv"))
    if not paths:
        fail(f"no translation tables in {tables_dir}")
    try:
        with contextlib.redirect_stdout(io.StringIO()):
            tables = {path.stem: generator.read(str(path)) for path in paths}
    except SystemExit as stop:
        fail(f"a translation table doesn't read: {stop}")
    # A language with more plural forms than English carries extra "<other form>|few" rows, so the
    # tables are compared by the English each row translates.
    keys = {language: {generator.plural_base(key) for key in table} for language, table in tables.items()}
    every = set().union(*keys.values())
    problems = []
    for language, table in sorted(keys.items()):
        missing = sorted(every - table)
        if missing:
            problems.append(f"{language} lacks {len(missing)}: " + "; ".join(m[:50] for m in missing[:3]))
    if problems:
        fail("a string isn't translated in every table:\n  " + "\n  ".join(problems))
    shared = root / "extensions/shared/library/src/main/java/app/morphe/extension/shared"
    committed = shared / "L10nTranslations.java"
    if not committed.is_file():
        fail(f"no generated translations at {committed}")

    def generated(folder: Path) -> dict[str, bytes]:
        return {path.name: path.read_bytes() for path in sorted(folder.iterdir())
                if path.name == committed.name or generator.TABLE_FILE.match(path.name)}

    with tempfile.TemporaryDirectory() as scratch:
        generator.JAVA = str(Path(scratch) / committed.name)
        try:
            with contextlib.redirect_stdout(io.StringIO()):
                generator.main()
        except SystemExit as stop:
            fail(f"scripts/gen-l10n.py stopped: {stop}")
        fresh = generated(Path(scratch))
    if fresh != generated(shared):
        fail("L10nTranslations.java or an L10nTable class isn't what scripts/gen-l10n.py makes of the tables. "
             "Run it and commit the result.")
    return f"{len(tables)} tables translate the same {len(every)} strings, and L10nTranslations.java is current"


def catalog_targets(root: Path) -> tuple[int, list[tuple[str, dict]]]:
    """Facebook's own patch count and its declared builds, newest first, with their version codes.
    Facebook Lite's patches share the catalog (#92) and aren't counted here."""
    data = json.loads(read(root / "patches-list.json"))
    patches = data["patches"] if isinstance(data, dict) else data
    targets = {}
    for patch in patches:
        for app in patch.get("compatibility") or []:
            if app.get("packageName") != PACKAGE:
                continue
            for target in app.get("targets") or []:
                if target.get("version") and not target.get("experimental"):
                    targets[target["version"]] = target.get("versionCodes") or {}
    if not targets:
        fail(f"patches-list.json declares no {PACKAGE} build")
    ordered = sorted(targets.items(), key=lambda item: version_key(item[0]), reverse=True)
    facebooks = [patch for patch in patches
                 if any(app.get("packageName") == PACKAGE for app in patch.get("compatibility") or [])]
    return len(facebooks), ordered


def lite_target(root: Path) -> dict[str, str]:
    """The newest Facebook Lite build the catalog declares for each ABI, empty while it has no Lite patch (#92).

    Meta can put a Lite build out for one ABI alone (545 came for armeabi-v7a only, #771), so the
    newest version differs per ABI then. A target that lists no version codes counts for both."""
    data = json.loads(read(root / "patches-list.json"))
    patches = data["patches"] if isinstance(data, dict) else data
    newest: dict[str, str] = {}
    for patch in patches:
        for app in patch.get("compatibility") or []:
            if app.get("packageName") != LITE_PACKAGE:
                continue
            for target in app.get("targets") or []:
                version = target.get("version")
                if not version or target.get("experimental"):
                    continue
                for abi in target.get("versionCodes") or ("ARM64_V8A", "ARMEABI_V7A"):
                    if abi not in newest or version_key(version) > version_key(newest[abi]):
                        newest[abi] = version
    return newest


def lite_sentence(newest: dict[str, str]) -> str:
    """The index's Facebook Lite sentence: one build, or the 32-bit and 64-bit builds when they differ."""
    # "Facebook Lite <build>" stays out of facts_in, which reads "Facebook <build>" as the target.
    v7, v8 = newest.get("ARMEABI_V7A"), newest.get("ARM64_V8A")
    if v7 and v8 and v7 != v8:
        builds = f" works too, on {v7} for 32-bit phones and {v8} for 64-bit ones."
        return f" Facebook Lite ({LITE_PACKAGE}){builds}"
    return f" Facebook Lite {max(newest.values(), key=version_key)} ({LITE_PACKAGE}) works too."


def manager_floor(root: Path) -> str:
    match = re.search(r'(?m)^\s*manager-floor\s*=\s*"([^"]+)"', read(root / "gradle" / "libs.versions.toml"))
    if not match:
        fail("gradle/libs.versions.toml pins no manager-floor")
    return match.group(1)


def target_in(notes: str) -> tuple[str | None, str | None]:
    """ReleaseCheck.targetIn: the newest Facebook version the first target sentence names, and that sentence."""
    for phrase in TARGET_PHRASE.finditer(notes):
        end = SENTENCE_END.search(notes, phrase.end())
        stop = end.start() if end else len(notes)
        sentence = notes[phrase.end(): min(stop, phrase.end() + 200)]
        found = FACEBOOK_VERSION.findall(sentence)
        if found:
            newest = max(found, key=version_key)
            return newest, notes[phrase.start(): min(stop, phrase.end() + 200)]
    return None, None


def plain(text: str) -> str:
    """A CHANGELOG bullet's text as GitHub notes write it: bold names in backticks."""
    return re.sub(r"\*\*([^*]+)\*\*", r"`\1`", text)


def update_steps(root: Path) -> str:
    _, targets = catalog_targets(root)
    newest, codes = targets[0]
    step = f"2. Patch Facebook `{newest}`."
    if "ARM64_V8A" in codes:
        step += f" On most phones that's build `{codes['ARM64_V8A']}`, the arm64-v8a one."
    if "ARMEABI_V7A" in codes:
        step += f" Phones with a 32-bit processor take build `{codes['ARMEABI_V7A']}`, the armeabi-v7a one."
    for abi, code in codes.items():
        if abi not in ("ARM64_V8A", "ARMEABI_V7A"):
            step += f" Build `{code}` is the {ABI_NAMES.get(abi, abi.lower())} one."
    older = [f"`{version}` (build `{next(iter(c.values()))}`)" if c else f"`{version}`" for version, c in targets[1:]]
    if older:
        step += f" Facebook {spoken(older)} still work{'s' if len(older) == 1 else ''}."
    return "\n".join([
        f"1. Update Morphe Manager to {manager_floor(root)} or newer, then refresh the Hushfacebook source.",
        step,
        "3. Install over your current patched Facebook with the manager's existing signing key. Keep that key so "
        "updates keep working.",
    ])


def github_notes(root: Path, version: str, intro: str | None = None) -> tuple[str, str]:
    text = read(root / "CHANGELOG.md")
    match = re.search(rf"^## {re.escape(version)} \(\d{{4}}-\d{{2}}-\d{{2}}\)$", text, re.MULTILINE)
    if not match:
        fail(f"CHANGELOG has no dated {version} heading. Run cut first.")
    bounds = section_bounds(text, match.group(0)[3:])
    loose, grouped = parse_section(text[bounds[0]:bounds[1]], version)
    if len(loose) != 1 or BULLET.match(loose[0]).group("scope") == "Tooling":
        fail(f"the {version} section opens with {len(loose)} bullets before its first ### heading, and the notes "
             "open with one, the Facebook summary cut writes")
    # The shared driver hands over the release summary's intro, which may run to more than the one
    # paragraph the cut put in the CHANGELOG. Its words open the notes; the section still needs the bullet.
    intro = intro.strip() if intro and intro.strip() else plain(BULLET.match(loose[0]).group("text"))
    blocks = {name: [] for name in GROUPS.values()}
    shown = 0
    for heading, scope, bullet in grouped:
        if scope == "Tooling" or UNSEEN.search(bullet):
            continue
        shown += 1
        if heading in GROUPS:
            blocks[GROUPS[heading]].append(plain(bullet))
        else:
            fail(f"the {version} section has a ### {heading} heading the notes have no place for "
                 f"({', '.join(GROUPS)})")
    parts = [intro]
    for name, bullets in blocks.items():
        if bullets:
            parts.append(name)
            parts.extend("- " + bullet for bullet in bullets)
    parts.append(f"The [changelog](https://github.com/{REPOSITORY}/blob/main/CHANGELOG.md) has every earlier release "
                 f"too, and the oldest ones are in its "
                 f"[archive](https://github.com/{REPOSITORY}/blob/main/docs/changelog-archive.md).")
    _, targets = catalog_targets(root)
    newest = targets[0][0]
    parts.append("How to update")
    # The sentence installed builds read the target from (TARGET_PHRASE), so it keeps that wording.
    parts.append(f"This release targets Facebook {newest}.")
    parts.append(update_steps(root))
    parts.append(f"The `.mpp` download is a patch bundle, not a Facebook APK. "
                 f"[Installation instructions](https://github.com/{REPOSITORY}#install).")
    parts.append("Look over a diagnostic report before you share it. The filter can still miss private text it "
                 "doesn't recognize.")
    notes = "\n\n".join(parts) + "\n"
    if any(d in notes for d in DASHES):
        fail("the notes have an em or en dash")
    kept = sum(1 for line in notes.split("\n") if line.startswith("- "))
    if kept != shown:
        fail(f"{kept} of the section's {shown} Facebook bullets made it into the notes")
    said, sentence = target_in(notes)
    if said != newest:
        fail(f"the app's update check would read Facebook {said} as this release's target, from \"{sentence}\". "
             f"It's {newest}: reword that sentence, or say {newest} first.")
    return notes, f"notes for {version}: the summary and {kept} bullets, target Facebook {said}"


def changelog_groups(root: Path, version: str) -> str:
    """The ### groups of the version's CHANGELOG section, every bullet as the CHANGELOG writes it.

    Morphe Manager shows the bundle description, not the CHANGELOG, for a release an app was
    patched with (its changelog dialog lists only what came after that version, and falls back to
    the description when nothing did). Morphe's own description is its changelog section, so the
    groups go in for the newest release to read like every older one (#143).
    """
    text = read(root / "CHANGELOG.md")
    match = re.search(rf"^## {re.escape(version)} \(\d{{4}}-\d{{2}}-\d{{2}}\)$", text, re.MULTILINE)
    if not match:
        fail(f"CHANGELOG has no dated {version} heading. Run cut first.")
    bounds = section_bounds(text, match.group(0)[3:])
    _, grouped = parse_section(text[bounds[0]:bounds[1]], version)
    if not grouped:
        fail(f"the {version} section has no bullets under a ### heading for the description")
    blocks: dict[str, list[str]] = {}
    for heading, scope, bullet in grouped:
        if scope != "Tooling" and UNSEEN.search(bullet):
            continue
        # Facebook changes go in unlabeled, the way the CHANGELOG writes them. Tooling keeps its label.
        blocks.setdefault(heading, []).append(f"* **{scope}:** {bullet}" if scope == "Tooling" else f"* {bullet}")
    return "\n\n".join(f"### {heading}\n\n" + "\n".join(bullets) for heading, bullets in blocks.items())


def facts_in(text: str) -> tuple[set, set]:
    counts = set(re.findall(r"(?<![\d.])(\d+) patches\b", text))
    builds = set(re.findall(r"Facebook\s+(\d+(?:\.\d+)+)(?!\d)", text))
    return counts, builds


def swap(text: str, pattern: str, replacement: str, name: str) -> str:
    new, count = re.subn(pattern, lambda _: replacement, text, flags=re.MULTILINE)
    if count != 1:
        fail(f"{name}: {count} places matched {pattern[:60]!r}, not one")
    return new


def strict_b64_length(text: str) -> int:
    """How many bytes [text] decodes to as strict Base64, as java.util.Base64's basic decoder reads it, or -1."""
    try:
        return len(base64.b64decode(text, validate=True))
    except (binascii.Error, ValueError):
        return -1


def bundle_signer(path: Path) -> str | None:
    """The public key a well-formed MorpheSig1 comment names, or None.

    Well formed is what Manager's PatchBundleSignature needs before it checks anything: the exact tag, a
    32-byte key and a 64-byte signature in strict Base64 (it turns a decode failure into a refusal). This
    doesn't verify the signature itself. signBundle in patches/build.gradle.kts verifies its own before it
    writes the comment.
    """
    data = path.read_bytes()
    # The end record is the last thing in the file, followed only by a comment of at most 65535 bytes.
    for start in range(len(data) - 22, max(-1, len(data) - 22 - 65536), -1):
        if data[start:start + 4] == b"PK\x05\x06" and start + 22 + int.from_bytes(data[start + 20:start + 22], "little") == len(data):
            comment = data[start + 22:].decode("latin-1")
            parts = comment.split(" ")
            # Case-sensitive, as the reference's startsWith is: "morphesig1" reads there as unsigned.
            if not comment.startswith("MorpheSig1 ") or len(parts) != 3:
                return None
            return parts[1] if strict_b64_length(parts[1]) == 32 and strict_b64_length(parts[2]) == 64 else None
    fail(f"{path.name} has no zip end record")


def index(root: Path, version: str, created: str, bundle_summary: str, readme_summary: str,
          runtime: int, patch: int, device_line: str = "", bundle_file: Path | None = None) -> str:
    if not VERSION.match(version):
        fail(f"{version} isn't X.Y.Z")
    try:
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}", created):
            raise ValueError(created)
        datetime.datetime.fromisoformat(created)
    except ValueError:
        fail(f"{created} isn't a UTC time written YYYY-MM-DDTHH:MM:SS, with no Z or offset, as Morphe Manager reads it")
    if runtime <= 0 or patch <= 0:
        fail("the runtime and patch test counts come from a full run, so neither is zero")
    count, targets = catalog_targets(root)
    newest, codes = targets[0]
    older = [v for v, _ in targets[1:]]
    floor = manager_floor(root)
    bundle_path = root / "patches-bundle.json"
    bundle = json.loads(read(bundle_path))
    previous = str(bundle.get("version", ""))
    if previous == version:
        fail(f"patches-bundle.json already names {version}")
    # Morphe Manager 2.4.0 takes the first bundle of a source signed by public_key, then pins the key
    # that signed it and refuses any later bundle not signed by that key, an unsigned one included.
    signing = {}
    public_key_path = root / "morphe-signing.pub"
    if public_key_path.exists():
        public_key = read(public_key_path).strip()
        try:
            raw = base64.b64decode(public_key, validate=True)
        except binascii.Error:
            raw = b""
        # Manager compares the key as a string, so it has to be the one form a signature comment carries.
        if len(raw) != 32 or base64.b64encode(raw).decode("ascii") != public_key:
            fail("morphe-signing.pub isn't a Base64 Ed25519 public key, 32 bytes written as a MorpheSig1 comment writes them")
        if bundle.get("public_key", public_key) != public_key:
            fail("morphe-signing.pub isn't the key patches-bundle.json publishes. Every Manager that installed a signed "
                 "bundle pinned the published key and refuses one signed by another, so sign with that key.")
        # The index points download_url at this release's bundle, so it names the key only when that bundle carries it.
        shipped = bundle_file or root / "build" / "release-assets" / version / f"patches-{version}.mpp"
        if bundle_file and bundle_file.name != f"patches-{version}.mpp":
            fail(f"--bundle names {bundle_file.name}, and the index points Manager at patches-{version}.mpp")
        if not shipped.is_file() and bundle_file:
            fail(f"there's no bundle at {bundle_file} to read the signer from")
        if not shipped.is_file():
            fail(f"there's no {shipped.name} in build/release-assets/{version} to read the signer from. Run -Stage bundle first.")
        signer = bundle_signer(shipped)
        if signer != public_key:
            fail(f"{shipped.name} {'carries no signature Manager can read' if signer is None else 'is signed by another key'}, and Manager refuses it "
                 "under an index that publishes morphe-signing.pub's key. Rebuild it with HUSHFACEBOOK_SIGNING_KEY_FILE, or "
                 "the hushfacebook.signingKeyFile Gradle property, pointing at that key.")
        signing["public_key"] = public_key
    elif "public_key" in bundle:
        fail("patches-bundle.json publishes a signing key and morphe-signing.pub is gone. A Manager that installed a "
             "signed bundle pinned that key and refuses a bundle without it, so put the file back.")

    # No "newest release" claim: Facebook can ship a newer build before the retarget does (590 did for 0.28.0).
    first = f"Hushfacebook v{version} targets Facebook {newest} ({PACKAGE})"
    first += f", and {spoken(older)} still work{'s' if len(older) == 1 else ''}." if older else "."
    lite = lite_target(root)
    if lite:
        first += lite_sentence(lite) + " Run its APK through Hush Unpacker, then patch the APK it makes."
    patch_line = f"Patch the arm64-v8a bundle of Facebook {newest}"
    if "ARM64_V8A" in codes:
        patch_line += f", build {codes['ARM64_V8A']}"
    if "ARMEABI_V7A" in codes:
        patch_line += f", or its 32-bit build {codes['ARMEABI_V7A']}"
    patch_line += "."
    if older:
        older_builds = [f"{v} ({next(iter(c.values()))})" if c else v for v, c in targets[1:]]
        patch_line += f" Build{'s' if len(older) > 1 else ''} {spoken(older_builds)} still work{'' if len(older) > 1 else 's'}."
    walked = f" {device_line.strip()}" if device_line.strip() else ""
    if "\n" in walked:
        fail("the device line is one sentence on one line")
    description = "\n\n".join([
        first,
        bundle_summary,
        f"Validation: {runtime} runtime tests passed locally. All {patch} patch tests passed too, along with both "
        f"Android lints. All {count} patches applied to Facebook {spoken([newest] + older)}, and the resource and "
        f"injected-code checks passed.{walked}",
        "Review diagnostic reports for private data before sharing them.",
        f"Needs Morphe Manager {floor} or newer. {patch_line} The .mpp is a patch bundle, not a Facebook APK. Keep "
        "the manager's existing signing key when updating.",
    ])
    if any(d in description + readme_summary for d in DASHES):
        fail("the summaries have an em or en dash")
    counts, builds = facts_in(description)
    if counts != {str(count)} or builds != {newest}:
        fail(f"the description has to name {count} patches and Facebook {newest} alone, and it names "
             f"{', '.join(sorted(counts)) or 'no'} patch counts and Facebook {', '.join(sorted(builds))}. "
             "Check the bundle summary.")
    # After the facts check, which reads the prose alone: a bullet may name an older build or count.
    # validate-release-facts.ps1 reads the description up to its first ### line for the same reason.
    description += "\n\n" + changelog_groups(root, version)
    bundle.update({
        "created_at": created,
        "description": description,
        "download_url": f"https://github.com/{REPOSITORY}/releases/download/v{version}/patches-{version}.mpp",
        "version": version,
        **signing,
    })
    readme_path = root / "README.md"
    # The summary is the list alone; 0.27.0's held the whole sentence, and the README read it twice.
    readme_summary = re.sub(r"^\s*It includes all changes since v\d+\.\d+\.\d+, among them\s+", "", readme_summary)
    readme_summary = re.sub(r",?\s*as the \[changelog\]\(CHANGELOG\.md\) describes\.?\s*$", "", readme_summary)
    sentence = (f"The latest release is [v{version}](https://github.com/{REPOSITORY}/releases/tag/v{version}), with "
                f"{count} patches. It includes all changes since v{previous}, among them {readme_summary.rstrip('.')}, "
                "as the [changelog](CHANGELOG.md) describes.")
    readme = swap(read(readme_path), r"^The latest release is \[v\d+\.\d+\.\d+\]\(.*$", sentence, "README.md")
    # While a retarget waited for this release, a note opening the install section sent readers to
    # the build the old bundle patched (#751). This release patches the declared one, so it goes.
    readme = re.sub(r"(?m)^Until the next release, download Facebook .*\n\n", "", readme)
    form_path = root / ".github" / "ISSUE_TEMPLATE" / "bug_report.yml"
    form, swapped = re.subn(r"(?m)^([ \t]*placeholder:[ \t]*)Version \S+ for Facebook \S+[ \t]*$",
                            lambda m: f"{m.group(1)}Version {version} for Facebook {newest}", read(form_path))
    if swapped != 1:
        fail(f"bug_report.yml: {swapped} version placeholders matched, not one")
    write(bundle_path, json.dumps(bundle, indent=2, ensure_ascii=False) + "\n")
    write(readme_path, readme)
    write(form_path, form)
    return f"index, README and bug form point at v{version}: {count} patches, Facebook {newest}"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=str(ROOT), help=argparse.SUPPRESS)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("cut")
    p.add_argument("--version", required=True)
    p.add_argument("--summary", required=True)
    p.add_argument("--date")
    sub.add_parser("bump").add_argument("--version", required=True)
    sub.add_parser("guide")
    sub.add_parser("check-translations")
    p = sub.add_parser("github-notes")
    p.add_argument("--version", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--intro")
    p = sub.add_parser("index")
    for name in ("--version", "--created", "--bundle-summary", "--readme-summary"):
        p.add_argument(name, required=True)
    p.add_argument("--runtime", type=int, required=True)
    p.add_argument("--patch", type=int, required=True)
    p.add_argument("--device-line", default="")
    p.add_argument("--bundle")
    args = parser.parse_args()
    root = Path(args.root)
    if args.command == "cut":
        said = cut(root, args.version, read_paragraph(args.summary, "The summary"), args.date)
    elif args.command == "bump":
        said = bump(root, args.version)
    elif args.command == "guide":
        said = guide(root)
    elif args.command == "check-translations":
        said = check_translations(root)
    elif args.command == "github-notes":
        intro = read(Path(args.intro)) if args.intro else None
        if intro is not None and any(d in intro for d in DASHES):
            fail(f"the intro has an em or en dash: {args.intro}")
        notes, said = github_notes(root, args.version, intro)
        write(Path(args.out), notes)
    else:
        said = index(root, args.version, args.created, read_paragraph(args.bundle_summary, "The bundle summary"),
                     read_paragraph(args.readme_summary, "The README summary"), args.runtime, args.patch,
                     args.device_line, Path(args.bundle) if args.bundle else None)
    print(f"[release] {said}")


if __name__ == "__main__":
    main()
