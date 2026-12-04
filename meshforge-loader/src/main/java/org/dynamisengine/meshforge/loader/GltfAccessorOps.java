package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

/**
 * Package-private utility class for glTF accessor reading and vertex attribute copying.
 */
final class GltfAccessorOps {
    static final int COMPONENT_FLOAT = 5126;
    static final int COMPONENT_UNSIGNED_INT = 5125;
    static final int COMPONENT_UNSIGNED_SHORT = 5123;
    static final int COMPONENT_UNSIGNED_BYTE = 5121;

    private GltfAccessorOps() {
    }

    record ViewData(byte[] data, int offset, int length, int byteStride) {
        ByteBuffer slice() { return ByteBuffer.wrap(data).slice(offset, length).order(ByteOrder.LITTLE_ENDIAN); }
    }

    record AccessorData(
        ByteBuffer buffer,
        int byteOffset,
        int count,
        int componentType,
        int components,
        int componentSize,
        int byteStride,
        boolean normalized
    ) {
    }

    static AccessorData readAccessor(
        List<Map<String, Object>> accessors,
        List<Map<String, Object>> bufferViews,
        List<byte[]> buffers,
        int accessorIndex,
        MeshLoadOptions options
    ) throws IOException {
        if (accessorIndex < 0 || accessorIndex >= accessors.size()) {
            throw new IOException("Accessor index out of range: " + accessorIndex);
        }
        Map<String, Object> accessor = accessors.get(accessorIndex);
        Integer count = GltfMeshLoader.numberAsInt(accessor.get("count"), "accessor.count");
        Integer componentType = GltfMeshLoader.numberAsInt(accessor.get("componentType"), "accessor.componentType");
        String type = GltfMeshLoader.asString(accessor.get("type"), "accessor.type");
        Integer viewIndex = GltfMeshLoader.numberAsInt(accessor.get("bufferView"), "accessor.bufferView");
        int accessorByteOffset = GltfMeshLoader.numberAsInt(accessor.get("byteOffset"), "accessor.byteOffset", 0);
        if (count == null || componentType == null) {
            throw new IOException("Accessor is missing required fields");
        }
        if (count < 0) {
            throw new IOException("Accessor count must be >= 0");
        }
        if (accessorByteOffset < 0) {
            throw new IOException("Accessor byteOffset must be >= 0");
        }

        int compCount = componentCount(type);
        int compSize = componentSize(componentType);
        int packedStride = compCount * compSize;
        int length = options.arrayLength((long) count * packedStride, "accessor bytes");
        ViewData viewData = viewIndex == null ? null : GltfBufferOps.resolveViewData(bufferViews, buffers, viewIndex);
        if (viewData == null && accessorByteOffset != 0) {
            throw new IOException("Accessor without bufferView has a byteOffset");
        }
        int stride = viewData != null && viewData.byteStride() != 0 ? viewData.byteStride() : packedStride;
        if (stride < packedStride) throw new IOException("Accessor stride is smaller than its element");
        if (viewData != null) {
            ensureAccessorRangeFits(viewData.length(), accessorByteOffset, count, stride, packedStride);

        }
        ByteBuffer buffer;
        if (accessor.containsKey("sparse")) {
            var sparse = GltfMeshLoader.asObject(accessor.get("sparse"), "sparse");
            int patches = GltfMeshLoader.requiredInt(sparse, "count");
            if (patches < 1 || patches > count) throw new IOException("Invalid sparse count");
            var indices = GltfMeshLoader.asObject(sparse.get("indices"), "sparse.indices");
            var values = GltfMeshLoader.asObject(sparse.get("values"), "sparse.values");
            int typeId = GltfMeshLoader.requiredInt(indices, "componentType");
            if (typeId != 5121 && typeId != 5123 && typeId != 5125) throw new IOException("Invalid sparse index type");
            int width = componentSize(typeId);
            var idx = sparseView(indices, bufferViews, buffers, patches, width);
            var val = sparseView(values, bufferViews, buffers, patches, packedStride);
            int indexStart = idx.position();
            int previous = -1;
            for (int i = 0; i < patches; i++) {
                int vertex = sparseIndex(idx, width);
                if (vertex <= previous || vertex >= count) throw new IOException("Invalid sparse vertex index");
                previous = vertex;
            }
            byte[] data = new byte[length];
            buffer = ByteBuffer.wrap(data);
            if (viewData != null) {
                for (int i = 0; i < count; i++) {
                    System.arraycopy(viewData.data(), viewData.offset() + accessorByteOffset + i * stride, data, i * packedStride, packedStride);
                }
            }
            idx.position(indexStart);
            for (int i = 0; i < patches; i++) val.get(data, sparseIndex(idx, width) * packedStride, packedStride);
            stride = packedStride;
            accessorByteOffset = 0;
        } else {
            // An accessor with no view and no patches repeats a single zero element.
            buffer = viewData == null ? ByteBuffer.allocate(packedStride) : viewData.slice();
            if (viewData == null) stride = 0;
        }
        boolean normalized = Boolean.TRUE.equals(accessor.get("normalized"));
        return new AccessorData(
            buffer.order(ByteOrder.LITTLE_ENDIAN),
            accessorByteOffset,
            count,
            componentType,
            compCount,
            compSize,
            stride,
            normalized
        );
    }

    private static int sparseIndex(ByteBuffer indices, int width) {
        return switch (width) {
            case 1 -> Byte.toUnsignedInt(indices.get());
            case 2 -> Short.toUnsignedInt(indices.getShort());
            default -> indices.getInt();
        };
    }

    private static ByteBuffer sparseView(Map<String, Object> spec, List<Map<String, Object>> views,
                                         List<byte[]> buffers, int count, int width) throws IOException {
        var view = GltfBufferOps.resolveViewData(views, buffers, GltfMeshLoader.requiredInt(spec, "bufferView"));
        int offset = GltfMeshLoader.numberAsInt(spec.get("byteOffset"), "sparse.byteOffset", 0);
        if (view.byteStride() != 0 || offset < 0) throw new IOException("Invalid sparse buffer view");
        ensureAccessorRangeFits(view.length(), offset, count, width, width);
        return view.slice().position(offset);
    }

    static float readFloatComponent(AccessorData accessor, int index, int component) throws IOException {
        int off = accessor.byteOffset() + index * accessor.byteStride() + component * accessor.componentSize();
        if (off < 0 || off + accessor.componentSize() > accessor.buffer().limit()) {
            throw new IOException("Accessor read out of bounds");
        }
        return switch (accessor.componentType()) {
            case COMPONENT_FLOAT -> accessor.buffer().getFloat(off);
            case 5120 -> accessor.normalized() ? Math.max(-1f, accessor.buffer().get(off) / 127f) : accessor.buffer().get(off);
            case 5122 -> accessor.normalized() ? Math.max(-1f, accessor.buffer().getShort(off) / 32767f) : accessor.buffer().getShort(off);
            case COMPONENT_UNSIGNED_BYTE, COMPONENT_UNSIGNED_SHORT -> readWeightComponent(accessor, index, component);
            default -> throw new IOException("Unsupported float accessor componentType: " + accessor.componentType());
        };
    }

    static int readUnsignedIntComponent(AccessorData accessor, int index, int component) throws IOException {
        int off = accessor.byteOffset() + index * accessor.byteStride() + component * accessor.componentSize();
        if (off < 0 || off + accessor.componentSize() > accessor.buffer().limit()) {
            throw new IOException("Index accessor read out of bounds");
        }
        return switch (accessor.componentType()) {
            case COMPONENT_UNSIGNED_INT -> accessor.buffer().getInt(off);
            case COMPONENT_UNSIGNED_SHORT -> accessor.buffer().getShort(off) & 0xFFFF;
            case COMPONENT_UNSIGNED_BYTE -> accessor.buffer().get(off) & 0xFF;
            default -> throw new IOException("Unsupported index componentType: " + accessor.componentType());
        };
    }

    static float readWeightComponent(AccessorData accessor, int index, int component) throws IOException {
        int off = accessor.byteOffset() + index * accessor.byteStride() + component * accessor.componentSize();
        if (off < 0 || off + accessor.componentSize() > accessor.buffer().limit()) {
            throw new IOException("Accessor read out of bounds");
        }
        return switch (accessor.componentType()) {
            case COMPONENT_FLOAT -> accessor.buffer().getFloat(off);
            case COMPONENT_UNSIGNED_BYTE -> {
                int v = accessor.buffer().get(off) & 0xFF;
                yield accessor.normalized() ? v / 255.0f : (float) v;
            }
            case COMPONENT_UNSIGNED_SHORT -> {
                int v = accessor.buffer().getShort(off) & 0xFFFF;
                yield accessor.normalized() ? v / 65535.0f : (float) v;
            }
            default -> throw new IOException("Unsupported WEIGHTS_0 componentType: " + accessor.componentType());
        };
    }

    static void copyFloatAttribute(
        MeshData mesh,
        AttributeSemantic semantic,
        int set,
        AccessorData accessor,
        int expectedComponents
    ) throws IOException {
        if (accessor.components() != expectedComponents) {
            throw new IOException(
                semantic + " accessor components mismatch: expected " + expectedComponents + " got " + accessor.components());
        }
        var view = mesh.attribute(semantic, set);
        for (int i = 0; i < accessor.count(); i++) {
            for (int c = 0; c < expectedComponents; c++) {
                view.setFloat(i, c, readFloatComponent(accessor, i, c));
            }
        }
    }

    static void copyJointAttribute(
        MeshData mesh,
        AccessorData accessor,
        Integer skinJointCount, int set
    ) throws IOException {
        if (accessor.components() != 4) {
            throw new IOException("JOINTS_0 accessor components mismatch: expected 4 got " + accessor.components());
        }
        var view = mesh.attribute(AttributeSemantic.JOINTS, set);
        for (int i = 0; i < accessor.count(); i++) {
            for (int c = 0; c < 4; c++) {
                int joint = readUnsignedIntComponent(accessor, i, c);
                if (skinJointCount != null && joint >= skinJointCount) {
                    throw new IOException(
                        "JOINTS_0 value out of range at vertex " + i + " component " + c
                            + ": " + joint + " (skin jointCount=" + skinJointCount + ")"
                    );
                }
                view.setInt(i, c, joint);
            }
        }
    }

    static void copyWeightsAttribute(MeshData mesh, AccessorData accessor, int set) throws IOException {
        if (accessor.components() != 4) {
            throw new IOException("WEIGHTS_0 accessor components mismatch: expected 4 got " + accessor.components());
        }
        var view = mesh.attribute(AttributeSemantic.WEIGHTS, set);
        for (int i = 0; i < accessor.count(); i++) {
            float w0 = readWeightComponent(accessor, i, 0);
            float w1 = readWeightComponent(accessor, i, 1);
            float w2 = readWeightComponent(accessor, i, 2);
            float w3 = readWeightComponent(accessor, i, 3);
            float sum = w0 + w1 + w2 + w3;
            if (sum > 1.0e-8f) {
                float inv = 1.0f / sum;
                w0 *= inv;
                w1 *= inv;
                w2 *= inv;
                w3 *= inv;
            } else {
                w0 = 1.0f;
                w1 = 0.0f;
                w2 = 0.0f;
                w3 = 0.0f;
            }
            view.setFloat(i, 0, w0);
            view.setFloat(i, 1, w1);
            view.setFloat(i, 2, w2);
            view.setFloat(i, 3, w3);
        }
    }

    static void ensureAccessorRangeFits(
        int bufferLength,
        int accessorByteOffset,
        int count,
        int stride,
        int packedStride
    ) throws IOException {
        if (count == 0) {
            if (accessorByteOffset > bufferLength) {
                throw new IOException("Accessor byteOffset is out of bounds");
            }
            return;
        }
        long lastOffset = (long) accessorByteOffset + (long) (count - 1) * stride;
        long requiredEnd = lastOffset + packedStride;
        if (requiredEnd > bufferLength) {
            throw new IOException("Accessor range is out of bounds");
        }
    }

    static int componentCount(String type) throws IOException {
        return switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> throw new IOException("Unsupported accessor type: " + type);
        };
    }

    static int componentSize(int componentType) throws IOException {
        return switch (componentType) {
            case 5120, COMPONENT_UNSIGNED_BYTE -> 1;
            case 5122, COMPONENT_UNSIGNED_SHORT -> 2;
            case COMPONENT_UNSIGNED_INT, COMPONENT_FLOAT -> 4;
            default -> throw new IOException("Unsupported accessor componentType: " + componentType);
        };
    }
}
