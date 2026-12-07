package org.dynamisengine.meshforge.api;

import java.util.List;
import java.util.ArrayList;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION;

/** Provenance and metadata for assets eligible for trusted realtime preparation. */
public record RealtimeOptions(boolean trustPreprocessed, boolean trustedCanonical,
                              boolean degenerateFree, boolean hasPrebakedBounds, LodOptions lodChain) {
    public static final RealtimeOptions DEFAULT = new RealtimeOptions(false, false, false, false, null);

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean trustPreprocessed, trustedCanonical, degenerateFree, hasPrebakedBounds;

        private LodOptions lodChain;

        public Builder lodChain(LodOptions options) { lodChain = options; return this; }
        public Builder trustPreprocessed(boolean enabled) { trustPreprocessed = enabled; return this; }
        public Builder trustedCanonical(boolean enabled) { trustedCanonical = enabled; return this; }
        public Builder degenerateFree(boolean enabled) { degenerateFree = enabled; return this; }
        public Builder hasPrebakedBounds(boolean enabled) { hasPrebakedBounds = enabled; return this; }

        public RealtimeOptions build() {
            return new RealtimeOptions(trustPreprocessed, trustedCanonical, degenerateFree, hasPrebakedBounds, lodChain);
        }
    }

    List<Pipelines.Step> steps(MeshData mesh) {
        if (!usesTrustedSteps()) return withLods(Pipelines.FAST);
        if (!mesh.has(POSITION, 0)) throw new IllegalStateException("trusted fast path requires POSITION[0]");
        int[] indices = mesh.indicesOrNull();
        if (indices == null) throw new IllegalStateException("trusted fast path requires indexed triangles");
        if (indices.length % 3 != 0) throw new IllegalStateException("trusted fast path requires triangle index count divisible by 3");
        if (mesh.boundsOrNull() == null) throw new IllegalStateException("trusted fast path requires prebaked bounds");
        return withLods(Pipelines.TRUSTED);
    }

    boolean usesTrustedSteps() {
        return trustPreprocessed && trustedCanonical && degenerateFree && hasPrebakedBounds;
    }

    List<Pipelines.Step> withLods(List<Pipelines.Step> steps) {
        if (lodChain == null) return steps;
        var result = new ArrayList<>(steps);
        // The LOD builder establishes a new cache order for its shared base vertices.
        result.remove(Pipelines.OVERDRAW);
        result.add(new Pipelines.Step(Ops.lodChain(lodChain)));
        result.add(Pipelines.OVERDRAW);
        return List.copyOf(result);
    }
}
