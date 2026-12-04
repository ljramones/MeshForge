package org.dynamisengine.meshforge.loader;

import java.util.Arrays;

/** Stages only the vertex components actually read from an input stream. */
final class FloatAccumulator {
    float[] data = new float[32];
    int size;

    void add(float value) {
        if (size == data.length) grow(Math.addExact(size, 1));
        data[size++] = value;
    }

    void add(float[] row) {
        int end = Math.addExact(size, row.length);
        if (end > data.length) grow(end);
        System.arraycopy(row, 0, data, size, row.length);
        size = end;
    }

    private void grow(int minimum) {
        int capacity = (int)Math.min(Integer.MAX_VALUE - 8L, 2L * data.length);
        data = Arrays.copyOf(data, Math.max(minimum, capacity));
    }
}
