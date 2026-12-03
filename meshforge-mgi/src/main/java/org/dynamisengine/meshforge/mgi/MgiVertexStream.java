package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/** A tightly packed little-endian four-component attribute in MGI 1.1. */
public record MgiVertexStream(AttributeSemantic semantic, VertexFormat format, ByteBuffer data) {
    public MgiVertexStream {
        semanticId(semantic);
        typeId(format);
        Objects.requireNonNull(data);
        data = data.slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
        if (data.remaining() % format.bytesPerVertex() != 0) {
            throw new IllegalArgumentException("Incomplete vertex attribute");
        }
    }

    @Override
    public ByteBuffer data() {
        return data.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    }

    static int semanticId(AttributeSemantic semantic) {
        return switch (semantic) {
            case TANGENT -> 4;
            case JOINTS -> 5;
            case WEIGHTS -> 6;
            case COLOR -> 7;
            default -> throw new IllegalArgumentException("Unsupported MGI attribute " + semantic);
        };
    }

    static AttributeSemantic semantic(int id) {
        return switch (id) {
            case 4 -> AttributeSemantic.TANGENT;
            case 5 -> AttributeSemantic.JOINTS;
            case 6 -> AttributeSemantic.WEIGHTS;
            case 7 -> AttributeSemantic.COLOR;
            default -> throw new MgiValidationException("Unknown attribute semantic " + id);
        };
    }

    static int typeId(VertexFormat format) {
        return switch (format) {
            case F32x4 -> 1;
            case U16x4 -> 2;
            case U8x4 -> 3;
            case I32x4 -> 4;
            case UNORM8x4 -> 5;
            default -> throw new IllegalArgumentException("Unsupported MGI attribute format " + format);
        };
    }

    static VertexFormat format(int type) {
        return switch (type) {
            case 1 -> VertexFormat.F32x4;
            case 2 -> VertexFormat.U16x4;
            case 3 -> VertexFormat.U8x4;
            case 4 -> VertexFormat.I32x4;
            case 5 -> VertexFormat.UNORM8x4;
            default -> throw new MgiValidationException("Unknown component type " + type);
        };
    }

    static MgiVertexStream from(VertexAttributeView view) {
        VertexFormat format = view.format();
        typeId(format);
        ByteBuffer bytes = ByteBuffer.allocate(Math.multiplyExact(view.vertexCount(), format.bytesPerVertex()))
            .order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < view.vertexCount(); i++) {
            for (int c = 0; c < 4; c++) {
                switch (format) {
                    case F32x4 -> bytes.putFloat(view.getFloat(i, c));
                    case U16x4 -> bytes.putShort((short) view.getInt(i, c));
                    case U8x4, UNORM8x4 -> bytes.put((byte) view.getInt(i, c));
                    case I32x4 -> bytes.putInt(view.getInt(i, c));
                    default -> throw new AssertionError(format);
                }
            }
        }
        return new MgiVertexStream(view.key().semantic(), format, bytes.flip());
    }

    void copyTo(VertexAttributeView view) {
        ByteBuffer bytes = data();
        for (int i = 0; i < view.vertexCount(); i++) {
            for (int c = 0; c < 4; c++) {
                switch (format) {
                    case F32x4 -> view.setFloat(i, c, bytes.getFloat());
                    case U16x4 -> view.setInt(i, c, Short.toUnsignedInt(bytes.getShort()));
                    case U8x4, UNORM8x4 -> view.setInt(i, c, Byte.toUnsignedInt(bytes.get()));
                    case I32x4 -> view.setInt(i, c, bytes.getInt());
                    default -> throw new AssertionError(format);
                }
            }
        }
    }
}
