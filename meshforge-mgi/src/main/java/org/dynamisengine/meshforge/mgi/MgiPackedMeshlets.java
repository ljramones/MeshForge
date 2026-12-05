package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.bounds.MeshletCullBounds;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import static org.dynamisengine.meshforge.mgi.MgiPackedMeshCodec.require;

/** Rehydrates the CPU meshlet view from the GPU descriptor, vertex remap and local triangle streams. */
final class MgiPackedMeshlets {
    private MgiPackedMeshlets() {}

    static MeshletBufferView decode(ByteBuffer descriptors, int stride, ByteBuffer remap, ByteBuffer triangles,
                                    List<PackedMesh.SubmeshRange> ranges, int vertexCount, int width, ByteBuffer indices, int indexCount) {
        if (descriptors == null) {
            require(stride == 0 && remap == null && triangles == null, "incomplete meshlet streams");
            return null;
        }
        require(stride >= MeshletBuffers.RAW_DESCRIPTOR_BYTES && descriptors.remaining() % stride == 0
            && remap != null && remap.remaining() % 4 == 0 && triangles != null, "invalid meshlet streams");
        var result = new ArrayList<Meshlet>();
        var vertices = remap.asIntBuffer();
        for (int offset = 0; offset < descriptors.limit(); offset += stride) {
            var d = descriptors.slice(offset, stride).order(descriptors.order());
            int firstTri = d.getInt(), nTris = d.getInt(), first = d.getInt(), nIndices = d.getInt();
            int nVerts = d.getInt(), owner = d.getInt(), vOffset = d.getInt(), tOffset = d.getInt();
            require(width > 0 && first >= 0 && first == 3L * firstTri && nIndices == 3L * nTris && nTris > 0
                && (long)first + nIndices <= indexCount && owner >= 0 && owner < ranges.size(), "invalid meshlet draw");
            var range = ranges.get(owner);
            require(first >= range.firstIndex() && (long)first + nIndices <= (long)range.firstIndex() + range.indexCount(),
                "meshlet crosses material range");
            require(nVerts > 0 && nVerts <= 256 && vOffset == vertices.position() && nVerts <= vertices.remaining()
                && tOffset == triangles.position() && nIndices <= triangles.remaining(), "invalid meshlet topology offsets");
            var box = new MgiAabb(d.getFloat(), d.getFloat(), d.getFloat(), d.getFloat(), d.getFloat(), d.getFloat());
            var cull = MeshletCullBounds.read(d.asFloatBuffer());
            int[] globals = new int[nVerts];
            vertices.get(globals);
            for (int global : globals) require(global >= 0 && global < vertexCount, "invalid meshlet remap");
            byte[] locals = new byte[nIndices];
            triangles.get(locals);
            for (int i = 0; i < nIndices; i++) {
                int local = Byte.toUnsignedInt(locals[i]);
                require(local < nVerts && globals[local] == MgiPackedMeshCodec.indexAt(indices, width, first + i),
                    "meshlet triangle differs from index stream");
            }
            result.add(new Meshlet(firstTri, nTris, first, nIndices, nVerts,
                new Aabbf(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()), owner, cull, globals, locals));
        }
        require(!vertices.hasRemaining() && !triangles.hasRemaining(), "trailing meshlet topology");
        return MeshletBufferView.of(result);
    }
}
