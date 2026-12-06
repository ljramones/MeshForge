import gzip
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent

class CorpusTest(unittest.TestCase):
    def test_checks_download_before_publishing_and_verifies_cached_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / "source.gz"
            source.write_bytes(gzip.compress(b"fixture", mtime=0))
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            manifest = root / "corpus.tsv"
            fields = "name\turl\tsha256\tlicense\ttriangles\tsource\tset\tmodel\n"
            def fetch(checksum):
                row = f"example.ply.gz\t{source.as_uri()}\t{checksum}\tCC0\t1\ttest\tA\texample.ply\n"
                manifest.write_text(fields + row)
                return subprocess.run([HERE / "fetch.sh", "--manifest", manifest, "--cache", root / "cache"],
                                      capture_output=True, text=True)
            self.assertNotEqual(fetch("0" * 64).returncode, 0)
            self.assertFalse((root / "cache/example.ply").exists())
            self.assertEqual(fetch(digest).returncode, 0)
            self.assertEqual((root / "cache/example.ply").read_bytes(), b"fixture")
            (root / "cache/example.ply.gz").write_bytes(b"wrong bytes")
            self.assertNotEqual(fetch(digest).returncode, 0)

    def test_synthetic_geometry_is_repeatable_and_has_the_requested_features(self):
        import struct
        with tempfile.TemporaryDirectory() as tmp:
            for kind in ("sphere", "heightfield"):
                path = Path(tmp) / f"{kind}.ply"
                cmd = ["java", HERE / "Synth.java", kind, "4096", path]
                subprocess.run(cmd, check=True)
                data = path.read_bytes()
                subprocess.run(cmd, check=True)
                self.assertEqual(data, path.read_bytes())
                header, body = data.split(b"end_header\n", 1)
                props = header.decode().splitlines()
                vertices = int(next(x.split()[-1] for x in props if x.startswith("element vertex ")))
                faces = int(next(x.split()[-1] for x in props if x.startswith("element face ")))
                self.assertGreater(faces, 0)
                self.assertIn("property float u", props)
                self.assertIn("property float v", props)
                stride = 8 * 4
                self.assertEqual(len(body), stride * vertices + 13 * faces)
                records = list(struct.iter_unpack("<8f", body[:stride * vertices]))
                if kind == "sphere":
                    self.assertTrue(any(records[i][:3] == records[j][:3] and abs(records[i][6] - records[j][6]) == 1
                                        for i in range(vertices) for j in range(i+1, min(vertices, i+150))))
                else:
                    side = int(vertices**0.5)
                    self.assertLess(faces, 2 * (side - 1)**2)
                for n, a, b, c in struct.iter_unpack("<B3i", body[stride * vertices:]):
                    self.assertEqual(n, 3)
                    self.assertLess(max(a,b,c), vertices)
                    self.assertGreaterEqual(min(a,b,c), 0)
                    self.assertEqual(len({a,b,c}), 3)

if __name__ == "__main__":
    unittest.main()
