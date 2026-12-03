package org.dynamisengine.meshforge.mgi;

import java.nio.BufferUnderflowException;
import java.io.IOException;

/**
 * Minimal static mesh geometry payload codec for MGI v1.
 *
 * <p>Delegates to {@link MgiStaticMeshWriter} and {@link MgiStaticMeshReader}.
 */
public final class MgiStaticMeshCodec {
    private final MgiStaticMeshWriter writer = new MgiStaticMeshWriter();
    private final MgiStaticMeshReader reader = new MgiStaticMeshReader();

    public byte[] write(MgiStaticMesh mesh) throws IOException {
        return writer.write(mesh);
    }

    public MgiStaticMesh read(byte[] bytes) throws IOException {
        try {
            return reader.read(bytes);
        } catch (IllegalArgumentException | IndexOutOfBoundsException | BufferUnderflowException ex) {
            throw new MgiValidationException("Invalid static mesh: " + ex.getMessage(), ex);
        }
    }
}
