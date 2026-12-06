# MeshForge measurement corpus

Run `tools/corpus/fetch.sh` with Python 3.11+, curl and JDK 25. The default cache is
`~/.cache/meshforge-corpus`. Set `MESHFORGE_CORPUS` or pass `--cache DIR` to choose
another location. The initial fetch needs about 7 GiB of free space. Each fetch checks
the original compressed/downloaded bytes against the SHA-256 in `corpus.tsv` before
extracting the selected geometry and its buffers. A checksum mismatch exits with the
expected and observed values. The complete publisher archives stay in the cache.

`fetch.sh --list-a` prints the fourteen acceptance model paths in manifest order.
RevitHouse is welded before measurements. Triangle counts for glTF include scene
instances. The full Dragon PLY declares 7,219,045 faces. The Stanford catalogue
lists 7,218,906. The full Lucy PLY declares 28,055,742 faces. The Thai Statue entry is
Stanford's public 10M-triangle decimation of the 38.8M-triangle XYZ RGB reconstruction.
Its PLY header declares exactly 10,000,000 faces. [Stanford repository](https://graphics.stanford.edu/data/3Dscanrep/)

## Credits and use

| Cached asset | Source and terms |
|---|---|
| baseline/RevitHouse.obj | Existing MeshForge fixture. No asset-specific license supplied in fixtures/baseline. |
| baseline/beast.obj | Existing MeshForge fixture. No asset-specific license supplied. |
| baseline/cow.obj | Existing MeshForge fixture. No asset-specific license supplied. |
| baseline/lucy.obj | Existing reduced MeshForge fixture. No separate license supplied with the reduction. |
| baseline/nefertiti.obj | Existing MeshForge fixture. No asset-specific license supplied. |
| baseline/stanford-bunny.obj | Existing MeshForge fixture. The original Bunny is credited to the Stanford Computer Graphics Laboratory. |
| baseline/suzanne.obj | Existing MeshForge fixture. No asset-specific license supplied. |
| baseline/teapot.obj | Existing MeshForge fixture. No asset-specific license supplied. |
| baseline/xyzrgb_dragon.obj | Existing reduced MeshForge fixture. The source scan is credited to XYZ RGB. |
| dragon.ply.gz, thai-public.ply.gz | XYZ RGB, distributed by Stanford. Research use, credit the source. Commercial use, including rendered images, requires permission under the repository terms. [Terms](https://graphics.stanford.edu/data/3Dscanrep/) |
| lucy.tar.gz | Lucy scan, Stanford University. The same research and attribution terms apply. [Credits and terms](https://graphics.stanford.edu/data/3Dscanrep/) |
| intel-sponza.zip | Intel Sample Library (2022), Frank Meinl and Anton Kaplanyan. The archive includes CC BY 4.0 and a use notice specifying personal and educational use with limited commercial use for marketing and print. The script extracts the full notice to `main_sponza/credits_license.txt`. [Publisher](https://www.intel.com/content/www/us/en/developer/topic-technology/graphics-processing-research/samples.html) |
| bistro.zip | Amazon Lumberyard Bistro v5.2, CC BY 4.0. NVIDIA distributes the package. The manifest count covers the exterior FBX. The original archive includes the interior, textures and license. [Publisher](https://developer.nvidia.com/orca/amazon-lumberyard-bistro) |
| ToyCar.glb | Guido Odendahl (car) and Eric Chadwick (extensions and scene). CC0 1.0. Three materials and eight textures. [Model credits](https://github.com/KhronosGroup/glTF-Sample-Assets/tree/e124e8d8d7330a5372bc2b4d00d39a4a9d7997ea/Models/ToyCar) |
| ABeautifulGame.glb | MaterialX Project, ASWF, and Ed Mackey. CC BY 4.0. Fifteen materials and 38 textures. [Model credits](https://github.com/KhronosGroup/glTF-Sample-Assets/tree/e124e8d8d7330a5372bc2b4d00d39a4a9d7997ea/Models/ABeautifulGame) |
| sphere-1m.ply | Produced by MeshForge's generator, Apache 2.0. |

## Generated meshes

```sh
java tools/corpus/Synth.java sphere 1000000 sphere.ply
java tools/corpus/Synth.java heightfield 100000000 terrain.ply
```

The target selects grid resolution. The PLY header gives the exact vertex and triangle
counts. Both generators stream positions, analytic normals, UVs and indices. The
sphere has duplicate positions at its UV seam. The heightfield omits patches on a
regular grid. Source and generated assets belong outside the checkout.
