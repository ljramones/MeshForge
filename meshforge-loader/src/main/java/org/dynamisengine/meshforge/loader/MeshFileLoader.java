package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * Loader contract for converting an on-disk mesh asset into {@link MeshData}.
 */
@FunctionalInterface
public interface MeshFileLoader {
    /**
     * Loads mesh data with loader-default options.
     */
    MeshData load(Path path) throws IOException;

    /**
     * Loads mesh data with explicit options.
     * <p>
     * Default behavior delegates to {@link #load(Path)} for loaders that do not
     * currently consume option fields.
     */
    default MeshData load(Path path, MeshLoadOptions options) throws IOException {
        return load(path);
    }

    /** Reads the remaining bytes. The caller retains ownership of the buffer. */
    default MeshData load(String fileName, ByteBuffer data, MeshLoadOptions options) throws IOException {
        return load(fileName, new BufferInput(data), options);
    }

    /** Reads an archive entry. The caller retains ownership of the stream. */
    default MeshData load(String fileName, InputStream input, MeshLoadOptions options) throws IOException {
        throw new IOException("Loader requires a Path for " + fileName);
    }
}
