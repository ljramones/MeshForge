# Unreleased changes

The latest release is [MeshForge 1.3.0](1.3.0.md).

Bake 10 regenerates tangents with a UV-scale-relative cutoff. Independent changes in U and V
units preserve the degeneracy test. A near-collinear UV face no longer contaminates a shared
vertex's tangent, and constant-U and collinear UVs keep their perpendicular fallback. Existing
runtime caches rebuild on first load. Regenerate cooked assets that need these corrected frames.
