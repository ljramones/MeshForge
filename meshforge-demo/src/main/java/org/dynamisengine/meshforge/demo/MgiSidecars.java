package org.dynamisengine.meshforge.demo;

import org.dynamisengine.meshforge.mgi.MgiMeshDataCodec;
import org.dynamisengine.meshforge.mgi.MgiValidationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

/** Rebuild a derived sidecar when its contents cannot serve the requested runtime path. */
final class MgiSidecars {
    private MgiSidecars() {}

    static boolean reusable(Path path, MgiMeshDataCodec codec, Predicate<MgiMeshDataCodec.RuntimeDecodeResult> accepts) {
        if (!Files.isRegularFile(path)) return false;
        try {
            return accepts.test(codec.readForRuntime(Files.readAllBytes(path)));
        } catch (IOException | MgiValidationException invalidSidecar) {
            return false;
        }
    }
}
