package org.dynamisengine.meshforge.api;

import java.util.List;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION;

/** Provenance and metadata for assets eligible for trusted realtime preparation. */
public record RealtimeOptions(boolean trustPreprocessed, boolean trustedCanonical,
                              boolean degenerateFree, boolean hasPrebakedBounds) {
    public static final RealtimeOptions DEFAULT = new RealtimeOptions(false, false, false, false);

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean trustPreprocessed, trustedCanonical, degenerateFree, hasPrebakedBounds;

        public Builder trustPreprocessed(boolean enabled) { trustPreprocessed = enabled; return this; }
        public Builder trustedCanonical(boolean enabled) { trustedCanonical = enabled; return this; }
        public Builder degenerateFree(boolean enabled) { degenerateFree = enabled; return this; }
        public Builder hasPrebakedBounds(boolean enabled) { hasPrebakedBounds = enabled; return this; }

        public RealtimeOptions build() {
            return new RealtimeOptions(trustPreprocessed, trustedCanonical, degenerateFree, hasPrebakedBounds);
        }
    }

    List<Pipelines.Step> steps(MeshData mesh) {
        if (!(trustPreprocessed && trustedCanonical && degenerateFree && hasPrebakedBounds)) return Pipelines.FAST;
        if (!mesh.has(POSITION, 0)) throw new IllegalStateException("trusted fast path requires POSITION[0]");
        int[] indices = mesh.indicesOrNull();
        if (indices == null) throw new IllegalStateException("trusted fast path requires indexed triangles");
        if (indices.length % 3 != 0) throw new IllegalStateException("trusted fast path requires triangle index count divisible by 3");
        if (mesh.boundsOrNull() == null) throw new IllegalStateException("trusted fast path requires prebaked bounds");
        return Pipelines.TRUSTED;
    }
}
