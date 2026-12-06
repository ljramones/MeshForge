package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Registry-based format dispatcher for mesh file loaders.
 */
public final class MeshLoaders {
    private final Map<String, MeshFileLoader> byExtension;

    private final String cacheIdentity;

    /** Identity of this loader configuration for persistent bake caches. */
    public String cacheIdentity() {
        return cacheIdentity;
    }

    private MeshLoaders(Map<String, MeshFileLoader> byExtension, String cacheIdentity) {
        this.cacheIdentity = cacheIdentity;
        this.byExtension = byExtension;
    }

    /**
     * Executes defaults.
     * @return resulting value
     */
    public static MeshLoaders defaults() {
        return Defaults.INSTANCE;
    }

    private static final class Defaults {
        static final MeshLoaders INSTANCE = builtins();
    }

    private static MeshLoaders builtins() {
        return builder()
            .register("obj", MeshLoaderFactory.obj())
            .register("stl", MeshLoaderFactory.stl())
            .register("ply", MeshLoaderFactory.ply())
            .register("gltf", MeshLoaderFactory.gltf())
            .register("glb", MeshLoaderFactory.glb())
            .register("dae", MeshLoaderFactory.dae())
            .register("x3d", MeshLoaderFactory.x3d())
            .register("off", MeshLoaderFactory.off())
            .register("3mf", MeshLoaderFactory.threemf())
            .register("wrl", MeshLoaderFactory.wrl())
            .register("usd", MeshLoaderFactory.usd())
            .register("usda", MeshLoaderFactory.usd())
            .register("usdc", MeshLoaderFactory.usd())
            .register("usdz", MeshLoaderFactory.usd())
            .register("dxf", MeshLoaderFactory.dxf())
            .register("3ds", MeshLoaderFactory.tds())
            .register("ma", MeshLoaderFactory.mayaAscii())
            .register("step", MeshLoaderFactory.cadStep())
            .register("stp", MeshLoaderFactory.cadStep())
            .register("iges", MeshLoaderFactory.cadIges())
            .register("igs", MeshLoaderFactory.cadIges())
            .register("fxml", MeshLoaderFactory.fxml())
            .build("meshforge.defaults/5");
    }

    /**
     * Creates builder.
     * @return resulting value
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Loads load.
     * @param path parameter value
     * @return resulting value
     */
    public MeshData load(Path path) throws IOException {
        return load(path, MeshLoadOptions.defaults());
    }

    /**
     * Loads load.
     * @param path parameter value
     * @param options parameter value
     * @return resulting value
     */
    public MeshData load(Path path, MeshLoadOptions options) throws IOException {
        return dispatch(path, loader -> loader.load(path, optionsOrDefault(options)));
    }

    /** Reads an archive entry using the loader registered for its file name. */
    public MeshData load(String fileName, java.nio.ByteBuffer data, MeshLoadOptions options) throws IOException {
        return dispatch(Path.of(fileName), loader -> loader.load(fileName, data, optionsOrDefault(options)));
    }

    /** Reads an archive entry without closing the supplied stream. */
    public MeshData load(String fileName, java.io.InputStream input, MeshLoadOptions options) throws IOException {
        return dispatch(Path.of(fileName), loader -> loader.load(fileName, input, optionsOrDefault(options)));
    }

    private static MeshLoadOptions optionsOrDefault(MeshLoadOptions options) {
        return options == null ? MeshLoadOptions.defaults() : options;
    }

    private interface Read {
        MeshData from(MeshFileLoader loader) throws IOException;
    }

    private MeshData dispatch(Path path, Read read) throws IOException {
        String ext = extension(path);
        MeshFileLoader loader = byExtension.get(ext);
        if (loader == null) {
            throw new IOException("Unsupported mesh format: " + ext + " for " + path);
        }
        try {
            return read.from(loader);
        } catch (IOException ex) {
            if (ex.getMessage() != null && ex.getMessage().startsWith(path + ":")) throw ex;
            throw new IOException(path + ": " + ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    private static String extension(Path path) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static final class Builder {
        private final Map<String, MeshFileLoader> loaders = new HashMap<>();

        public Builder register(String extension, MeshFileLoader loader) {
            if (extension == null || extension.isBlank()) {
                throw new IllegalArgumentException("extension must not be blank");
            }
            if (loader == null) {
                throw new NullPointerException("loader");
            }
            String key = extension.toLowerCase(Locale.ROOT).replace(".", "");
            loaders.put(key, loader);
            return this;
        }

        /** Supply a stable, versioned identity to share caches across equivalent custom registries. */
        public MeshLoaders build(String cacheIdentity) {
            if (cacheIdentity == null || cacheIdentity.isBlank()) {
                throw new IllegalArgumentException("cacheIdentity must not be blank");
            }
            return new MeshLoaders(Map.copyOf(loaders), cacheIdentity);
        }
    }
}
