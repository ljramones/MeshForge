package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.zip.CRC32C;

/**
 * Package-private writer for MGI v1 static mesh geometry payloads.
 */
final class MgiStaticMeshWriter {
    static final int MESH_TABLE_ENTRY_INTS = 4;
    static final int SUBMESH_ENTRY_INTS = 4;
    static final int BOUNDS_FLOATS = 6;
    static final int METADATA_INTS = 4;
    static final int MESHLET_DESCRIPTOR_INTS = 8;
    static final int MESHLET_BOUNDS_FLOATS = 6 + org.dynamisengine.meshforge.core.bounds.MeshletCullBounds.FLOATS;
    static final int MESHLET_LOD_LEVEL_BYTES = (3 * Integer.BYTES) + Float.BYTES;
    static final int MESHLET_STREAM_UNIT_INTS = 5;
    static final int RT_REGION_INTS = 5;
    static final int TESSELLATION_REGION_BYTES = (5 * Integer.BYTES) + Float.BYTES;

    static final int SEM_POSITION = 1;
    static final int SEM_NORMAL = 2;
    static final int SEM_UV0 = 3;

    static final int TYPE_FLOAT32 = 1;

    byte[] write(MgiStaticMesh mesh) throws IOException {
        if (mesh == null) {
            throw new NullPointerException("mesh");
        }
        validateMesh(mesh);

        var chunks = new LinkedHashMap<MgiChunkType, byte[]>();
        chunks.put(MgiChunkType.MESH_TABLE, encodeMeshTable(mesh));
        chunks.put(MgiChunkType.ATTRIBUTE_SCHEMA, encodeAttributeSchema(mesh));
        chunks.put(MgiChunkType.VERTEX_STREAMS, encodeVertexStreams(mesh));
        chunks.put(MgiChunkType.INDEX_DATA, encodeIndices(mesh.indices()));
        chunks.put(MgiChunkType.SUBMESH_TABLE, encodeSubmeshes(mesh.submeshes()));
        if (!mesh.materialNames().isEmpty()) {
            chunks.put(MgiChunkType.MATERIAL_NAMES,
                MgiMaterialNames.encode(mesh.materialNames()));
        }
        if (mesh.boundsOrNull() != null) {
            chunks.put(MgiChunkType.BOUNDS,
                encodeBounds(mesh.boundsOrNull()));
        }
        if (mesh.canonicalMetadataOrNull() != null) {
            chunks.put(MgiChunkType.METADATA,
                encodeMetadata(mesh.canonicalMetadataOrNull()));
        }
        var meshlets = mesh.meshletDataOrNull();
        if (meshlets != null) {
            chunks.put(MgiChunkType.MESHLET_DESCRIPTORS, encodeMeshletDescriptors(meshlets.descriptors()));
            chunks.put(MgiChunkType.MESHLET_VERTEX_REMAP, encodeIntArray(meshlets.vertexRemap()));
            chunks.put(MgiChunkType.MESHLET_TRIANGLES, encodeLocalTriangles(meshlets));
            chunks.put(MgiChunkType.MESHLET_BOUNDS, encodeMeshletBounds(meshlets.bounds()));
        }
        if (mesh.meshletLodDataOrNull() != null) {
            chunks.put(MgiChunkType.MESHLET_LOD_LEVELS,
                encodeMeshletLodLevels(mesh.meshletLodDataOrNull().levels()));
        }
        if (mesh.meshletStreamingDataOrNull() != null) {
            chunks.put(MgiChunkType.MESHLET_STREAM_UNITS,
                encodeMeshletStreamUnits(mesh.meshletStreamingDataOrNull().units()));
        }
        if (mesh.rayTracingDataOrNull() != null) {
            chunks.put(MgiChunkType.RAY_TRACING_REGIONS,
                encodeRayTracingRegions(mesh.rayTracingDataOrNull().regions()));
        }
        if (mesh.tessellationDataOrNull() != null) {
            chunks.put(MgiChunkType.TESSELLATION_REGIONS,
                encodeTessellationRegions(mesh.tessellationDataOrNull().regions()));
        }

        var header = new MgiHeader(MgiConstants.MAGIC, meshlets == null ? MgiVersion.V1_1 : MgiVersion.V1_2, MgiConstants.FLAG_LITTLE_ENDIAN,
            chunks.size(), MgiConstants.HEADER_SIZE_BYTES, 1);
        long offset = header.chunkDirectoryOffsetBytes() + (long) chunks.size() * MgiConstants.CHUNK_ENTRY_SIZE_BYTES;
        var entries = new ArrayList<MgiChunkEntry>(chunks.size());
        var crc = new CRC32C();
        for (var chunk : chunks.entrySet()) {
            crc.reset();
            crc.update(chunk.getValue());
            entries.add(new MgiChunkEntry(chunk.getKey().id(), offset, chunk.getValue().length, 0, (int) crc.getValue()));
            offset += chunk.getValue().length;
        }
        var out = new ByteArrayOutputStream(Math.toIntExact(offset));
        var writer = new MgiWriter();
        writer.writeHeader(out, header);
        writer.writeChunkDirectory(out, entries);
        for (byte[] payload : chunks.values()) out.writeBytes(payload);
        return out.toByteArray();
    }

    static byte[] encodeMeshTable(MgiStaticMesh mesh) {
        ByteBuffer b = ByteBuffer.allocate(MESH_TABLE_ENTRY_INTS * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(mesh.vertexCount());
        b.putInt(mesh.indices().length);
        b.putInt(mesh.submeshes().size());
        b.putInt(0);
        return b.array();
    }

    static byte[] encodeAttributeSchema(MgiStaticMesh mesh) {
        ArrayList<AttributeSpec> specs = attributeSpecsFor(mesh);
        ByteBuffer b = ByteBuffer.allocate((1 + (specs.size() * 4)) * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(specs.size());
        for (AttributeSpec spec : specs) {
            b.putInt(spec.semanticId);
            b.putInt(spec.components);
            b.putInt(spec.componentTypeId);
            b.putInt(spec.strideBytes);
        }
        return b.array();
    }

    static byte[] encodeVertexStreams(MgiStaticMesh mesh) {
        int floats = mesh.positions().length;
        if (mesh.normalsOrNull() != null) {
            floats += mesh.normalsOrNull().length;
        }
        if (mesh.uv0OrNull() != null) {
            floats += mesh.uv0OrNull().length;
        }

        int size = Math.multiplyExact(floats, Float.BYTES);
        for (var stream : mesh.extraStreams()) size = Math.addExact(size, stream.data().remaining());
        ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : mesh.positions()) {
            b.putFloat(v);
        }
        if (mesh.normalsOrNull() != null) {
            for (float v : mesh.normalsOrNull()) {
                b.putFloat(v);
            }
        }
        if (mesh.uv0OrNull() != null) {
            for (float v : mesh.uv0OrNull()) {
                b.putFloat(v);
            }
        }
        for (var stream : mesh.extraStreams()) b.put(stream.data());
        return b.array();
    }

    static byte[] encodeIndices(int[] indices) {
        ByteBuffer b = ByteBuffer.allocate(indices.length * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int idx : indices) {
            b.putInt(idx);
        }
        return b.array();
    }

    static byte[] encodeSubmeshes(List<MgiSubmeshRange> submeshes) {
        ByteBuffer b = ByteBuffer.allocate(submeshes.size() * SUBMESH_ENTRY_INTS * Integer.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiSubmeshRange range : submeshes) {
            b.putInt(range.firstIndex());
            b.putInt(range.indexCount());
            b.putInt(range.materialSlot());
            b.putInt(range.noMaterial() ? -1 : 0);
        }
        return b.array();
    }

    static byte[] encodeIntArray(int[] values) {
        ByteBuffer b = ByteBuffer.allocate(values.length * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) {
            b.putInt(value);
        }
        return b.array();
    }

    static byte[] encodeBounds(MgiAabb bounds) {
        ByteBuffer b = ByteBuffer.allocate(BOUNDS_FLOATS * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putFloat(bounds.minX());
        b.putFloat(bounds.minY());
        b.putFloat(bounds.minZ());
        b.putFloat(bounds.maxX());
        b.putFloat(bounds.maxY());
        b.putFloat(bounds.maxZ());
        return b.array();
    }

    static byte[] encodeMeshletDescriptors(List<MgiMeshletDescriptor> descriptors) {
        ByteBuffer b = ByteBuffer.allocate(descriptors.size() * MESHLET_DESCRIPTOR_INTS * Integer.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiMeshletDescriptor descriptor : descriptors) {
            b.putInt(descriptor.submeshIndex());
            b.putInt(descriptor.materialSlot());
            b.putInt(descriptor.vertexRemapOffset());
            b.putInt(descriptor.vertexCount());
            b.putInt(descriptor.triangleOffset());
            b.putInt(descriptor.triangleCount());
            b.putInt(descriptor.boundsIndex());
            b.putInt(descriptor.flags());
        }
        return b.array();
    }

    private static byte[] encodeLocalTriangles(MgiMeshletData meshlets) {
        for (var descriptor : meshlets.descriptors()) {
            if (descriptor.vertexCount() > 256) throw new IllegalArgumentException("MGI 1.2 meshlet exceeds 256 vertices");
        }
        var local = meshlets.triangles();
        byte[] bytes = new byte[local.length];
        for (int i = 0; i < bytes.length; i++) {
            if ((local[i] & ~255) != 0) throw new IllegalArgumentException("Local triangle index exceeds u8");
            bytes[i] = (byte)local[i];
        }
        return bytes;
    }

    static byte[] encodeMeshletBounds(List<MgiMeshletBounds> bounds) {
        ByteBuffer b = ByteBuffer.allocate(bounds.size() * MESHLET_BOUNDS_FLOATS * Float.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiMeshletBounds meshletBounds : bounds) {
            b.putFloat(meshletBounds.minX());
            b.putFloat(meshletBounds.minY());
            b.putFloat(meshletBounds.minZ());
            b.putFloat(meshletBounds.maxX());
            b.putFloat(meshletBounds.maxY());
            b.putFloat(meshletBounds.maxZ());
            meshletBounds.cullBounds().write(b.asFloatBuffer());
            b.position(b.position() + (MESHLET_BOUNDS_FLOATS - 6) * Float.BYTES);
        }
        return b.array();
    }

    static byte[] encodeMeshletLodLevels(List<MgiMeshletLodLevel> levels) {
        ByteBuffer b = ByteBuffer.allocate(levels.size() * MESHLET_LOD_LEVEL_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiMeshletLodLevel level : levels) {
            b.putInt(level.lodLevel());
            b.putInt(level.meshletStart());
            b.putInt(level.meshletCount());
            b.putFloat(level.geometricError());
        }
        return b.array();
    }

    static byte[] encodeMeshletStreamUnits(List<MgiMeshletStreamUnit> units) {
        ByteBuffer b = ByteBuffer.allocate(units.size() * MESHLET_STREAM_UNIT_INTS * Integer.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiMeshletStreamUnit unit : units) {
            b.putInt(unit.streamUnitId());
            b.putInt(unit.meshletStart());
            b.putInt(unit.meshletCount());
            b.putInt(unit.payloadByteOffset());
            b.putInt(unit.payloadByteSize());
        }
        return b.array();
    }

    static byte[] encodeRayTracingRegions(List<MgiRayTracingRegion> regions) {
        ByteBuffer b = ByteBuffer.allocate(regions.size() * RT_REGION_INTS * Integer.BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiRayTracingRegion region : regions) {
            b.putInt(region.submeshIndex());
            b.putInt(region.firstIndex());
            b.putInt(region.indexCount());
            b.putInt(region.materialSlot());
            b.putInt(region.flags());
        }
        return b.array();
    }

    static byte[] encodeTessellationRegions(List<MgiTessellationRegion> regions) {
        ByteBuffer b = ByteBuffer.allocate(regions.size() * TESSELLATION_REGION_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);
        for (MgiTessellationRegion region : regions) {
            b.putInt(region.submeshIndex());
            b.putInt(region.firstIndex());
            b.putInt(region.indexCount());
            b.putInt(region.patchControlPoints());
            b.putFloat(region.tessLevel());
            b.putInt(region.flags());
        }
        return b.array();
    }

    static byte[] encodeMetadata(MgiCanonicalMetadata metadata) {
        ByteBuffer b = ByteBuffer.allocate(METADATA_INTS * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(metadata.canonicalVertexCount());
        b.putInt(metadata.canonicalIndexCount());
        b.putInt(metadata.flags());
        b.putInt(0);
        return b.array();
    }

    static ArrayList<AttributeSpec> attributeSpecsFor(MgiStaticMesh mesh) {
        ArrayList<AttributeSpec> specs = new ArrayList<>(3);
        specs.add(new AttributeSpec(SEM_POSITION, 3, TYPE_FLOAT32, 12));
        if (mesh.normalsOrNull() != null) {
            specs.add(new AttributeSpec(SEM_NORMAL, 3, TYPE_FLOAT32, 12));
        }
        if (mesh.uv0OrNull() != null) {
            specs.add(new AttributeSpec(SEM_UV0, 2, TYPE_FLOAT32, 8));
        }
        var seen = EnumSet.noneOf(AttributeSemantic.class);
        for (var stream : mesh.extraStreams()) {
            if (!seen.add(stream.semantic()) || stream.data().remaining() != (long) mesh.vertexCount() * stream.format().bytesPerVertex()) {
                throw new IllegalArgumentException("Invalid extra stream " + stream.semantic());
            }
            specs.add(new AttributeSpec(MgiVertexStream.semanticId(stream.semantic()), 4,
                MgiVertexStream.typeId(stream.format()), stream.format().bytesPerVertex()));
        }
        return specs;
    }

    static void validateMesh(MgiStaticMesh mesh) {
        int vertexCount = mesh.vertexCount();
        if (mesh.indices().length % 3 != 0) throw new MgiValidationException("Incomplete indexed triangle");
        for (int idx : mesh.indices()) {
            if (idx < 0 || idx >= vertexCount) {
                throw new MgiValidationException("index out of vertex range: " + idx + " / vertexCount=" + vertexCount);
            }
        }
        int totalIndexCount = mesh.indices().length;
        for (MgiSubmeshRange submesh : mesh.submeshes()) {
            long end = (long) submesh.firstIndex() + submesh.indexCount();
            if (end > totalIndexCount) {
                throw new MgiValidationException("submesh range exceeds index count");
            }
        }
        if (mesh.canonicalMetadataOrNull() != null) {
            MgiCanonicalMetadata metadata = mesh.canonicalMetadataOrNull();
            if (metadata.canonicalVertexCount() != vertexCount) {
                throw new MgiValidationException("metadata canonicalVertexCount mismatch");
            }
            if (metadata.canonicalIndexCount() != totalIndexCount) {
                throw new MgiValidationException("metadata canonicalIndexCount mismatch");
            }
        }
        if (mesh.meshletLodDataOrNull() != null) {
            if (mesh.meshletDataOrNull() == null) {
                throw new MgiValidationException("meshlet LOD metadata requires meshlet descriptors");
            }
            int descriptorCount = mesh.meshletDataOrNull().descriptors().size();
            for (MgiMeshletLodLevel level : mesh.meshletLodDataOrNull().levels()) {
                long end = (long) level.meshletStart() + level.meshletCount();
                if (end > descriptorCount) {
                    throw new MgiValidationException("meshlet LOD level range exceeds descriptor count");
                }
            }
        }
        if (mesh.meshletStreamingDataOrNull() != null) {
            if (mesh.meshletDataOrNull() == null) {
                throw new MgiValidationException("meshlet streaming metadata requires meshlet descriptors");
            }
            int descriptorCount = mesh.meshletDataOrNull().descriptors().size();
            for (MgiMeshletStreamUnit unit : mesh.meshletStreamingDataOrNull().units()) {
                long end = (long) unit.meshletStart() + unit.meshletCount();
                if (end > descriptorCount) {
                    throw new MgiValidationException("meshlet streaming unit range exceeds descriptor count");
                }
            }
        }
        if (mesh.rayTracingDataOrNull() != null) {
            int submeshCount = mesh.submeshes().size();
            for (MgiRayTracingRegion region : mesh.rayTracingDataOrNull().regions()) {
                if (region.submeshIndex() >= submeshCount) {
                    throw new MgiValidationException("ray tracing region submesh index out of range");
                }
                long end = (long) region.firstIndex() + region.indexCount();
                if (end > totalIndexCount) {
                    throw new MgiValidationException("ray tracing region range exceeds index count");
                }
            }
        }
        if (mesh.tessellationDataOrNull() != null) {
            int submeshCount = mesh.submeshes().size();
            for (MgiTessellationRegion region : mesh.tessellationDataOrNull().regions()) {
                if (region.submeshIndex() >= submeshCount) {
                    throw new MgiValidationException("tessellation region submesh index out of range");
                }
                long end = (long) region.firstIndex() + region.indexCount();
                if (end > totalIndexCount) {
                    throw new MgiValidationException("tessellation region range exceeds index count");
                }
            }
        }
    }

    static final class AttributeSpec {
        final int semanticId;
        final int components;
        final int componentTypeId;
        final int strideBytes;

        AttributeSpec(int semanticId, int components, int componentTypeId, int strideBytes) {
            this.semanticId = semanticId;
            this.components = components;
            this.componentTypeId = componentTypeId;
            this.strideBytes = strideBytes;

            if (semanticId >= 4) {
                MgiVertexStream.semantic(semanticId);
                if (components != 4 || strideBytes != MgiVertexStream.format(componentTypeId).bytesPerVertex()) {
                    throw new MgiValidationException("Invalid four-component stream layout");
                }
                return;
            }
            if (componentTypeId != TYPE_FLOAT32) {
                throw new MgiValidationException("unsupported component type id: " + componentTypeId);
            }
            if (semanticId == SEM_POSITION || semanticId == SEM_NORMAL) {
                if (components != 3 || strideBytes != 12) {
                    throw new MgiValidationException("invalid vec3 float32 layout for semantic=" + semanticId);
                }
            } else if (semanticId == SEM_UV0) {
                if (components != 2 || strideBytes != 8) {
                    throw new MgiValidationException("invalid vec2 float32 layout for semantic=UV0");
                }
            } else {
                throw new MgiValidationException("unsupported semantic id: " + semanticId);
            }
        }
    }
}
