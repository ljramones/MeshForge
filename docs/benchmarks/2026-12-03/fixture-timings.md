# CPU fixture timing programs

Collected December 3, 2026 on the M4 Max. Each program ran in a separate JDK 25 JVM with preview enabled, the Vector API and a 3 GiB maximum heap. They ran sequentially on a scratch copy of the baseline fixtures and sidecars. Each used its default parameters and fixture selection, except that `PrepQueueTransferTtfuFixtureTiming` ran with `--mode=all`.

The tables and text below are the measured output. The transfer in the CPU loader/upload simulations is a host copy or queue simulation.

## BaselineFixtureTiming

```text
Mode A: Cold create (Load -> Create)
| Fixture | Load ms | Create Friendly | Create Runtime | Create Planned | Friendly /1M tris | Runtime /1M tris | Planned /1M tris | Vertices | Triangles |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `beast.obj` | 3.233 | 0.854 | 0.679 | 0.693 | 13.209 | 10.506 | 10.727 | 32311 | 64618 |
| `cow.obj` | 0.294 | 0.094 | 0.070 | 0.074 | 16.252 | 12.048 | 12.684 | 2903 | 5804 |
| `lucy.obj` | 6.217 | 1.628 | 1.242 | 1.241 | 16.282 | 12.425 | 12.418 | 49987 | 99970 |
| `nefertiti.obj` | 5.265 | 1.181 | 1.010 | 1.005 | 11.817 | 10.110 | 10.052 | 49971 | 99938 |
| `RevitHouse.obj` | 71.215 | 14.809 | 10.216 | 10.179 | 35.933 | 24.788 | 24.698 | 1242180 | 412119 |
| `stanford-bunny.obj` | 3.241 | 0.902 | 0.780 | 0.779 | 12.986 | 11.225 | 11.212 | 35947 | 69451 |
| `suzanne.obj` | 0.067 | 0.016 | 0.014 | 0.013 | 16.667 | 14.153 | 13.559 | 507 | 968 |
| `teapot.obj` | 0.316 | 0.080 | 0.069 | 0.069 | 12.736 | 10.903 | 10.973 | 3644 | 6320 |
| `xyzrgb_dragon.obj` | 14.614 | 3.675 | 3.432 | 2.896 | 14.705 | 13.736 | 11.591 | 125066 | 249882 |

Mode B: Repeated create (Load once, repeated create)
(repeat=16 per timed sample)
| Fixture | Create Friendly | Create Runtime | Create Planned | Friendly /1M tris | Runtime /1M tris | Planned /1M tris | Vertices | Triangles |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `beast.obj` | 1.744 | 0.870 | 0.790 | 26.990 | 13.464 | 12.225 | 32311 | 64618 |
| `cow.obj` | 0.159 | 0.073 | 0.071 | 27.419 | 12.640 | 12.179 | 2903 | 5804 |
| `lucy.obj` | 4.108 | 2.441 | 2.358 | 41.097 | 24.416 | 23.588 | 49987 | 99970 |
| `nefertiti.obj` | 2.033 | 1.281 | 1.202 | 20.347 | 12.815 | 12.024 | 49971 | 99938 |
| `RevitHouse.obj` | 36.392 | 17.394 | 17.345 | 88.306 | 42.205 | 42.086 | 1242180 | 412119 |
| `stanford-bunny.obj` | 1.538 | 0.891 | 0.841 | 22.140 | 12.827 | 12.113 | 35947 | 69451 |
| `suzanne.obj` | 0.031 | 0.014 | 0.011 | 32.194 | 13.968 | 11.816 | 507 | 968 |
| `teapot.obj` | 0.132 | 0.083 | 0.081 | 20.817 | 13.059 | 12.816 | 3644 | 6320 |
| `xyzrgb_dragon.obj` | 8.669 | 4.724 | 4.451 | 34.694 | 18.904 | 17.811 | 125066 | 249882 |
```

## CachePrebuildFixtureTiming

```text
| Fixture | Prebuild ms | Cache-hit Load ms | Prebuild Status |
|---|---:|---:|---|
| `beast.obj` | 0.341 | 0.305 | REUSED |
| `cow.obj` | 0.091 | 0.086 | REUSED |
| `lucy.obj` | 0.250 | 0.253 | REUSED |
| `nefertiti.obj` | 0.330 | 0.335 | REUSED |
| `RevitHouse.obj` | 6.386 | 6.563 | REUSED |
| `stanford-bunny.obj` | 0.158 | 0.156 | REUSED |
| `suzanne.obj` | 0.046 | 0.046 | REUSED |
| `teapot.obj` | 0.063 | 0.049 | REUSED |
| `xyzrgb_dragon.obj` | 0.703 | 0.703 | REUSED |
```

## CacheVsObjFixtureTiming

```text
| Fixture | OBJ->prep->pack->bridge ms | Cache load->bridge ms | Speedup | Triangles |
|---|---:|---:|---:|---:|
| `beast.obj` | 4.160 | 0.615 | 6.77x | 64618 |
| `cow.obj` | 0.399 | 0.095 | 4.22x | 5804 |
| `lucy.obj` | 8.221 | 0.513 | 16.02x | 99970 |
| `nefertiti.obj` | 7.552 | 0.549 | 13.76x | 99938 |
| `RevitHouse.obj` | 84.859 | 4.493 | 18.89x | 412119 |
| `stanford-bunny.obj` | 4.241 | 0.251 | 16.88x | 69451 |
| `suzanne.obj` | 0.127 | 0.057 | 2.21x | 968 |
| `teapot.obj` | 0.460 | 0.068 | 6.74x | 6320 |
| `xyzrgb_dragon.obj` | 19.556 | 0.935 | 20.92x | 249882 |
```

## D3RealtimePlanFixtureTiming

```text
D3 Realtime Plan Timing
| Fixture | Runtime (cold) | Planned incl-build (cold) | Planned reuse (cold) | Runtime (repeat) | Planned incl-build (repeat) | Planned reuse (repeat) | Triangles |
|---|---:|---:|---:|---:|---:|---:|---:|
| `beast.obj` | 0.744 | 0.728 | 0.693 | 0.690 | 0.740 | 0.674 | 64618 |
| `cow.obj` | 0.068 | 0.071 | 0.062 | 0.062 | 0.068 | 0.060 | 5804 |
| `lucy.obj` | 1.166 | 1.144 | 1.135 | 1.154 | 1.197 | 1.143 | 99970 |
| `nefertiti.obj` | 0.979 | 0.972 | 0.973 | 0.967 | 0.993 | 0.958 | 99938 |
| `RevitHouse.obj` | 10.737 | 10.907 | 10.646 | 10.603 | 10.813 | 10.547 | 412119 |
| `stanford-bunny.obj` | 0.778 | 0.796 | 0.796 | 0.777 | 0.797 | 0.758 | 69451 |
| `suzanne.obj` | 0.012 | 0.012 | 0.010 | 0.011 | 0.012 | 0.010 | 968 |
| `teapot.obj` | 0.070 | 0.072 | 0.067 | 0.067 | 0.068 | 0.066 | 6320 |
| `xyzrgb_dragon.obj` | 3.092 | 2.927 | 3.259 | 3.012 | 3.051 | 3.034 | 249882 |
```

## GpuBridgeFixtureTiming

```text
| Fixture | Plan Build ms | Planned Pack ms | Upload Plan ms | End-to-End ms | Triangles |
|---|---:|---:|---:|---:|---:|
| `beast.obj` | 0.010 | 0.257 | 0.006 | 0.272 | 64618 |
| `cow.obj` | 0.009 | 0.025 | 0.006 | 0.039 | 5804 |
| `lucy.obj` | 0.009 | 0.612 | 0.006 | 0.628 | 99970 |
| `nefertiti.obj` | 0.008 | 0.402 | 0.005 | 0.414 | 99938 |
| `RevitHouse.obj` | 0.017 | 4.131 | 0.013 | 4.164 | 412119 |
| `stanford-bunny.obj` | 0.004 | 0.246 | 0.002 | 0.255 | 69451 |
| `suzanne.obj` | 0.004 | 0.006 | 0.002 | 0.013 | 968 |
| `teapot.obj` | 0.003 | 0.027 | 0.002 | 0.031 | 6320 |
| `xyzrgb_dragon.obj` | 0.009 | 1.120 | 0.006 | 1.136 | 249882 |
```

## LoaderBridgeFixtureTiming

```text
| Fixture | Cache-hit Load ms | Upload Plan ms | Loader->Bridge ms | Triangles |
|---|---:|---:|---:|---:|
| `beast.obj` | 0.334 | 0.001 | 0.335 | 64618 |
| `cow.obj` | 0.111 | 0.003 | 0.113 | 5804 |
| `lucy.obj` | 0.409 | 0.001 | 0.410 | 99970 |
| `nefertiti.obj` | 0.253 | 0.001 | 0.253 | 99938 |
| `RevitHouse.obj` | 6.426 | 0.002 | 6.428 | 412119 |
| `stanford-bunny.obj` | 0.250 | 0.001 | 0.250 | 69451 |
| `suzanne.obj` | 0.073 | 0.001 | 0.074 | 968 |
| `teapot.obj` | 0.070 | 0.001 | 0.070 | 6320 |
| `xyzrgb_dragon.obj` | 1.064 | 0.001 | 1.064 | 249882 |
```

## LoaderBridgeUploadFixtureTiming

```text
| Fixture | Cache-hit Load ms | Bridge ms | Sim Upload ms | Total ms | Triangles |
|---|---:|---:|---:|---:|---:|
| `beast.obj` | 0.353 | 0.001 | 0.078 | 0.432 | 64618 |
| `cow.obj` | 0.102 | 0.001 | 0.015 | 0.117 | 5804 |
| `lucy.obj` | 0.388 | 0.001 | 0.078 | 0.510 | 99970 |
| `nefertiti.obj` | 0.274 | 0.001 | 0.043 | 0.318 | 99938 |
| `RevitHouse.obj` | 6.673 | 0.002 | 2.382 | 9.058 | 412119 |
| `stanford-bunny.obj` | 0.250 | 0.001 | 0.082 | 0.333 | 69451 |
| `suzanne.obj` | 0.074 | 0.001 | 0.004 | 0.078 | 968 |
| `teapot.obj` | 0.074 | 0.001 | 0.009 | 0.089 | 6320 |
| `xyzrgb_dragon.obj` | 1.138 | 0.001 | 0.369 | 1.508 | 249882 |
```

## MeshletFrustumCullingFixtureTiming

```text
meshlet frustum culling (cpu, prebaked meshlet bounds)
warmup=2 runs=9 maxVerts=64 maxTris=64 windowRatio=0.50 scenario=centered-axis-aligned-window usesPrebakedBounds=true

| Fixture | Total Meshlets | Visible Meshlets | Total Triangles | Visible Triangles | Triangle Reduction | Culling Median ms | Culling p95 ms |
|---|---:|---:|---:|---:|---:|---:|---:|
| `RevitHouse.obj` | 19718 | 10875 | 414060 | 228357 | 44.85% | 0.210 | 0.990 |
| `xyzrgb_dragon.obj` | 5762 | 2842 | 249882 | 125211 | 49.89% | 0.072 | 0.089 |
```

## MeshletMgiLoadVsRuntimeTiming

```text
meshlet metadata: runtime generation vs prebaked MGI load
warmup=2 runs=9 maxVerts=64 maxTris=64

| Fixture | Mode | Meshlets | Time ms (median) | Time ms (p95) | Whole Visible Tris | Meshlet Visible Tris | Triangle Reduction |
|---|---|---:|---:|---:|---:|---:|---:|
| `RevitHouse.obj` | `runtime-generate` | 19718 | 21.069 | 22.987 | 414060 | 228357 | 44.85% |
| `RevitHouse.obj` | `mgi-prebaked-load` | 19718 | 8.190 | 10.427 | 414060 | 228357 | 44.85% |
| `xyzrgb_dragon.obj` | `runtime-generate` | 5762 | 18.141 | 18.570 | 249882 | 125211 | 49.89% |
| `xyzrgb_dragon.obj` | `mgi-prebaked-load` | 5762 | 2.186 | 3.756 | 249882 | 125211 | 49.89% |
```

## MeshletPrototypeFixtureTiming

```text
meshlet prototype timing + culling granularity
warmup=2 runs=9 maxVerts=64 maxTris=64

| Fixture | Triangles | Meshlets | Gen ms (median) | Gen ms (p95) | Whole Visible Tris | Meshlet Visible Tris | Triangle Reduction | Meshlet Coverage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `RevitHouse.obj` | 412119 | 19625 | 20.777 | 21.942 | 412119 | 226479 | 45.05% | 54.96% |
| `xyzrgb_dragon.obj` | 249882 | 5762 | 18.215 | 18.517 | 249882 | 125211 | 49.89% | 49.32% |
```

## PackBreakdownFixtureTiming

```text
Pack breakdown (fast loader, realtime pack spec, median + p95 over 7 timed runs after 3 warmup runs)

beast.obj:           total:       837 us (p95     3.444 ms) | vertex:       680 us | pos:     843 us | nrm:     632 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     154 us
cow.obj:             total:        86 us (p95       105 us) | vertex:        62 us | pos:     120 us | nrm:      39 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:      20 us
lucy.obj:            total:       831 us (p95     1.129 ms) | vertex:       598 us | pos:   1.103 ms | nrm:     977 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     229 us
nefertiti.obj:       total:       623 us (p95       642 us) | vertex:       389 us | pos:     937 us | nrm:     978 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     228 us
RevitHouse.obj:      total:     7.781 ms (p95     8.354 ms) | vertex:     6.800 ms | pos: 132.040 ms | nrm:  16.805 ms | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     977 us
stanford-bunny.obj:  total:       348 us (p95       363 us) | vertex:       182 us | pos:     498 us | nrm:     499 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     161 us
suzanne.obj:         total:        15 us (p95        26 us) | vertex:         4 us | pos:      21 us | nrm:      20 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:       6 us
teapot.obj:          total:        36 us (p95        39 us) | vertex:        19 us | pos:      38 us | nrm:      38 us | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:      13 us
xyzrgb_dragon.obj:   total:     1.522 ms (p95     1.617 ms) | vertex:       842 us | pos:   1.565 ms | nrm:   2.036 ms | tan:       0 us | uv:       0 us | col:       0 us | skin:       0 us | index:     660 us

```

## PayloadCopyFloorFixtureTiming

```text
payload copy floor timing (trusted-preprocessed payload, median + p95)
warmup=2 runs=15

| Fixture | Vertex Bytes | Index Bytes | Total Bytes | Vertex Copy ms | Index Copy ms | Total Copy+Setup ms | Total p95 ms | Effective GB/s | Vertex GB/s | Index GB/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `RevitHouse.obj` | 19874880 | 4945428 | 24820308 | 0.342 | 0.086 | 0.428 | 0.445 | 57.974 | 58.092 | 57.283 |
```

## PhaseSplitFixtureTiming

```text
Phase-split timing (fast, realtime pack spec, full phases, parse-unprofiled, median + p95 over 7 timed runs after 3 warmup runs)

beast.obj:           parse:     3.678 ms (p95    10.802 ms) | pipeline:       539 us (p95       674 us) | pack:       650 us (p95     3.182 ms) | total:     6.892 ms (p95    11.944 ms)
  verts=32311 tris=64618 parse/1M verts=113831.203 us
cow.obj:             parse:       330 us (p95       343 us) | pipeline:        66 us (p95        74 us) | pack:        95 us (p95       134 us) | total:       498 us (p95       524 us)
  verts=2903 tris=5804 parse/1M verts=113675.508 us
lucy.obj:            parse:     6.197 ms (p95     7.068 ms) | pipeline:       760 us (p95     1.788 ms) | pack:       882 us (p95     1.053 ms) | total:     8.002 ms (p95     8.874 ms)
  verts=49987 tris=99970 parse/1M verts=123972.233 us
nefertiti.obj:       parse:     5.458 ms (p95     6.034 ms) | pipeline:       699 us (p95       714 us) | pack:       546 us (p95       718 us) | total:     6.632 ms (p95     7.365 ms)
  verts=49971 tris=99938 parse/1M verts=109223.350 us
RevitHouse.obj:      parse:    71.410 ms (p95    76.241 ms) | pipeline:     7.504 ms (p95     8.245 ms) | pack:     6.831 ms (p95     9.490 ms) | total:    85.175 ms (p95    93.978 ms)
  verts=1242180 tris=414060 parse/1M verts=57487.643 us
stanford-bunny.obj:  parse:     3.311 ms (p95     3.409 ms) | pipeline:       541 us (p95       554 us) | pack:       316 us (p95       422 us) | total:     4.183 ms (p95     4.380 ms)
  verts=35947 tris=69451 parse/1M verts=92107.825 us
suzanne.obj:         parse:        85 us (p95       158 us) | pipeline:        16 us (p95        45 us) | pack:        19 us (p95        40 us) | total:       121 us (p95       244 us)
  verts=507 tris=968 parse/1M verts=167652.860 us
teapot.obj:          parse:       329 us (p95       341 us) | pipeline:        57 us (p95        73 us) | pack:        33 us (p95        35 us) | total:       423 us (p95       441 us)
  verts=3644 tris=6320 parse/1M verts=90285.401 us
xyzrgb_dragon.obj:   parse:    15.245 ms (p95    17.242 ms) | pipeline:     1.963 ms (p95     2.365 ms) | pack:     1.818 ms (p95     2.125 ms) | total:    19.205 ms (p95    21.499 ms)
  verts=125066 tris=249882 parse/1M verts=121895.639 us

```

## PrepQueueTransferTtfuFixtureTiming

```text
prep+queue+transfer timing (median + p95)
warmup=2 runs=9 maxInflight=2 mode=all

| Fixture | Mode | Trusted Fast Used | Load/Clone ms | Pipeline ms | Pipeline Attr ms | Topology Validate ms | Topology Degenerates ms | Topology Bounds ms | Pipeline Topology ms | Plan ms | Pack ms | Pack Vertex ms | Pack Index ms | Pack Submesh ms | Bridge ms | Queue ms | Transfer ms | Total TTFU ms | Triangles | Upload Bytes |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `beast.obj` | full | no | 3.604 | 0.494 | 0.279 | 0.046 | 0.114 | 0.060 | 0.221 | 0.015 | 0.313 | 0.188 | 0.116 | 0.001 | 0.007 | 0.002 | 0.131 | 4.543 | 64618 | 904684 |
| `beast.obj` | mgi-full | no | 0.637 | 0.497 | 0.278 | 0.037 | 0.114 | 0.060 | 0.216 | 0.012 | 0.284 | 0.157 | 0.117 | 0.001 | 0.006 | 0.001 | 0.128 | 1.627 | 64618 | 904684 |
| `beast.obj` | mgi-trusted-fast | yes | 0.453 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.009 | 0.180 | 0.078 | 0.098 | 0.001 | 0.005 | 0.001 | 0.074 | 0.707 | 64618 | 904684 |
| `beast.obj` | runtime-only | no | 0.134 | 0.458 | 0.249 | 0.037 | 0.114 | 0.059 | 0.209 | 0.009 | 0.190 | 0.082 | 0.096 | 0.001 | 0.004 | 0.001 | 0.062 | 0.893 | 64618 | 904684 |
| `cow.obj` | full | no | 0.304 | 0.053 | 0.031 | 0.004 | 0.011 | 0.006 | 0.020 | 0.006 | 0.022 | 0.008 | 0.010 | 0.001 | 0.004 | 0.001 | 0.036 | 0.429 | 5804 | 81272 |
| `cow.obj` | mgi-full | no | 0.101 | 0.055 | 0.032 | 0.004 | 0.010 | 0.006 | 0.020 | 0.007 | 0.027 | 0.010 | 0.011 | 0.001 | 0.005 | 0.001 | 0.039 | 0.238 | 5804 | 81272 |
| `cow.obj` | mgi-trusted-fast | yes | 0.143 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.006 | 0.021 | 0.009 | 0.009 | 0.001 | 0.003 | 0.001 | 0.037 | 0.211 | 5804 | 81272 |
| `cow.obj` | runtime-only | no | 0.030 | 0.053 | 0.032 | 0.004 | 0.011 | 0.005 | 0.020 | 0.005 | 0.025 | 0.010 | 0.012 | 0.001 | 0.002 | 0.001 | 0.024 | 0.141 | 5804 | 81272 |
| `lucy.obj` | full | no | 6.648 | 0.704 | 0.386 | 0.056 | 0.178 | 0.085 | 0.318 | 0.007 | 0.535 | 0.357 | 0.173 | 0.001 | 0.004 | 0.001 | 0.152 | 8.073 | 99970 | 1399612 |
| `lucy.obj` | mgi-full | no | 0.830 | 0.701 | 0.376 | 0.057 | 0.175 | 0.086 | 0.318 | 0.007 | 0.636 | 0.461 | 0.173 | 0.001 | 0.004 | 0.001 | 0.151 | 2.318 | 99970 | 1399612 |
| `lucy.obj` | mgi-trusted-fast | yes | 1.081 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.006 | 0.513 | 0.316 | 0.174 | 0.001 | 0.004 | 0.001 | 0.145 | 1.734 | 99970 | 1399612 |
| `lucy.obj` | runtime-only | no | 0.384 | 0.702 | 0.376 | 0.057 | 0.178 | 0.089 | 0.325 | 0.005 | 0.496 | 0.312 | 0.194 | 0.001 | 0.004 | 0.001 | 0.150 | 1.794 | 99970 | 1399612 |
| `nefertiti.obj` | full | no | 5.957 | 0.707 | 0.381 | 0.055 | 0.179 | 0.084 | 0.322 | 0.006 | 0.376 | 0.190 | 0.177 | 0.001 | 0.004 | 0.001 | 0.147 | 7.221 | 99938 | 1399164 |
| `nefertiti.obj` | mgi-full | no | 0.811 | 0.699 | 0.370 | 0.055 | 0.181 | 0.084 | 0.324 | 0.007 | 0.412 | 0.229 | 0.179 | 0.001 | 0.004 | 0.001 | 0.152 | 2.118 | 99938 | 1399164 |
| `nefertiti.obj` | mgi-trusted-fast | yes | 1.065 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.006 | 0.338 | 0.156 | 0.173 | 0.001 | 0.003 | 0.001 | 0.152 | 1.580 | 99938 | 1399164 |
| `nefertiti.obj` | runtime-only | no | 0.357 | 0.694 | 0.377 | 0.055 | 0.178 | 0.083 | 0.316 | 0.005 | 0.330 | 0.152 | 0.176 | 0.001 | 0.003 | 0.001 | 0.139 | 1.550 | 99938 | 1399164 |
| `RevitHouse.obj` | full | no | 77.843 | 8.295 | 3.318 | 0.274 | 2.322 | 2.073 | 4.712 | 0.017 | 5.278 | 4.572 | 0.694 | 0.005 | 0.010 | 0.004 | 2.232 | 93.767 | 412119 | 24820308 |
| `RevitHouse.obj` | mgi-full | no | 5.337 | 6.535 | 2.975 | 0.231 | 1.218 | 2.079 | 3.558 | 0.015 | 3.846 | 3.391 | 0.406 | 0.004 | 0.006 | 0.003 | 0.711 | 16.383 | 412119 | 24820308 |
| `RevitHouse.obj` | mgi-trusted-fast | yes | 8.695 | 0.003 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.017 | 3.715 | 3.297 | 0.405 | 0.004 | 0.005 | 0.003 | 0.694 | 13.145 | 412119 | 24820308 |
| `RevitHouse.obj` | runtime-only | no | 3.091 | 6.467 | 2.946 | 0.233 | 1.179 | 2.075 | 3.517 | 0.008 | 3.858 | 3.358 | 0.429 | 0.004 | 0.007 | 0.002 | 0.711 | 14.169 | 412119 | 24820308 |
| `stanford-bunny.obj` | full | no | 3.492 | 0.543 | 0.307 | 0.038 | 0.131 | 0.061 | 0.231 | 0.004 | 0.243 | 0.140 | 0.101 | 0.001 | 0.003 | 0.001 | 0.081 | 4.415 | 69451 | 991858 |
| `stanford-bunny.obj` | mgi-full | no | 0.330 | 0.528 | 0.301 | 0.038 | 0.129 | 0.060 | 0.228 | 0.004 | 0.251 | 0.133 | 0.103 | 0.001 | 0.003 | 0.001 | 0.078 | 1.206 | 69451 | 991858 |
| `stanford-bunny.obj` | mgi-trusted-fast | yes | 0.414 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.004 | 0.198 | 0.096 | 0.100 | 0.001 | 0.003 | 0.001 | 0.072 | 0.699 | 69451 | 991858 |
| `stanford-bunny.obj` | runtime-only | no | 0.147 | 0.528 | 0.300 | 0.039 | 0.128 | 0.060 | 0.228 | 0.002 | 0.197 | 0.095 | 0.101 | 0.001 | 0.003 | 0.001 | 0.069 | 0.968 | 69451 | 991858 |
| `suzanne.obj` | full | no | 0.087 | 0.011 | 0.006 | 0.001 | 0.002 | 0.001 | 0.004 | 0.001 | 0.007 | 0.003 | 0.002 | 0.001 | 0.002 | 0.001 | 0.019 | 0.130 | 968 | 13920 |
| `suzanne.obj` | mgi-full | no | 0.045 | 0.010 | 0.006 | 0.001 | 0.002 | 0.001 | 0.004 | 0.001 | 0.008 | 0.003 | 0.002 | 0.001 | 0.002 | 0.001 | 0.023 | 0.092 | 968 | 13920 |
| `suzanne.obj` | mgi-trusted-fast | yes | 0.048 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.001 | 0.007 | 0.003 | 0.002 | 0.001 | 0.002 | 0.001 | 0.018 | 0.079 | 968 | 13920 |
| `suzanne.obj` | runtime-only | no | 0.009 | 0.010 | 0.006 | 0.001 | 0.002 | 0.001 | 0.004 | 0.001 | 0.007 | 0.003 | 0.002 | 0.001 | 0.002 | 0.000 | 0.017 | 0.048 | 968 | 13920 |
| `teapot.obj` | full | no | 0.351 | 0.051 | 0.029 | 0.004 | 0.012 | 0.007 | 0.022 | 0.001 | 0.029 | 0.014 | 0.012 | 0.001 | 0.002 | 0.001 | 0.029 | 0.479 | 6320 | 96224 |
| `teapot.obj` | mgi-full | no | 0.081 | 0.052 | 0.030 | 0.004 | 0.012 | 0.006 | 0.022 | 0.001 | 0.021 | 0.009 | 0.010 | 0.001 | 0.002 | 0.001 | 0.014 | 0.173 | 6320 | 96224 |
| `teapot.obj` | mgi-trusted-fast | yes | 0.083 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.001 | 0.026 | 0.013 | 0.011 | 0.001 | 0.002 | 0.001 | 0.028 | 0.144 | 6320 | 96224 |
| `teapot.obj` | runtime-only | no | 0.021 | 0.051 | 0.028 | 0.004 | 0.012 | 0.006 | 0.022 | 0.001 | 0.024 | 0.010 | 0.010 | 0.001 | 0.001 | 0.000 | 0.024 | 0.120 | 6320 | 96224 |
| `xyzrgb_dragon.obj` | full | no | 15.672 | 1.811 | 0.952 | 0.139 | 0.453 | 0.210 | 0.816 | 0.004 | 1.221 | 0.780 | 0.437 | 0.003 | 0.007 | 0.003 | 0.322 | 19.389 | 249882 | 4999640 |
| `xyzrgb_dragon.obj` | mgi-full | no | 1.066 | 1.725 | 0.922 | 0.137 | 0.454 | 0.209 | 0.801 | 0.002 | 0.979 | 0.637 | 0.282 | 0.002 | 0.003 | 0.001 | 0.165 | 3.976 | 249882 | 4999640 |
| `xyzrgb_dragon.obj` | mgi-trusted-fast | yes | 1.370 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.002 | 1.041 | 0.602 | 0.458 | 0.002 | 0.004 | 0.002 | 0.362 | 2.796 | 249882 | 4999640 |
| `xyzrgb_dragon.obj` | runtime-only | no | 0.475 | 2.230 | 1.426 | 0.139 | 0.452 | 0.210 | 0.806 | 0.002 | 1.193 | 0.727 | 0.454 | 0.001 | 0.002 | 0.000 | 0.353 | 4.268 | 249882 | 4999640 |

p95 breakdown
| Fixture | Mode | Load/Clone p95 | Pipeline p95 | Pipeline Attr p95 | Topology Validate p95 | Topology Degenerates p95 | Topology Bounds p95 | Pipeline Topology p95 | Plan p95 | Pack p95 | Pack Vertex p95 | Pack Index p95 | Pack Submesh p95 | Bridge p95 | Queue p95 | Transfer p95 | Total TTFU p95 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `beast.obj` | full | 10.707 | 0.865 | 0.410 | 0.074 | 0.170 | 0.207 | 0.452 | 0.029 | 1.161 | 0.572 | 0.577 | 0.002 | 0.010 | 0.004 | 0.142 | 12.137 |
| `beast.obj` | mgi-full | 2.418 | 0.513 | 0.283 | 0.054 | 0.124 | 0.072 | 0.237 | 0.015 | 0.393 | 0.228 | 0.125 | 0.002 | 0.009 | 0.002 | 0.149 | 3.321 |
| `beast.obj` | mgi-trusted-fast | 1.893 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.013 | 0.247 | 0.142 | 0.119 | 0.001 | 0.011 | 0.002 | 0.131 | 2.256 |
| `beast.obj` | runtime-only | 0.468 | 0.474 | 0.261 | 0.039 | 0.120 | 0.064 | 0.218 | 0.022 | 0.288 | 0.183 | 0.112 | 0.001 | 0.008 | 0.001 | 0.094 | 1.185 |
| `cow.obj` | full | 0.333 | 0.067 | 0.047 | 0.005 | 0.014 | 0.007 | 0.025 | 0.011 | 0.029 | 0.017 | 0.012 | 0.001 | 0.005 | 0.001 | 0.041 | 0.465 |
| `cow.obj` | mgi-full | 0.153 | 0.063 | 0.041 | 0.004 | 0.012 | 0.007 | 0.022 | 0.011 | 0.056 | 0.026 | 0.013 | 0.001 | 0.015 | 0.001 | 0.079 | 0.324 |
| `cow.obj` | mgi-trusted-fast | 0.188 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.007 | 0.035 | 0.019 | 0.012 | 0.001 | 0.004 | 0.001 | 0.046 | 0.282 |
| `cow.obj` | runtime-only | 0.056 | 0.057 | 0.037 | 0.004 | 0.011 | 0.006 | 0.021 | 0.006 | 0.027 | 0.013 | 0.012 | 0.001 | 0.003 | 0.001 | 0.031 | 0.177 |
| `lucy.obj` | full | 6.749 | 0.740 | 0.406 | 0.061 | 0.183 | 0.091 | 0.332 | 0.008 | 0.618 | 0.441 | 0.180 | 0.002 | 0.005 | 0.002 | 0.187 | 8.176 |
| `lucy.obj` | mgi-full | 0.963 | 0.724 | 0.389 | 0.071 | 0.185 | 0.107 | 0.341 | 0.010 | 0.705 | 0.525 | 0.183 | 0.001 | 0.005 | 0.001 | 0.158 | 2.552 |
| `lucy.obj` | mgi-trusted-fast | 1.103 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.007 | 0.579 | 0.412 | 0.199 | 0.001 | 0.004 | 0.001 | 0.151 | 1.797 |
| `lucy.obj` | runtime-only | 0.419 | 0.761 | 0.425 | 0.064 | 0.198 | 0.102 | 0.354 | 0.053 | 0.795 | 0.587 | 0.218 | 0.004 | 0.039 | 0.002 | 0.235 | 2.263 |
| `nefertiti.obj` | full | 6.080 | 0.728 | 0.401 | 0.062 | 0.189 | 0.094 | 0.343 | 0.008 | 0.464 | 0.282 | 0.184 | 0.002 | 0.006 | 0.002 | 0.190 | 7.376 |
| `nefertiti.obj` | mgi-full | 0.997 | 0.749 | 0.422 | 0.061 | 0.189 | 0.093 | 0.336 | 0.011 | 0.518 | 0.277 | 0.270 | 0.002 | 0.007 | 0.002 | 0.185 | 2.272 |
| `nefertiti.obj` | mgi-trusted-fast | 1.149 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.007 | 0.373 | 0.204 | 0.186 | 0.001 | 0.004 | 0.001 | 0.178 | 1.673 |
| `nefertiti.obj` | runtime-only | 0.386 | 0.715 | 0.383 | 0.057 | 0.181 | 0.101 | 0.337 | 0.011 | 0.410 | 0.211 | 0.195 | 0.001 | 0.004 | 0.007 | 0.192 | 1.632 |
| `RevitHouse.obj` | full | 78.786 | 8.944 | 4.327 | 0.332 | 2.635 | 2.145 | 5.083 | 0.022 | 8.928 | 4.898 | 4.017 | 0.006 | 0.016 | 0.005 | 2.432 | 97.461 |
| `RevitHouse.obj` | mgi-full | 6.779 | 6.968 | 3.156 | 0.260 | 1.440 | 2.412 | 3.892 | 0.024 | 5.394 | 4.736 | 0.647 | 0.006 | 0.012 | 0.005 | 2.166 | 19.574 |
| `RevitHouse.obj` | mgi-trusted-fast | 10.278 | 0.011 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.048 | 3.806 | 3.380 | 0.416 | 0.005 | 0.011 | 0.005 | 1.078 | 14.838 |
| `RevitHouse.obj` | runtime-only | 3.343 | 6.637 | 2.991 | 0.306 | 1.230 | 2.159 | 3.644 | 0.010 | 5.216 | 4.514 | 0.696 | 0.007 | 0.009 | 0.003 | 2.321 | 16.892 |
| `stanford-bunny.obj` | full | 3.834 | 0.594 | 0.314 | 0.058 | 0.186 | 0.064 | 0.286 | 0.009 | 0.333 | 0.219 | 0.118 | 0.001 | 0.004 | 0.002 | 0.106 | 4.811 |
| `stanford-bunny.obj` | mgi-full | 0.392 | 0.541 | 0.313 | 0.048 | 0.133 | 0.067 | 0.241 | 0.005 | 0.358 | 0.242 | 0.141 | 0.001 | 0.003 | 0.001 | 0.122 | 1.286 |
| `stanford-bunny.obj` | mgi-trusted-fast | 0.439 | 0.005 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.004 | 0.278 | 0.173 | 0.121 | 0.004 | 0.003 | 0.001 | 0.102 | 0.783 |
| `stanford-bunny.obj` | runtime-only | 0.197 | 0.570 | 0.323 | 0.055 | 0.140 | 0.062 | 0.240 | 0.058 | 0.385 | 0.234 | 0.148 | 0.002 | 0.004 | 0.001 | 0.092 | 1.205 |
| `suzanne.obj` | full | 0.095 | 0.012 | 0.008 | 0.001 | 0.002 | 0.001 | 0.004 | 0.002 | 0.011 | 0.004 | 0.006 | 0.001 | 0.002 | 0.001 | 0.028 | 0.144 |
| `suzanne.obj` | mgi-full | 0.062 | 0.017 | 0.012 | 0.001 | 0.003 | 0.002 | 0.005 | 0.002 | 0.012 | 0.007 | 0.003 | 0.001 | 0.003 | 0.001 | 0.027 | 0.114 |
| `suzanne.obj` | mgi-trusted-fast | 0.062 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.001 | 0.008 | 0.004 | 0.003 | 0.001 | 0.003 | 0.001 | 0.025 | 0.098 |
| `suzanne.obj` | runtime-only | 0.012 | 0.013 | 0.008 | 0.001 | 0.003 | 0.001 | 0.005 | 0.002 | 0.008 | 0.004 | 0.003 | 0.001 | 0.002 | 0.001 | 0.056 | 0.082 |
| `teapot.obj` | full | 0.368 | 0.054 | 0.032 | 0.004 | 0.012 | 0.009 | 0.024 | 0.001 | 0.047 | 0.033 | 0.013 | 0.001 | 0.003 | 0.001 | 0.049 | 0.485 |
| `teapot.obj` | mgi-full | 0.106 | 0.071 | 0.044 | 0.005 | 0.013 | 0.009 | 0.027 | 0.004 | 0.053 | 0.040 | 0.012 | 0.001 | 0.004 | 0.001 | 0.030 | 0.254 |
| `teapot.obj` | mgi-trusted-fast | 0.096 | 0.001 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.001 | 0.042 | 0.029 | 0.013 | 0.001 | 0.003 | 0.001 | 0.033 | 0.177 |
| `teapot.obj` | runtime-only | 0.028 | 0.059 | 0.029 | 0.005 | 0.015 | 0.008 | 0.027 | 0.001 | 0.029 | 0.016 | 0.013 | 0.001 | 0.003 | 0.001 | 0.026 | 0.137 |
| `xyzrgb_dragon.obj` | full | 17.246 | 2.291 | 1.444 | 0.170 | 0.486 | 0.239 | 0.861 | 0.007 | 1.374 | 0.896 | 0.470 | 0.011 | 0.014 | 0.004 | 0.413 | 20.211 |
| `xyzrgb_dragon.obj` | mgi-full | 1.098 | 2.253 | 1.450 | 0.139 | 0.463 | 0.219 | 0.808 | 0.004 | 1.214 | 0.882 | 0.341 | 0.002 | 0.004 | 0.002 | 0.257 | 4.678 |
| `xyzrgb_dragon.obj` | mgi-trusted-fast | 1.622 | 0.002 | 0.000 | 0.000 | 0.000 | 0.000 | 0.000 | 0.005 | 1.378 | 0.849 | 0.509 | 0.014 | 0.038 | 0.007 | 0.821 | 3.401 |
| `xyzrgb_dragon.obj` | runtime-only | 0.488 | 2.423 | 1.568 | 0.151 | 0.504 | 0.216 | 0.854 | 0.005 | 1.360 | 0.908 | 0.565 | 0.002 | 0.007 | 0.001 | 0.380 | 4.601 |
```

## RealtimePipelineHotspotTiming

```text
Realtime Pipeline Hotspots (median over timed runs)
warmup=2 runs=9

Fixture: beast.obj (verts=32311 tris=64618 idx=193854, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.003 | 0.4% |
| pipeline.ValidateOp | 0.037 | 5.0% |
| pipeline.RemoveDegeneratesOp | 0.112 | 15.4% |
| pipeline.RecalculateNormalsOp | 0.271 | 37.2% |
| pipeline.ComputeBoundsOp | 0.068 | 9.4% |
| pack.packInto | 0.236 | 32.4% |
| pack.buildRuntimePlan | 0.009 | 1.2% |
| pack.packPlannedInto | 0.226 | 31.0% |
total(create runtime lane): 0.728 ms

Fixture: cow.obj (verts=2903 tris=5804 idx=17412, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.002 | 2.0% |
| pipeline.ValidateOp | 0.004 | 3.9% |
| pipeline.RemoveDegeneratesOp | 0.012 | 10.8% |
| pipeline.RecalculateNormalsOp | 0.037 | 33.9% |
| pipeline.ComputeBoundsOp | 0.007 | 6.1% |
| pack.packInto | 0.047 | 42.6% |
| pack.buildRuntimePlan | 0.010 | 8.8% |
| pack.packPlannedInto | 0.030 | 26.9% |
total(create runtime lane): 0.110 ms

Fixture: lucy.obj (verts=49987 tris=99970 idx=299910, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.004 | 0.3% |
| pipeline.ValidateOp | 0.057 | 4.2% |
| pipeline.RemoveDegeneratesOp | 0.182 | 13.5% |
| pipeline.RecalculateNormalsOp | 0.380 | 28.2% |
| pipeline.ComputeBoundsOp | 0.087 | 6.5% |
| pack.packInto | 0.609 | 45.2% |
| pack.buildRuntimePlan | 0.007 | 0.5% |
| pack.packPlannedInto | 0.602 | 44.6% |
total(create runtime lane): 1.348 ms

Fixture: nefertiti.obj (verts=49971 tris=99938 idx=299814, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.004 | 0.4% |
| pipeline.ValidateOp | 0.058 | 5.8% |
| pipeline.RemoveDegeneratesOp | 0.186 | 18.4% |
| pipeline.RecalculateNormalsOp | 0.365 | 36.1% |
| pipeline.ComputeBoundsOp | 0.085 | 8.4% |
| pack.packInto | 0.287 | 28.4% |
| pack.buildRuntimePlan | 0.005 | 0.5% |
| pack.packPlannedInto | 0.277 | 27.4% |
total(create runtime lane): 1.011 ms

Fixture: RevitHouse.obj (verts=1242180 tris=414060 idx=1242180, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.009 | 0.1% |
| pipeline.ValidateOp | 0.278 | 2.5% |
| pipeline.RemoveDegeneratesOp | 1.406 | 12.5% |
| pipeline.RecalculateNormalsOp | 3.222 | 28.7% |
| pipeline.ComputeBoundsOp | 2.106 | 18.7% |
| pack.packInto | 4.301 | 38.3% |
| pack.buildRuntimePlan | 0.012 | 0.1% |
| pack.packPlannedInto | 4.095 | 36.5% |
total(create runtime lane): 11.234 ms

Fixture: stanford-bunny.obj (verts=35947 tris=69451 idx=208353, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.002 | 0.3% |
| pipeline.ValidateOp | 0.039 | 4.8% |
| pipeline.RemoveDegeneratesOp | 0.132 | 16.3% |
| pipeline.RecalculateNormalsOp | 0.311 | 38.4% |
| pipeline.ComputeBoundsOp | 0.061 | 7.6% |
| pack.packInto | 0.256 | 31.6% |
| pack.buildRuntimePlan | 0.006 | 0.7% |
| pack.packPlannedInto | 0.236 | 29.1% |
total(create runtime lane): 0.810 ms

Fixture: suzanne.obj (verts=507 tris=968 idx=2904, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.001 | 5.3% |
| pipeline.ValidateOp | 0.001 | 3.3% |
| pipeline.RemoveDegeneratesOp | 0.003 | 9.5% |
| pipeline.RecalculateNormalsOp | 0.009 | 30.7% |
| pipeline.ComputeBoundsOp | 0.001 | 4.1% |
| pack.packInto | 0.010 | 37.4% |
| pack.buildRuntimePlan | 0.003 | 12.5% |
| pack.packPlannedInto | 0.004 | 15.5% |
total(create runtime lane): 0.028 ms

Fixture: teapot.obj (verts=3644 tris=6320 idx=18960, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.001 | 1.4% |
| pipeline.ValidateOp | 0.004 | 4.7% |
| pipeline.RemoveDegeneratesOp | 0.012 | 14.9% |
| pipeline.RecalculateNormalsOp | 0.030 | 36.8% |
| pipeline.ComputeBoundsOp | 0.007 | 8.2% |
| pack.packInto | 0.028 | 34.0% |
| pack.buildRuntimePlan | 0.003 | 4.0% |
| pack.packPlannedInto | 0.025 | 30.1% |
total(create runtime lane): 0.082 ms

Fixture: xyzrgb_dragon.obj (verts=125066 tris=249882 idx=749646, normal=false uv=false tangent=false)
| Phase | Median ms | % of total create |
|---|---:|---:|
| pipeline.setup | 0.005 | 0.1% |
| pipeline.ValidateOp | 0.140 | 4.0% |
| pipeline.RemoveDegeneratesOp | 0.454 | 12.9% |
| pipeline.RecalculateNormalsOp | 1.455 | 41.3% |
| pipeline.ComputeBoundsOp | 0.213 | 6.1% |
| pack.packInto | 1.324 | 37.6% |
| pack.buildRuntimePlan | 0.009 | 0.3% |
| pack.packPlannedInto | 1.204 | 34.2% |
total(create runtime lane): 3.523 ms

```
