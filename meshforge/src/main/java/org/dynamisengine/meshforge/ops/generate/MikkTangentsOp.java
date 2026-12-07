/*
 *  Copyright (C) 2011 by Morten S. Mikkelsen
 *
 *  This software is provided 'as-is', without any express or implied
 *  warranty.  In no event will the authors be held liable for any damages
 *  arising from the use of this software.
 *
 *  Permission is granted to anyone to use this software for any purpose,
 *  including commercial applications, and to alter it and redistribute it
 *  freely, subject to the following restrictions:
 *
 *  1. The origin of this software must not be misrepresented; you must not
 *     claim that you wrote the original software. If you use this software
 *     in a product, an acknowledgment in the product documentation would be
 *     appreciated but is not required.
 *  2. Altered source versions must be plainly marked as such, and must not be
 *     misrepresented as being the original software.
 *  3. This notice may not be removed or altered from any source distribution.
 */
/* Altered Java implementation for MeshForge triangle lists. */
package org.dynamisengine.meshforge.ops.generate;

import java.util.Arrays;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** MikkTSpace basic tangent and handedness, with splits numbered in source corner order. */
public final class MikkTangentsOp implements MeshOp {
    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.topology() != Topology.TRIANGLES) throw new IllegalArgumentException("MikkTSpace requires triangles");
        if (mesh.has(TANGENT, 0) && mesh.attribute(TANGENT, 0).format() != VertexFormat.F32x4)
            throw new IllegalStateException("TANGENT[0] must be F32x4");
        var pass = new MikkTSpace(mesh, context.executor());
        float[] frames = pass.generate();
        return indexFrames(mesh, frames);
    }

    private static MeshData indexFrames(MeshData mesh, float[] frames) {
        int count = mesh.vertexCount();
        int[] indices = mesh.indicesOrNull();
        int[] first = new int[count], links = null, originals = null, remapped = null, splitCorners = null;
        int splits = 0;
        // Lists contain only the distinct frames used by the same source vertex.
        for (int corner = 0; corner < frames.length / 4; corner++) {
            int v = indices == null ? corner : indices[corner];
            if (first[v] == 0) {
                first[v] = corner + 1;
                continue;
            }
            int entry = first[v] - 1;
            if (equal(frames, corner, entry)) continue;
            if (remapped == null) {
                remapped = indices.clone();
                links = new int[indices.length];
                originals = new int[16];
                splitCorners = new int[16];
            }
            while (links[entry] != 0 && !equal(frames, corner, entry)) entry = links[entry] - 1;
            if (equal(frames, corner, entry)) {
                remapped[corner] = remapped[entry];
            } else {
                links[entry] = corner + 1;
                if (splits == originals.length) {
                    originals = Arrays.copyOf(originals, splits * 2);
                    splitCorners = Arrays.copyOf(splitCorners, splits * 2);
                }
                remapped[corner] = Math.addExact(count, splits);
                splitCorners[splits] = corner;
                originals[splits++] = v;
            }
        }
        if (splits != 0) mesh = CornerGroups.duplicateVertices(mesh, remapped, Arrays.copyOf(originals, splits));
        var tangent = mesh.has(TANGENT, 0) ? mesh.attribute(TANGENT, 0) : mesh.addAttribute(TANGENT, 0, VertexFormat.F32x4);
        float[] output = tangent.rawFloatArrayOrNull();
        for (int v = 0; v < count; v++) {
            if (first[v] != 0) System.arraycopy(frames, (first[v]-1)*4, output, v*4, 4);
            else tangent.set4f(v, 1, 0, 0, 1);
        }
        for (int s = 0; s < splits; s++) System.arraycopy(frames, splitCorners[s]*4, output, (count+s)*4, 4);
        return mesh;
    }

    private static boolean equal(float[] frames, int a, int b) {
        return Arrays.equals(frames, a*4, a*4+4, frames, b*4, b*4+4);
    }
}
