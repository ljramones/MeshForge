"""Check the reference's accounting, including meshes that terminate at different depths."""
import csv
import math
from collections import defaultdict
from pathlib import Path
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent


def rows(text):
    return list(csv.DictReader(text.splitlines(), delimiter="\t"))


def histogram(value):
    return {int(size): int(count) for size, count in (entry.split(":") for entry in value.split(","))}


def grid(width):
    lines = [f"v {x} {y} 0" for y in range(width + 1) for x in range(width + 1)]
    for y in range(width):
        for x in range(width):
            a = y * (width + 1) + x + 1
            b = a + width + 1
            lines.extend([f"f {a} {a+1} {b}", f"f {a+1} {b+1} {b}"])
    return lines


class ReferenceTest(unittest.TestCase):
    def check_levels(self, part, levels):
        sizes = histogram(part["group_size:frequency"])
        self.assertEqual(sum(sizes.values()), int(part["groups"]))
        self.assertEqual(sum(size * count for size, count in sizes.items()), int(part["clusters"]))
        self.assertEqual(int(levels[0]["cut_clusters"]), int(part["clusters"]))
        self.assertEqual(int(levels[0]["cut_triangles"]), int(part["triangles"]))
        carried_triangles = carried_clusters = 0
        previous = None
        for depth, row in enumerate(levels):
            self.assertEqual(int(row["level"]), depth)
            cut = int(row["cut_triangles"])
            error = float(row["max_error_absolute"])
            self.assertTrue(math.isfinite(error) and error >= 0)
            sizes = histogram(row["group_size:frequency"])
            self.assertEqual(sum(n * k for k, n in sizes.items()), int(row["new_clusters"]))
            self.assertEqual(cut, carried_triangles + int(row["new_triangles"]))
            self.assertEqual(int(row["cut_clusters"]), carried_clusters + int(row["new_clusters"]))
            self.assertEqual(int(row["violations"]), 0)
            if previous is not None:
                self.assertGreater(int(row["links_checked"]), 0)
                self.assertEqual(row["monotonic"], "yes")
                self.assertAlmostEqual(float(row["reduction_pct"]), 100 * (previous - cut) / previous, places=5)
            else:
                self.assertEqual((row["monotonic"], row["reduction_pct"]), ("n/a", "n/a"))
                self.assertEqual(error, 0.0)
            carried_triangles += int(row["terminal_triangles"])
            carried_clusters += int(row["terminal_clusters"])
            previous = cut
        self.assertEqual(carried_triangles, previous)
        self.assertEqual(carried_clusters, int(levels[-1]["cut_clusters"]))

    def test_acceptance_tables(self):
        manifest = rows((HERE.parents[1] / "corpus/corpus.tsv").read_text())
        assets = [Path(r["model"].split("|")[0]).name for r in manifest if r["set"] == "A"]
        partitions = rows((HERE / "results/p10-partition.tsv").read_text())
        levels = defaultdict(list)
        for row in rows((HERE / "results/p10-clod.tsv").read_text()):
            levels[row["asset"]].append(row)
        self.assertEqual([r["asset"] for r in partitions], assets)
        self.assertEqual(list(levels), assets)
        for part in partitions:
            with self.subTest(asset=part["asset"]):
                self.check_levels(part, levels[part["asset"]])

    def test_terminal_draw_contributes_to_every_cut(self):
        with tempfile.TemporaryDirectory() as tmp:
            asset = Path(tmp) / "terminal.obj"
            points = grid(36)
            points += ["usemtl separate", "v 100 1 0", "v 101 1 0", "v 101 2 0", "f -3 -2 -1"]
            asset.write_text("usemtl grid\n" + "\n".join(points) + "\n")
            partitions = rows(subprocess.check_output([HERE / "run.sh", "partition", asset], text=True))
            levels = rows(subprocess.check_output([HERE / "run.sh", "clod", asset], text=True))
        self.assertEqual(len(partitions), 1)
        self.check_levels(partitions[0], levels)
        self.assertEqual(int(levels[0]["cut_triangles"]), 36 * 36 * 2 + 1)
        self.assertGreater(len(levels), 2)
        self.assertGreaterEqual(int(levels[0]["terminal_triangles"]), 1)


if __name__ == "__main__":
    unittest.main()
