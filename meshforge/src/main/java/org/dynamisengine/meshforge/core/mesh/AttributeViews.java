package org.dynamisengine.meshforge.core.mesh;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.*;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.VertexFormat;

final class FloatAttributeView extends AttributeStorage {
    FloatAttributeView(AttributeKey key, VertexFormat format, int vertexCount, MemorySegment data) {
        super(key, format, vertexCount, data);
    }

    @Override
    public float getFloat(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return data.getAtIndex(JAVA_FLOAT, off);
    }

    @Override
    public void setFloat(int vertexIndex, int component, float value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_FLOAT, off, value);
    }

    @Override
    public int getInt(int vertexIndex, int component) {
        return (int) getFloat(vertexIndex, component);
    }

    @Override
    public void setInt(int vertexIndex, int component, int value) {
        setFloat(vertexIndex, component, value);
    }

    @Override
    public float[] rawFloatArrayOrNull() {
        return (float[]) data.heapBase().orElseThrow();
    }
}

final class IntAttributeView extends AttributeStorage {
    IntAttributeView(AttributeKey key, VertexFormat format, int vertexCount, MemorySegment data) {
        super(key, format, vertexCount, data);
    }

    @Override
    public float getFloat(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return data.getAtIndex(JAVA_INT, off);
    }

    @Override
    public void setFloat(int vertexIndex, int component, float value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_INT, off, (int) value);
    }

    @Override
    public int getInt(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return data.getAtIndex(JAVA_INT, off);
    }

    @Override
    public void setInt(int vertexIndex, int component, int value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_INT, off, value);
    }

    @Override
    public int[] rawIntArrayOrNull() {
        return (int[]) data.heapBase().orElseThrow();
    }
}

final class ShortAttributeView extends AttributeStorage {
    ShortAttributeView(AttributeKey key, VertexFormat format, int vertexCount, MemorySegment data) {
        super(key, format, vertexCount, data);
    }

    @Override
    public float getFloat(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return switch (format) {
            case F16x2 -> Float.float16ToFloat(data.getAtIndex(JAVA_SHORT, off));
            case UNORM16x2 -> Short.toUnsignedInt(data.getAtIndex(JAVA_SHORT, off)) / 65535f;
            case U16x4 -> Short.toUnsignedInt(data.getAtIndex(JAVA_SHORT, off));
            default -> data.getAtIndex(JAVA_SHORT, off);
        };
    }

    @Override
    public void setFloat(int vertexIndex, int component, float value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_SHORT, off, switch (format) {
            case F16x2 -> Float.floatToFloat16(value);
            case UNORM16x2 -> (short) Math.round(Math.clamp(value, 0f, 1f) * 65535f);
            default -> (short) value;
        });
    }

    @Override
    public int getInt(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return format == VertexFormat.U16x4 || format == VertexFormat.UNORM16x2
            ? Short.toUnsignedInt(data.getAtIndex(JAVA_SHORT, off)) : data.getAtIndex(JAVA_SHORT, off);
    }

    @Override
    public void setInt(int vertexIndex, int component, int value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_SHORT, off, (short) value);
    }
}

final class ByteAttributeView extends AttributeStorage {
    ByteAttributeView(AttributeKey key, VertexFormat format, int vertexCount, MemorySegment data) {
        super(key, format, vertexCount, data);
    }

    @Override
    public float getFloat(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return format == VertexFormat.U8x4 ? Byte.toUnsignedInt(data.getAtIndex(JAVA_BYTE, off)) : data.getAtIndex(JAVA_BYTE, off);
    }

    @Override
    public void setFloat(int vertexIndex, int component, float value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_BYTE, off, (byte) value);
    }

    @Override
    public int getInt(int vertexIndex, int component) {
        long off = offset(vertexIndex, component);
        return format == VertexFormat.U8x4 ? Byte.toUnsignedInt(data.getAtIndex(JAVA_BYTE, off)) : data.getAtIndex(JAVA_BYTE, off);
    }

    @Override
    public void setInt(int vertexIndex, int component, int value) {
        long off = offset(vertexIndex, component);
        data.setAtIndex(JAVA_BYTE, off, (byte) value);
    }
}
