package org.dynamisengine.meshforge.mgi;

import java.util.TreeMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

final class MgiMaterialNames {
    private MgiMaterialNames() {}

    static byte[] encode(Map<Integer, String> names) {
        var strings = new TreeMap<Integer, byte[]>();
        int size = Integer.BYTES;
        for (var entry : names.entrySet()) {
            byte[] utf8 = entry.getValue().getBytes(StandardCharsets.UTF_8);
            size = Math.addExact(size, Math.addExact(8, utf8.length));
            strings.put(entry.getKey(), utf8);
        }
        ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).putInt(names.size());
        strings.forEach((slot, utf8) -> b.putInt(slot).putInt(utf8.length).put(utf8));
        return b.array();
    }

    static Map<Integer, String> decode(byte[] bytes, MgiChunkEntry entry) {
        if (entry == null) return Map.of();
        var b = ByteBuffer.wrap(bytes, (int) entry.offsetBytes(), (int) entry.lengthBytes()).order(ByteOrder.LITTLE_ENDIAN);
        var names = new LinkedHashMap<Integer, String>();
        int count = b.getInt();
        MgiSizes.requireFits("material name count", count, 8, b.remaining());
        for (int i = 0; i < count; i++) {
            int slot = b.getInt();
            int length = b.getInt();
            MgiSizes.requireFits("material name length", length, 1, b.remaining());
            try {
                var name = StandardCharsets.UTF_8.newDecoder().decode(b.slice(b.position(), length)).toString();
                if (slot < 0 || names.put(slot, name) != null) throw new MgiValidationException("Invalid material slot");
            } catch (CharacterCodingException ex) {
                throw new MgiValidationException("Invalid UTF-8 material name", ex);
            }
            b.position(b.position() + length);
        }
        if (b.hasRemaining()) throw new MgiValidationException("Trailing material names");
        return names;
    }
}
