package org.dynamisengine.meshforge.runtime.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Runtime geometry cache placement and rebuild policy.
 */
public final class RuntimeGeometryCachePolicy {
    private RuntimeGeometryCachePolicy() {
    }

    /**
     * Resolves sidecar cache path next to the source asset.
     * Example: {@code models/lucy.obj -> models/lucy.obj.mfgc}.
     *
     * @param sourceAsset source mesh path
     * @return sidecar cache path
     */
    public static Path sidecarPathFor(Path sourceAsset) {
        if (sourceAsset == null) {
            throw new NullPointerException("sourceAsset");
        }
        String name = sourceAsset.getFileName().toString();
        return sourceAsset.resolveSibling(name + ".mfgc");
    }

    /**
     * Checks forced rebuild, sidecar presence, cache version, source size and modification time,
     * and bake version. A false result is provisional. {@link RuntimeGeometryLoader#load(Path)}
     * also verifies the loader pipeline, pack specification and payload integrity.
     *
     * @param sourceAsset source asset path
     * @param cacheFile cache file path
     * @param forceRebuild force rebuild flag
     * @return true when cache must be rebuilt
     * @throws IOException when source timestamp cannot be read
     */
    public static boolean shouldRebuild(Path sourceAsset, Path cacheFile, boolean forceRebuild) throws IOException {
        if (sourceAsset == null) {
            throw new NullPointerException("sourceAsset");
        }
        if (cacheFile == null) {
            throw new NullPointerException("cacheFile");
        }
        if (forceRebuild) {
            return true;
        }
        if (!Files.isRegularFile(cacheFile)) {
            return true;
        }
        var stamp = SourceStamp.read(sourceAsset);
        try {
            return !RuntimeGeometryCacheIO.matchesSource(cacheFile, sourceAsset, stamp);
        } catch (IOException invalidCache) {
            return true;
        }
    }

    record SourceStamp(long size, long seconds, int nanos) {
        boolean matchesBuffer(Path source, String uri) throws IOException {
            return equals(read(org.dynamisengine.meshforge.loader.GltfMeshLoader.resolveExternalBuffer(source, uri)));
        }

        static SourceStamp read(Path path) throws IOException {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class);
            var modified = attrs.lastModifiedTime().toInstant();
            return new SourceStamp(attrs.size(), modified.getEpochSecond(), modified.getNano());
        }
    }
}
