"""Build the Android distribution inventory from locked Cargo and resolved Gradle inputs."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET


def build(modules, output):
    output.mkdir(parents=True, exist_ok=True)
    for name in ("LICENSE", "NOTICE", "THIRD_PARTY.md"):
        shutil.copyfile(name, output / name)
    inventory = ["Tarane dependency inventory", "Includes build dependencies. See THIRD_PARTY.md for scope."]
    texts = {}
    missing = []
    upstream = json.loads(Path("licenses/upstream.json").read_text())

    def include(label, paths):
        found = False
        for path in sorted(paths):
            if not path.is_file():
                continue
            text = path.read_text(errors="replace").strip()
            if text:
                texts.setdefault(text, []).append(f"{label} / {path.name}")
                found = True
        if not found:
            missing.append(label)

    packages = {}
    for target in ("aarch64-linux-android", "armv7-linux-androideabi", "x86_64-linux-android"):
        data = json.loads(subprocess.check_output([
            "cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform", target,
        ]))
        packages.update({pkg["id"]: pkg for pkg in data["packages"] if pkg["id"] not in data["workspace_members"]})
    inventory.append("\nRust")
    for key in sorted(packages):
        pkg = packages[key]
        label = f"{pkg['name']} {pkg['version']}"
        directory = Path(pkg["manifest_path"]).parent
        source = pkg["repository"] or f"https://crates.io/crates/{pkg['name']}/{pkg['version']}"
        inventory.append(f"{label} | {pkg['license'] or 'see upstream files'} | {source}")
        if pkg["name"] == "askama_derive" and not pkg["source"]:
            inventory.append("  Tarane modifications: parse configuration with toml and remove unused ResultIter. See vendor/README.md.")
        paths = {p for p in directory.iterdir() if p.name.lower().startswith(
            ("license", "licence", "notice", "copying", "copyright", "unlicense"))}
        if pkg["license_file"]:
            paths.add(directory / pkg["license_file"])
        if pkg["name"] == "rquickjs-sys":
            paths.add(directory / "quickjs/LICENSE")
        vcs = directory / ".cargo_vcs_info.json"
        if not paths and vcs.exists():
            revision = json.loads(vcs.read_text())["git"]["sha1"]
            if revision in upstream:
                repo, *files = upstream[revision]
                for file in files:
                    notice = Path("licenses") / repo.split("/")[1] / Path(file).name
                    if not notice.is_file():
                        raise ValueError(f"Missing notice: {notice}")
                    paths.add(notice)
                inventory.append(f"  Notice source: https://github.com/{repo}/tree/{revision}")
            if (label == "smptera-format-identifiers-rust 0.4.0"
                    and revision == "7f412171861df3d0cbea8e002052ce9968984ae5"
                    and pkg["license"] == "MIT/Apache-2.0"):
                # Upstream ships no NOTICE or licence file. See docs/notice-review.md.
                paths.add(Path("licenses/Apache-2.0.txt"))
                inventory.extend((
                    "  Author: David Holroyd. Tarane uses the Apache-2.0 option.",
                    f"  Source: {source}/tree/{revision}/smptera-format-identifiers-rust",
                    "  MPEG-TS format identifiers: SMPTE Registration Authority, https://smpte-ra.org/registered-mpeg-ts-ids",
                ))
        include(label, paths)

    inventory.append("\nAndroid runtime")
    for line in modules.read_text().splitlines():
        coordinate, _, pom = line.partition("\t")
        licenses = set()
        if pom:
            root = ET.parse(pom)
            for entry in root.findall("./{*}licenses/{*}license"):
                licenses.add(" ".join((entry.findtext("{*}name") or "", entry.findtext("{*}url") or "")).strip())
            # These POMs inherit their licence from guava-parent. Recheck on parent upgrades.
            parent = root.find("./{*}parent")
            if parent is not None and parent.findtext("{*}groupId") == "com.google.guava" and \
                    parent.findtext("{*}artifactId") == "guava-parent" and \
                    parent.findtext("{*}version") in {"26.0-android", "33.3.1-android"}:
                licenses.add("Apache-2.0 (guava-parent) https://www.apache.org/licenses/LICENSE-2.0")
        if not any(licenses):
            missing.append(coordinate)
        inventory.append(f"{coordinate} | {', '.join(sorted(licenses)) or 'review POM'}")
    if not any("media3-exoplayer:" in row for row in inventory):
        raise ValueError("Incomplete Gradle inventory")
    inventory.append("\nReview: no top-level Rust notice or no cached Android POM licence found")
    inventory.extend(missing or ["None"])
    inventory.append("\nEmbedded JavaScript notices")
    for script in sorted(Path("assets/ejs").glob("*.js")):
        header, end, _ = script.read_text().partition("*/")
        if not end or "SPDX-License-Identifier" not in header:
            raise ValueError(f"Check the licence header in {script}")
        inventory.append(header + end)
    for text, labels in texts.items():
        inventory.extend(("", ", ".join(labels), text))
    (output / "THIRD_PARTY.txt").write_text("\n".join(inventory) + "\n")
    print(f"Recorded {len(packages)} Cargo packages and {len(modules.read_text().splitlines())} "
          f"Android components. Notices requiring review: {len(missing)}.")
    if missing:
        raise SystemExit("Review missing dependency notices: " + ", ".join(missing))


if __name__ == "__main__":
    build(*map(Path, sys.argv[1:]))
