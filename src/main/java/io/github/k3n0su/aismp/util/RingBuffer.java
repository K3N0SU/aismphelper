package io.github.k3n0su.aismp.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RingBuffer<T> {

    private final Object[] data;
    private final int capacity;
    private int head;
    private int size;

    public RingBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0, got " + capacity);
        }
        this.capacity = capacity;
        this.data = new Object[capacity];
    }

    public void add(T value) {
        data[head] = value;
        head = (head + 1) % capacity;
        if (size < capacity) {
            size++;
        }
    }

    @SuppressWarnings("unchecked")
    public T recent(int i) {
        if (i < 0 || i >= size) {
            throw new IndexOutOfBoundsException("recent(" + i + ") with size " + size);
        }
        return (T) data[(head - 1 - i + capacity) % capacity];
    }

    public T newest() {
        return size == 0 ? null : recent(0);
    }

    public int size() {
        return size;
    }

    public int capacity() {
        return capacity;
    }

    public boolean isFull() {
        return size == capacity;
    }

    @SuppressWarnings("unchecked")
    public List<T> toListOldestFirst() {
        List<T> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            out.add((T) data[(head - size + i + capacity) % capacity]);
        }
        return Collections.unmodifiableList(out);
    }

    public void clear() {
        for (int i = 0; i < capacity; i++) {
            data[i] = null;
        }
        head = 0;
        size = 0;
    }
}
