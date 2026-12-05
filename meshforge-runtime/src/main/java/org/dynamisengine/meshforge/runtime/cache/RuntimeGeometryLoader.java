package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackPlan;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.meshforge.runtime.MeshForgeGpuBridge;
import org.dynamisengine.meshforge.runtime.RuntimeGeometryPayload;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.ReadOnlyFileSystemException;
import java.util.List;
import java.util.Objects;

/**
 * Canonical runtime geometry entry point for load-or-build cache flow.
 */
public final class RuntimeGeometryLoader {
    /** Increment when the bake produces different packed bytes. */
    public static final int BAKE_VERSION = 10;
    // Append one golden-bake CRC32C per version. GoldenBakeTest exercises the production loader.
    static final List<Long> GOLDEN_BAKE_CRC32C = List.of(742556901L, 1219283184L, 1219283184L,
        2669296666L, 2669296666L, 3607498041L, 3607498041L, 3607498041L, 2227128858L, 2227128858L);
    private static final System.Logger LOG = System.getLogger(RuntimeGeometryLoader.class.getName());
    private final long pipelineHash;
    @FunctionalInterface
    interface CacheReader {
        RuntimeGeometryPayload read(Path path, Long specHash, RuntimeGeometryCacheIO.BakeKey key, Path source) throws IOException;
    }

    private final CacheReader cacheReader;
    private final MeshLoaders loaders;
    private final PackSpec packSpec;
    private final long packSpecHash;

    public RuntimeGeometryLoader(MeshLoaders loaders, PackSpec packSpec) {
        this(loaders, packSpec, RuntimeGeometryCacheIO::read);
    }

    RuntimeGeometryLoader(MeshLoaders loaders, PackSpec packSpec, CacheReader cacheReader) {
        this.cacheReader = cacheReader;
        this.loaders = Objects.requireNonNull(loaders, "loaders");
        this.packSpec = Objects.requireNonNull(packSpec, "packSpec");
        this.pipelineHash = RuntimeGeometryCacheIO.pipelineHash(loaders.cacheIdentity(), "validate;removeDegenerates;weld(1e-6);normalsIfMissing(60);repairAuthoredTangentsOrGenerateIfUV;optimizeVertexCache;bounds");
        this.packSpecHash = RuntimeGeometryCacheIO.packSpecHash(packSpec);
    }

    public enum Source {
        CACHE,
        REBUILT
    }

    public enum PrebuildStatus {
        REUSED,
        BUILT
    }

    public record Result(RuntimeGeometryPayload payload, Source source) {
        public Result {
            Objects.requireNonNull(payload, "payload");
            Objects.requireNonNull(source, "source");
        }
    }

    public record PrebuildResult(Path sourceMesh, Path cacheFile, PrebuildStatus status) {
        public PrebuildResult {
            Objects.requireNonNull(sourceMesh, "sourceMesh");
            Objects.requireNonNull(cacheFile, "cacheFile");
            Objects.requireNonNull(status, "status");
        }
    }

    public Result load(Path sourceMesh) throws IOException {
        return load(sourceMesh, false);
    }

    public Result load(Path sourceMesh, boolean forceRebuild) throws IOException {
        return load(sourceMesh, RuntimeGeometryCachePolicy.sidecarPathFor(sourceMesh), forceRebuild);
    }

    public Result load(Path sourceMesh, Path cacheFile, boolean forceRebuild) throws IOException {
        Prepared prepared = preparePayload(sourceMesh, cacheFile, forceRebuild, false);
        return new Result(prepared.payload(), prepared.source());
    }

    public PrebuildResult prebuild(Path sourceMesh) throws IOException {
        return prebuild(sourceMesh, false);
    }

    public PrebuildResult prebuild(Path sourceMesh, boolean forceRebuild) throws IOException {
        return prebuild(sourceMesh, RuntimeGeometryCachePolicy.sidecarPathFor(sourceMesh), forceRebuild);
    }

    public PrebuildResult prebuild(Path sourceMesh, Path cacheFile, boolean forceRebuild) throws IOException {
        Prepared prepared = preparePayload(sourceMesh, cacheFile, forceRebuild, true);
        PrebuildStatus status = prepared.source() == Source.CACHE ? PrebuildStatus.REUSED : PrebuildStatus.BUILT;
        return new PrebuildResult(sourceMesh, cacheFile, status);
    }

    private Prepared preparePayload(Path sourceMesh, Path cacheFile, boolean forceRebuild, boolean requireWrite) throws IOException {
        if (!Files.isRegularFile(sourceMesh)) {
            throw new IOException("Missing source mesh: " + sourceMesh.toAbsolutePath());
        }

        var stamp = RuntimeGeometryCachePolicy.SourceStamp.read(sourceMesh);
        var key = new RuntimeGeometryCacheIO.BakeKey(stamp, BAKE_VERSION, pipelineHash);
        if (!forceRebuild && Files.isRegularFile(cacheFile)) {
            try {
                return new Prepared(cacheReader.read(cacheFile, packSpecHash, key, sourceMesh), Source.CACHE);
            } catch (IOException | RuntimeException invalidCache) {
                // Fall through to rebuild on incompatible/truncated/corrupt cache.
            }
        }

        var dependencies = new java.util.TreeMap<String, RuntimeGeometryCachePolicy.SourceStamp>();
        var options = org.dynamisengine.meshforge.loader.MeshLoadOptions.builder()
            .onExternalBuffer((uri, file) -> {
                var current = RuntimeGeometryCachePolicy.SourceStamp.read(file);
                var previous = dependencies.putIfAbsent(uri, current);
                if (previous != null && !previous.equals(current)) throw new IOException("Buffer changed during load: " + uri);
            }).build();
        MeshData loaded = loaders.load(sourceMesh, options);
        MeshData processed = Pipelines.realtime(loaded);
        RuntimePackPlan plan = RuntimeMeshPacker.buildRuntimePlan(processed, packSpec);
        RuntimePackWorkspace workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(plan, workspace);
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromRuntimeWorkspace(plan.layout(), workspace);
        try {
            if (!stamp.equals(RuntimeGeometryCachePolicy.SourceStamp.read(sourceMesh))) {
                throw new IOException("Source changed while baking " + sourceMesh);
            }
            for (var entry : dependencies.entrySet()) {
                if (!entry.getValue().matchesBuffer(sourceMesh, entry.getKey())) throw new IOException("Buffer changed while baking " + entry.getKey());
            }
            RuntimeGeometryCacheIO.write(cacheFile, payload, packSpecHash, key, dependencies);
        } catch (IOException | ReadOnlyFileSystemException ex) {
            if (requireWrite) {
                throw ex;
            }
            LOG.log(System.Logger.Level.WARNING, "Could not write geometry cache " + cacheFile, ex);
        }
        return new Prepared(payload, Source.REBUILT);
    }

    private record Prepared(RuntimeGeometryPayload payload, Source source) {
    }
}
