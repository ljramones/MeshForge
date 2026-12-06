package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dynamisengine.meshforge.mgi.MgiChunkType.*;

/** MGI 2 cooked geometry. GPU streams use little-endian bytes, including packer alignment and padding. */
public final class MgiPackedMeshCodec {
    public static final String TYPE_ID = "mesh.mgi.v2";
    /** Owned GPU streams and model-space bounds, which may be absent for an empty mesh. */
    public record Decoded(PackedMesh mesh, Aabbf bounds) {}

    private MgiPackedMeshCodec() {}

    /** Writes a complete cooked mesh. A borrowed input need only stay valid during this call. */
    public static byte[] write(PackedMeshView mesh, Aabbf bounds) throws IOException {
        var chunks = new LinkedHashMap<MgiChunkType, ByteBuffer>();
        int width = mesh.indexType() == null ? 0 : mesh.indexType() == PackedMesh.IndexType.UINT16 ? 2 : 4;
        var descriptors = mesh.meshletDescriptorBufferOrNull();
        int descriptorStride = mesh.meshletDescriptorStrideBytes();
        var clusters = mesh.meshletsOrNull();
        if (clusters != null && descriptors == null) {
            descriptors = MeshletBuffers.packDescriptors(clusters, 4);
            descriptorStride = MeshletBuffers.descriptorStrideBytes(4);
        }
        var table = buffer(24);
        table.putInt(mesh.vertexCount()).putInt(mesh.layout().strideBytes()).putInt(width).putInt(mesh.indexCount())
            .putInt(mesh.submeshes().size()).putInt(descriptorStride);
        chunks.put(MESH_TABLE, table.flip());
        var layout = new ByteArrayOutputStream();
        for (var e : mesh.layout().entries().values()) {
            string(layout, e.key().semantic().name());
            MgiIo.writeIntLe(layout, e.key().setIndex());
            string(layout, e.format().name());
            MgiIo.writeIntLe(layout, e.offsetBytes());
        }
        chunks.put(ATTRIBUTE_SCHEMA, ByteBuffer.wrap(layout.toByteArray()));
        chunks.put(VERTEX_STREAMS, mesh.vertexBuffer());
        chunks.put(INDEX_DATA, width == 0 ? buffer(0) : mesh.indexBytes());
        var draws = new ByteArrayOutputStream();
        for (var range : mesh.submeshes()) {
            MgiIo.writeIntLe(draws, range.firstIndex());
            MgiIo.writeIntLe(draws, range.indexCount());
            switch (range.materialId()) {
                case null -> draws.write(0);
                case Integer slot -> { draws.write(1); MgiIo.writeIntLe(draws, slot); }
                case String name -> { draws.write(2); string(draws, name); }
                default -> throw new IOException("Unsupported cooked material ID: " + range.materialId().getClass());
            }
        }
        chunks.put(SUBMESH_TABLE, ByteBuffer.wrap(draws.toByteArray()));
        if (bounds == null) {
            require(mesh.vertexCount() == 0, "nonempty mesh requires bounds");
            chunks.put(BOUNDS, buffer(0));
        } else {
            var box = new MgiAabb(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ());
            chunks.put(BOUNDS, ByteBuffer.wrap(MgiStaticMeshWriter.encodeBounds(box)));
        }
        if (clusters != null) {
            chunks.put(MESHLET_DESCRIPTORS, descriptors);
            chunks.put(MESHLET_VERTEX_REMAP, MeshletBuffers.packVertices(clusters));
            chunks.put(MESHLET_TRIANGLES, MeshletBuffers.packTriangles(clusters));
        }
        var levels = mesh.lodLevels();
        if (!levels.isEmpty()) {
            require(width != 0, "LOD table requires an indexed base mesh");
            chunks.put(LOD_TABLE, MgiLodTable.encode(levels, mesh.submeshes(), mesh.vertexCount()));
        }
        return MgiWriter.writeChunks(levels.isEmpty() ? MgiVersion.V2_0 : MgiVersion.LOD_VERSION, chunks);
    }

    /** Reads a single owned packed mesh. The caller can release or modify the file bytes on return. */
    public static Decoded read(byte[] bytes) throws IOException {
        var file = new MgiReader().read(bytes);
        require(file.header().version().isCompatibleWith(MgiVersion.V2_0, MgiVersion.LOD_VERSION) && file.header().meshCount() == 1, "expected one cooked MGI 2 mesh");
        var chunks = new EnumMap<MgiChunkType, ByteBuffer>(MgiChunkType.class);
        for (var entry : file.chunks()) {
            var type = MgiChunkType.fromId(entry.type());
            if (type != null) chunks.put(type, ByteBuffer.wrap(bytes).slice((int)entry.offsetBytes(), (int)entry.lengthBytes()).order(ByteOrder.LITTLE_ENDIAN));
        }
        try {
            require(!chunks.containsKey(LOD_TABLE) || file.header().version().equals(MgiVersion.LOD_VERSION), "LOD chunk requires the LOD format version");
            return decode(chunks);
        } catch (IllegalArgumentException | IllegalStateException | BufferUnderflowException | IndexOutOfBoundsException ex) {
            throw new MgiValidationException("Invalid cooked geometry", ex);
        }
    }

    private static Decoded decode(Map<MgiChunkType, ByteBuffer> chunks) {
        var table = chunks.get(MESH_TABLE);
        require(table.remaining() == 24, "invalid cooked mesh table");
        int vertices = table.getInt(), stride = table.getInt(), width = table.getInt(), indices = table.getInt();
        int rangeCount = table.getInt(), descriptorStride = table.getInt();
        var vb = chunks.get(VERTEX_STREAMS);
        require(vertices >= 0 && stride > 0 && (long) vertices * stride == vb.remaining(), "invalid packed vertex length");
        var layout = layout(stride, chunks.get(ATTRIBUTE_SCHEMA));
        var ib = chunks.get(INDEX_DATA);
        require(width == 0 || width == 2 || width == 4, "invalid index width");
        require(indices >= 0 && (width != 0 || indices == 0)
            && (((long)indices * width + 3) & ~3L) == ib.remaining(), "invalid packed index length");
        for (int i = 0; i < indices; i++) {
            int value = indexAt(ib, width, i);
            require(value >= 0 && value < vertices, "index outside vertex stream");
        }
        var ranges = ranges(chunks.get(SUBMESH_TABLE), rangeCount, width == 0 ? vertices : indices);
        var bounds = bounds(chunks.get(BOUNDS), vertices);
        var descriptor = chunks.get(MESHLET_DESCRIPTORS);
        var meshlets = MgiPackedMeshlets.decode(descriptor, descriptorStride, chunks.get(MESHLET_VERTEX_REMAP),
            chunks.get(MESHLET_TRIANGLES), ranges, vertices, width, ib, indices);
        var index = width == 0 ? null : PackedMesh.IndexBufferView.takeOwnership(
            width == 2 ? PackedMesh.IndexType.UINT16 : PackedMesh.IndexType.UINT32, owned(ib), indices);
        require(!chunks.containsKey(LOD_TABLE) || width != 0, "LOD table requires an indexed base mesh");
        var levels = MgiLodTable.decode(chunks.get(LOD_TABLE), ranges, vertices);
        var mesh = PackedMesh.takeOwnership(layout, owned(vb), index, ranges, meshlets,
            descriptor == null ? null : owned(descriptor), descriptorStride, levels);
        return new Decoded(mesh, bounds);
    }

    private static Aabbf bounds(ByteBuffer data, int vertices) {
        if (!data.hasRemaining() && vertices == 0) return null;
        require(data.remaining() == 24, "invalid model bounds");
        var box = new MgiAabb(data.getFloat(), data.getFloat(), data.getFloat(), data.getFloat(), data.getFloat(), data.getFloat());
        return new Aabbf(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    private static VertexLayout layout(int stride, ByteBuffer in) {
        var entries = new LinkedHashMap<AttributeKey, VertexLayout.Entry>();
        while (in.hasRemaining()) {
            var key = new AttributeKey(AttributeSemantic.valueOf(string(in)), in.getInt());
            var format = VertexFormat.valueOf(string(in));
            int offset = in.getInt();
            require(offset >= 0 && offset <= stride - format.bytesPerVertex(), "attribute outside stride");
            require(entries.put(key, new VertexLayout.Entry(key, format, offset)) == null, "duplicate attribute");
        }
        require(!entries.isEmpty(), "missing vertex attributes");
        return new VertexLayout(stride, entries);
    }

    private static List<PackedMesh.SubmeshRange> ranges(ByteBuffer in, int count, int limit) {
        MgiSizes.requireFits("draw count", count, 9, in.remaining());
        var ranges = new ArrayList<PackedMesh.SubmeshRange>(count);
        for (int i = 0; i < count; i++) {
            int first = in.getInt(), length = in.getInt();
            require(first >= 0 && length >= 0 && (long)first + length <= limit, "draw outside geometry");
            Object material = switch (in.get()) {
                case 0 -> null;
                case 1 -> in.getInt();
                case 2 -> string(in);
                default -> throw new MgiValidationException("Unknown cooked material ID type");
            };
            ranges.add(new PackedMesh.SubmeshRange(first, length, material));
        }
        require(!in.hasRemaining(), "trailing submesh data");
        return ranges;
    }

    private static void string(ByteArrayOutputStream out, String text) throws IOException {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        MgiIo.writeIntLe(out, utf8.length);
        out.write(utf8);
    }

    private static String string(ByteBuffer in) {
        int length = in.getInt();
        MgiSizes.requireFits("string length", length, 1, in.remaining());
        try {
            String value = StandardCharsets.UTF_8.newDecoder().decode(in.slice(in.position(), length)).toString();
            in.position(in.position() + length);
            return value;
        } catch (CharacterCodingException e) {
            throw new MgiValidationException("Invalid cooked UTF-8", e);
        }
    }

    static int indexAt(ByteBuffer ib, int width, int i) {
        return width == 2 ? Short.toUnsignedInt(ib.getShort(i * 2)) : ib.getInt(i * 4);
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new MgiValidationException(message);
    }

    private static ByteBuffer owned(ByteBuffer data) {
        return ByteBuffer.allocateDirect(data.remaining()).order(ByteOrder.LITTLE_ENDIAN).put(data.duplicate()).flip();
    }

    private static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }
}
