package org.dynamisengine.meshforge.demo;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.mgi.MgiMeshDataCodec;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Converts OBJ fixtures to MGI sidecars.
 */
public final class ObjToMgiMain {
    private ObjToMgiMain() {
    }

    public static void main(String[] args) throws Exception {
        Path input = Path.of("fixtures", "baseline");
        boolean overwrite = false;
        boolean withMeshlets = false;
        int meshletMaxVerts = 64;
        int meshletMaxTris = 124;

        for (String arg : args) {
            if (arg.startsWith("--input=")) {
                input = Path.of(arg.substring("--input=".length()));
            } else if (arg.equals("--overwrite")) {
                overwrite = true;
            } else if (arg.equals("--with-meshlets")) {
                withMeshlets = true;
            } else if (arg.startsWith("--meshlet-max-verts=")) {
                meshletMaxVerts = parsePositive(arg.substring("--meshlet-max-verts=".length()), "meshlet-max-verts");
            } else if (arg.startsWith("--meshlet-max-tris=")) {
                meshletMaxTris = parsePositive(arg.substring("--meshlet-max-tris=".length()), "meshlet-max-tris");
            }
        }

        if (!Files.exists(input)) {
            throw new IllegalArgumentException("Input path does not exist: " + input.toAbsolutePath());
        }

        List<Path> objFiles;
        if (Files.isRegularFile(input)) {
            objFiles = List.of(input);
        } else {
            try (var walk = Files.walk(input)) {
                objFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".obj"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
            }
        }

        if (objFiles.isEmpty()) {
            System.out.println("No OBJ files found.");
            return;
        }

        MeshLoaders loaders = MeshLoaders.defaultsFast();
        MgiMeshDataCodec codec = new MgiMeshDataCodec();

        int converted = 0;
        int skipped = 0;
        for (Path obj : objFiles) {
            Path mgi = mgiPathFor(obj, withMeshlets);
            if (Files.exists(mgi) && !overwrite) {
                skipped++;
                continue;
            }

            MeshData mesh = loaders.load(obj);
            if (withMeshlets) mesh.clusterMeshlets(meshletMaxVerts, meshletMaxTris);
            byte[] bytes = codec.write(mesh);
            Files.write(mgi, bytes);
            converted++;
            System.out.printf(Locale.ROOT, "converted=%s -> %s bytes=%d%n", obj, mgi, bytes.length);
        }

        System.out.printf(Locale.ROOT, "done converted=%d skipped=%d%n", converted, skipped);
    }

    private static Path mgiPathFor(Path sourceObj, boolean withMeshlets) {
        String file = sourceObj.getFileName().toString();
        int dot = file.lastIndexOf('.');
        String base = dot <= 0 ? file : file.substring(0, dot);
        return sourceObj.resolveSibling(base + (withMeshlets ? ".meshlets.mgi" : ".mgi"));
    }

    private static int parsePositive(String raw, String label) {
        int parsed = Integer.parseInt(raw);
        if (parsed <= 0) {
            throw new IllegalArgumentException(label + " must be > 0");
        }
        return parsed;
    }

}
