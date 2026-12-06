"""Fetch and verify the pinned benchmark corpus using only the standard library and the JDK."""
import argparse
import csv
import gzip
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent


def child(directory, name):
    path = (directory / name).resolve()
    if path == directory or directory not in path.parents:
        raise ValueError(f"path outside {directory}: {name}")
    return path


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def copy_stream(stream, path):
    with path.open("wb") as out:
        shutil.copyfileobj(stream, out, length=1024 * 1024)


def acquire(url, path):
    if url.startswith("repo:"):
        shutil.copyfile(child(ROOT, url.removeprefix("repo:")), path)
    elif url.startswith("synthetic:"):
        _, kind, count = url.split(":")
        subprocess.run(["java", HERE / "Synth.java", kind, count, path], check=True)
    else:
        subprocess.run(["curl", "--fail", "--location", "--silent", "--show-error",
                        "--retry", "3", "--output", path, url], check=True)


def download(row, cache):
    path = child(cache, row["name"])
    path.parent.mkdir(parents=True, exist_ok=True)
    expected = row["sha256"]

    def verify(candidate):
        actual = digest(candidate)
        if actual != expected:
            raise ValueError(f"{path.name}: expected SHA-256 {expected}, got {actual}")

    if path.exists():
        verify(path)
    else:
        with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
            incoming = Path(tmp) / "download"
            acquire(row["url"], incoming)
            verify(incoming)
            incoming.replace(path)

    return path


def extract(row, archive, cache):
    # A list separated by | includes dependencies (for instance a glTF buffer) alongside its model.
    names = row["model"].split("|")
    if names == [row["name"]]:
        return
    with tempfile.TemporaryDirectory(dir=cache) as tmp:
        stage = Path(tmp)
        def write_member(name, stream):
            target = child(stage, name)
            target.parent.mkdir(parents=True, exist_ok=True)
            with stream:
                copy_stream(stream, target)
        if archive.name.endswith(".tar.gz"):
            with tarfile.open(archive, "r|gz") as package:
                for member in package:
                    if member.name in names and member.isfile():
                        write_member(member.name, package.extractfile(member))
        elif archive.suffix == ".zip":
            with zipfile.ZipFile(archive) as package:
                for name in names:
                    write_member(name, package.open(name))
        elif archive.suffix == ".gz" and len(names) == 1:
            write_member(names[0], gzip.open(archive, "rb"))
        else:
            raise ValueError(f"unknown archive {archive}")
        for name in names:
            if not child(stage, name).is_file():
                raise ValueError(f"missing member {name} in {archive}")
        for name in names:
            destination = child(cache, name)
            destination.parent.mkdir(parents=True, exist_ok=True)
            child(stage, name).replace(destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, default=HERE / "corpus.tsv")
    parser.add_argument("--cache", type=Path,
                        default=Path(os.getenv("MESHFORGE_CORPUS", "~/.cache/meshforge-corpus")).expanduser())
    parser.add_argument("--list-a", action="store_true", help="only print cached model paths in the A set")
    args = parser.parse_args()
    cache = args.cache.resolve()
    cache.mkdir(parents=True, exist_ok=True)
    with args.manifest.open(newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            if args.list_a:
                if row["set"] == "A":
                    model = child(cache, row["model"].split("|")[0])
                    if not model.is_file():
                        raise ValueError(f"missing {model}; run fetch.sh first")
                    print(model)
            else:
                archive = download(row, cache)
                extract(row, archive, cache)
                print(f"{row['name']}  {row['sha256']}", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError, tarfile.TarError, zipfile.BadZipFile) as error:
        sys.exit(str(error))
