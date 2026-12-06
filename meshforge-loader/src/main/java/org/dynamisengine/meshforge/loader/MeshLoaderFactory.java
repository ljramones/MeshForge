package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Factory methods for per-format mesh loaders.
 */
public final class MeshLoaderFactory {
    private MeshLoaderFactory() {
    }

    private enum Builtin implements MeshFileLoader {
        OBJ, STL, OFF, PLY;

        @Override public MeshData load(String name, java.nio.ByteBuffer data, MeshLoadOptions options) throws IOException {
            if (this == OBJ) return FastObjMeshLoader.parse(data.slice(), options);
            if (this == STL) return StlMeshLoader.load(new java.io.BufferedInputStream(new BufferInput(data)), data.remaining(), options);
            return MeshFileLoader.super.load(name, data, options);
        }

        @Override public MeshData load(String name, java.io.InputStream input, MeshLoadOptions options) throws IOException {
            return switch (this) {
                case OBJ -> FastObjMeshLoader.parse(java.nio.ByteBuffer.wrap(input.readAllBytes()), options);
                case STL -> StlMeshLoader.load(new java.io.BufferedInputStream(input), -1, options);
                case PLY -> PlyMeshLoader.load(input, options);
                case OFF -> OffMeshLoader.read(new java.io.BufferedReader(new java.io.InputStreamReader(input,
                    java.nio.charset.StandardCharsets.UTF_8)), options);
            };
        }

        @Override public MeshData load(Path path) throws IOException { return load(path, MeshLoadOptions.defaults()); }
        @Override public MeshData load(Path path, MeshLoadOptions options) throws IOException {
            return switch (this) {
                case OBJ -> FastObjMeshLoader.load(path, options);
                case STL -> StlMeshLoader.load(path, options);
                case OFF -> OffMeshLoader.load(path, options);
                case PLY -> PlyMeshLoader.load(path, options);
            };
        }
    }

    /**
     * Executes obj.
     * @return resulting value
     */
    public static MeshFileLoader obj() {
        return objFast();
    }

    /**
     * Executes objFast.
     * @return resulting value
     */
    public static MeshFileLoader objFast() {
        return Builtin.OBJ;
    }

    /**
     * Executes stl.
     * @return resulting value
     */
    public static MeshFileLoader stl() {
        return Builtin.STL;
    }

    /**
     * Executes ply.
     * @return resulting value
     */
    public static MeshFileLoader ply() {
        return Builtin.PLY;
    }

    /**
     * Executes gltf.
     * @return resulting value
     */
    public static MeshFileLoader gltf() {
        return new GltfMeshLoader();
    }

    /**
     * Executes glb.
     * @return resulting value
     */
    public static MeshFileLoader glb() {
        return new GltfMeshLoader();
    }

    /**
     * Executes dae.
     * @return resulting value
     */
    public static MeshFileLoader dae() {
        return unsupported("dae");
    }

    /**
     * Executes x3d.
     * @return resulting value
     */
    public static MeshFileLoader x3d() {
        return unsupported("x3d");
    }

    /**
     * Executes off.
     * @return resulting value
     */
    public static MeshFileLoader off() {
        return Builtin.OFF;
    }

    /**
     * Executes threemf.
     * @return resulting value
     */
    public static MeshFileLoader threemf() {
        return unsupported("3mf");
    }

    /**
     * Executes wrl.
     * @return resulting value
     */
    public static MeshFileLoader wrl() {
        return unsupported("wrl");
    }

    /**
     * Executes usd.
     * @return resulting value
     */
    public static MeshFileLoader usd() {
        return unsupported("usd/usda/usdc/usdz");
    }

    /**
     * Executes dxf.
     * @return resulting value
     */
    public static MeshFileLoader dxf() {
        return unsupported("dxf");
    }

    /**
     * Executes tds.
     * @return resulting value
     */
    public static MeshFileLoader tds() {
        return unsupported("3ds");
    }

    /**
     * Executes mayaAscii.
     * @return resulting value
     */
    public static MeshFileLoader mayaAscii() {
        return unsupported("ma");
    }

    /**
     * Executes cadStep.
     * @return resulting value
     */
    public static MeshFileLoader cadStep() {
        return unsupported("step/stp");
    }

    /**
     * Executes cadIges.
     * @return resulting value
     */
    public static MeshFileLoader cadIges() {
        return unsupported("iges/igs");
    }

    /**
     * Executes fxml.
     * @return resulting value
     */
    public static MeshFileLoader fxml() {
        return unsupported("fxml");
    }

    private static MeshFileLoader unsupported(String format) {
        return path -> {
            throw new IOException("Loader for format " + format + " is not implemented yet: " + path);
        };
    }
}
