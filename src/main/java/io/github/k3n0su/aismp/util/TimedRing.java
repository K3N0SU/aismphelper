package io.github.k3n0su.aismp.util;

public final class TimedRing {

    private final double[] values;
    private final long[] times;
    private final int capacity;
    private int head;
    private int size;

    public TimedRing(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0, got " + capacity);
        }
        this.capacity = capacity;
        this.values = new double[capacity];
        this.times = new long[capacity];
    }

    public void add(double value, long time) {
        values[head] = value;
        times[head] = time;
        head = (head + 1) % capacity;
        if (size < capacity) {
            size++;
        }
    }

    public int size() {
        return size;
    }

    public int capacity() {
        return capacity;
    }

    public int countWithin(long now, long windowMs) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            int idx = (head - 1 - i + capacity) % capacity;
            if (now - times[idx] <= windowMs) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }

    public double[] within(long now, long windowMs) {
        int n = countWithin(now, windowMs);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = values[(head - n + i + capacity) % capacity];
        }
        return out;
    }

    public long newestTime() {
        if (size == 0) {
            return Long.MIN_VALUE;
        }
        return times[(head - 1 + capacity) % capacity];
    }

    public void clear() {
        head = 0;
        size = 0;
    }
}
