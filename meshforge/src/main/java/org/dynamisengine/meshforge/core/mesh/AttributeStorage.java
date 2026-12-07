package org.dynamisengine.meshforge.core.mesh;

import java.lang.foreign.MemorySegment;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;

/** Mutable, contiguous component storage in native byte order. */
sealed abstract class AttributeStorage implements VertexAttributeView
        permits FloatAttributeView, IntAttributeView, ShortAttributeView, ByteAttributeView {
    private final AttributeKey key;
    final VertexFormat format;
    final int vertexCount;
    final int components;
    final MemorySegment data;

    AttributeStorage(AttributeKey key, VertexFormat format, int vertexCount, MemorySegment data) {
        this.key = key;
        this.format = format;
        this.vertexCount = vertexCount;
        this.components = format.components();
        this.data = data;
    }

    @Override public final AttributeKey key() { return key; }
    @Override public final VertexFormat format() { return format; }
    @Override public final int vertexCount() { return vertexCount; }
    @Override public final MemorySegment segment() { return data; }

    final long offset(int vertex, int component) {
        if (vertex < 0 || vertex >= vertexCount) throw new IndexOutOfBoundsException("vertexIndex " + vertex);
        if (component < 0 || component >= components) throw new IndexOutOfBoundsException("component " + component);
        return (long) vertex * components + component;
    }

    final void copyInto(AttributeStorage target) {
        target.data.copyFrom(data);
    }

    static AttributeStorage allocate(AttributeKey key, VertexFormat format, int vertexCount) {
        int count = Math.multiplyExact(vertexCount, format.components());
        return switch (format.kind()) {
            case FLOAT -> new FloatAttributeView(key, format, vertexCount, MemorySegment.ofArray(new float[count]));
            case INT -> new IntAttributeView(key, format, vertexCount, MemorySegment.ofArray(new int[count]));
            case SHORT -> new ShortAttributeView(key, format, vertexCount, MemorySegment.ofArray(new short[count]));
            case BYTE -> new ByteAttributeView(key, format, vertexCount, MemorySegment.ofArray(new byte[count]));
        };
    }
}
