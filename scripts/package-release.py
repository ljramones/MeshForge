"""Package the Maven outputs built by release-bundle.sh with stable ZIP metadata."""
from datetime import datetime
from hashlib import md5, sha1, sha256
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

root = ET.parse("pom.xml").getroot()
version = root.findtext("{*}version")
timestamp = datetime.fromisoformat(root.findtext("{*}properties/{*}project.build.outputTimestamp").replace("Z", "+00:00"))
prefix = f"meshforge-{version}"
entries = {}


def repository_file(name, data):
    for suffix, content in [("", data), (".md5", md5(data).hexdigest().encode()),
                            (".sha1", sha1(data).hexdigest().encode())]:
        entries["repository/org/dynamisengine/" + name + suffix] = content


installer = """#!/bin/sh
set -eu
cd "$(dirname "$0")"
install_artifact() {
    base=$1
    extension=$2
    shift 2
    if [ "$extension" = jar ]; then
        set -- "-Dsources=$base-sources.jar" "-Djavadoc=$base-javadoc.jar" "$@"
    fi
    mvn -N -B -ntp org.apache.maven.plugins:maven-install-plugin:3.2.0:install-file \\
        "-Dfile=$base.$extension" "-DpomFile=$base.pom" "$@"
}
"""
modules = [Path(".")] + [Path(m.text) for m in root.findall("{*}modules/{*}module") if m.text != "meshforge-demo"]
for module in modules:
    pom = module / "pom.xml"
    model = ET.parse(pom).getroot()
    artifact = model.findtext("{*}artifactId")
    packaging = model.findtext("{*}packaging", "jar")
    module_version = model.findtext("{*}version") or model.findtext("{*}parent/{*}version")
    if module_version != version or packaging not in ("pom", "jar"):
        raise ValueError(f"Unexpected release coordinates in {pom}")
    stem = f"{artifact}-{version}"
    base = f"{artifact}/{version}/{stem}"
    repository_file(base + ".pom", pom.read_bytes())
    if packaging == "jar":
        for suffix in [".jar", "-sources.jar", "-javadoc.jar"]:
            repository_file(base + suffix, (module / "target" / (stem + suffix)).read_bytes())
    metadata = f"""<?xml version="1.0" encoding="UTF-8"?>
<metadata>
  <groupId>org.dynamisengine</groupId><artifactId>{artifact}</artifactId>
  <versioning><latest>{version}</latest><release>{version}</release>
    <versions><version>{version}</version></versions>
    <lastUpdated>{timestamp:%Y%m%d%H%M%S}</lastUpdated>
  </versioning>
</metadata>
"""
    repository_file(artifact + "/maven-metadata.xml", metadata.encode())
    installer += f'install_artifact "repository/org/dynamisengine/{base}" "{packaging}" "$@"\n'

entries["install.sh"] = installer.encode()
entries["README.md"] = f"""# MeshForge {version} Maven bundle

From the extracted directory, run `sh install.sh` to install the parent POM and libraries.
For an alternate Maven repository, use `sh install.sh -Dmaven.repo.local=/path/to/repository`.
[Release notes](https://github.com/ljramones/MeshForge/releases/tag/v{version})
""".encode()
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
with TemporaryDirectory(dir=out) as staging:
    archive = Path(staging) / (prefix + "-maven.zip")
    with ZipFile(archive, "w") as bundle:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(prefix + "/" + name, timestamp.timetuple()[:6])
            entry.create_system = 3
            mode = 0o100755 if name == "install.sh" else 0o100644
            entry.external_attr = mode << 16
            bundle.writestr(entry, data, compress_type=ZIP_DEFLATED, compresslevel=9)
    checksum = Path(staging) / "SHA256SUMS"
    checksum.write_text(f"{sha256(archive.read_bytes()).hexdigest()}  {archive.name}\n", encoding="ascii")
    archive.replace(out / archive.name)
    checksum.replace(out / checksum.name)
    print((out / checksum.name).read_text(), end="")
