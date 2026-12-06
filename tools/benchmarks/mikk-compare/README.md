# MikkTSpace comparison

Run from the MeshForge root with JDK 25, Maven and a C compiler. The script
compiles the unmodified upstream reference locally. It uses the loader's compile
classpath from the reactor.

```sh
tools/benchmarks/mikk-compare/run.sh fixtures/khronos/NormalTangentMirrorTest/NormalTangentMirrorTest.glb
tools/benchmarks/mikk-compare/run.sh fixtures/holodeck/holodeck.obj fixtures/sponza/sponza.obj
python3 tools/benchmarks/meshopt-compare/determinism.py -- tools/benchmarks/mikk-compare/run.sh --crc fixtures/baseline/beast.obj
```

Run `tools/benchmarks/mikk-compare/run.sh --time-grid` under the shared benchmark
lock to time C on the exact 256 × 256 rich grid from `MeshOpsBenchmark`. Each of
two fresh processes runs five 500 ms warmups and ten 800 ms measurements. The
reported ms/op is the mean of the ten iteration means. Average the two process
results for comparison with JMH. The reference writes frames to memory inside
the timed call. The runner reads the mesh, writes the result file and compares
every corner with Java outside that interval.

Pass the paths from `tools/corpus/fetch.sh --list-a` to compare all fourteen
acceptance meshes. Both implementations receive the same positions, normals, UVs
and triangle order. RevitHouse uses the corpus epsilon weld. For assets missing
normals the tool generates smooth normals. For assets missing UVs it supplies the
same planar projection to both implementations and labels those rows `projected`.

The comparison reads an independent frame from C for every original corner. It
checks the maximum component error against 1e-4, and verifies that C and Java
partition each original vertex into the same sets of corners. It then runs the
realtime repair stage, counts changed corners, checks the normal-plane tolerance,
and compares the four float components of every passing frame bit for bit. On
MirrorTest it also compares regenerated and authored direction (one degree) and
handedness together.

The vendored reference comes from upstream commit
`3e895b49d05ea07e4c2133156cfa94369e19e409`. The runner disables floating-point
contraction to match Java's per-operation rounding and converts the upstream
bitangent sign into MeshForge's decreasing-V convention. [MikkTSpace](https://github.com/mmikk/MikkTSpace/tree/3e895b49d05ea07e4c2133156cfa94369e19e409)
