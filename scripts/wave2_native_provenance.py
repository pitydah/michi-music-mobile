"""Read-only preflight for the existing native build recipe. Does not fetch/build."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path


PINS = {
    "flac": "1507800de4b70e21be71f38caa0d9079d0bc6e45",
    "ffmpeg": "db69d06eeeab4f46da15030a80d539efb4503ca8",
}


def git(repo, *args):
    p = subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True)
    return p.stdout


def inspect_checkout(repo, pin):
    repo = Path(repo).resolve(strict=True)
    if not re.fullmatch(r"[0-9a-f]{40}", pin):
        raise ValueError("expected full SHA-1 pin")
    if Path(git(repo, "rev-parse", "--show-toplevel").decode().strip()).resolve() != repo:
        raise ValueError("provide repository root")
    head = git(repo, "rev-parse", "HEAD^{commit}").decode().strip()
    if head != pin:
        raise ValueError(f"HEAD {head} differs from pin {pin}")
    if git(repo, "status", "--porcelain=v1", "--untracked-files=all", "--ignore-submodules=none"):
        raise ValueError("checkout not clean")
    tree = git(repo, "rev-parse", "HEAD^{tree}").decode().strip()
    # A git archive does not include submodule contents. Require separate provenance.
    if any(entry.startswith(b"160000 ") for entry in git(repo, "ls-tree", "-r", "-z", pin).split(b"\0")):
        raise ValueError("submodule provenance must be resolved separately")
    digest = hashlib.sha256()
    count = 0
    # Hash exact bytes of the committed archive; no working-tree or ignored files used.
    with subprocess.Popen(["git", "-C", str(repo), "archive", "--format=tar", pin], stdout=subprocess.PIPE) as p:
        assert p.stdout is not None
        for chunk in iter(lambda: p.stdout.read(1024 * 1024), b""):
            digest.update(chunk)
            count += len(chunk)
        if p.wait() != 0:
            raise RuntimeError("git archive failed")
    if not count:
        raise ValueError("empty archive")
    if git(repo, "rev-parse", "HEAD^{commit}").decode().strip() != pin or git(repo, "status", "--porcelain=v1", "--untracked-files=all", "--ignore-submodules=none"):
        raise ValueError("checkout changed during inspection")
    return {"commit": head, "tree": tree, "archive_format": "git archive --format=tar <commit>",
            "archive_bytes": count, "archive_sha256": digest.hexdigest(),
            "git_version": git(repo, "--version").decode().strip(), "scope": "committed archive only"}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in PINS:
        p.add_argument("--" + name, type=Path, required=True)
    a = p.parse_args()
    print(json.dumps({"schema": 1, "sources": {n: inspect_checkout(getattr(a, n), pin) for n, pin in PINS.items()}}, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
