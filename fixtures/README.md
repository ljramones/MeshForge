# Fixture Assets

This folder stores local mesh files used for loader integration and demo validation.

Structure:
- `obj/`, `stl/`, `ply/`, `off/`, `gltf/`
- each with `small/`, `medium/`, and `broken/`

Guidelines:
- `small`: tiny deterministic files for quick checks
- `medium`: representative real assets
- `broken`: malformed files to validate parser errors

See `docs/mesh-fixtures.md` for recommended public datasets.

The PLY and OFF samples in `small/` share five vertices, a quad and a concave pentagon. The PLY files cover ASCII and both binary byte orders. The OFF files cover position, color and normal variants. Three incomplete or invalid examples in `broken/` exercise filename diagnostics. [Fixture details](../docs/mesh-fixtures.md)

`uv-origin/` contains the same two-triangle quad in OBJ, glTF, PLY and STOFF. The OBJ and
glTF reference the same 2×2 texture, with red and green across the top row and blue and yellow
across the bottom row. All four meshes should place red at the quad’s upper-left vertex.
