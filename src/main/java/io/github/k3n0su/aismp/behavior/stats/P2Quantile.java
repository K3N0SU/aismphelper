package io.github.k3n0su.aismp.behavior.stats;

public final class P2Quantile {

    private final double target;

    private final double[] heights = new double[5];

    private final double[] positions = new double[5];

    private final double[] desired = new double[5];

    private final double[] increments = new double[5];

    private long count;

    public P2Quantile(double target) {
        if (!(target > 0.0 && target < 1.0)) {
            throw new IllegalArgumentException("quantile must be strictly between 0 and 1, got " + target);
        }
        this.target = target;
        this.increments[0] = 0.0;
        this.increments[1] = target / 2.0;
        this.increments[2] = target;
        this.increments[3] = (1.0 + target) / 2.0;
        this.increments[4] = 1.0;
    }

    public P2Quantile(double target, long count, double[] heights, double[] positions,
                      double[] desired) {
        this(target);
        this.count = count;
        if (heights != null && heights.length == 5) {
            System.arraycopy(heights, 0, this.heights, 0, 5);
        }
        if (positions != null && positions.length == 5) {
            System.arraycopy(positions, 0, this.positions, 0, 5);
        }
        if (desired != null && desired.length == 5) {
            System.arraycopy(desired, 0, this.desired, 0, 5);
        }
    }

    public void add(double value) {
        if (!Double.isFinite(value)) {
            return;
        }

        if (count < 5) {
            heights[(int) count] = value;
            count++;
            if (count == 5) {
                java.util.Arrays.sort(heights);
                for (int i = 0; i < 5; i++) {
                    positions[i] = i + 1;
                    desired[i] = 1.0 + increments[i] * 4.0;
                }
            }
            return;
        }

        int k;
        if (value < heights[0]) {
            heights[0] = value;
            k = 0;
        } else if (value >= heights[4]) {
            heights[4] = value;
            k = 3;
        } else {
            k = 0;
            for (int i = 1; i < 5; i++) {
                if (value < heights[i]) {
                    k = i - 1;
                    break;
                }
            }
        }

        for (int i = k + 1; i < 5; i++) {
            positions[i]++;
        }
        for (int i = 0; i < 5; i++) {
            desired[i] += increments[i];
        }
        count++;

        adjustMarkers();
    }

    private void adjustMarkers() {
        for (int i = 1; i <= 3; i++) {
            double gap = desired[i] - positions[i];
            double below = positions[i] - positions[i - 1];
            double above = positions[i + 1] - positions[i];

            if ((gap >= 1.0 && above > 1.0) || (gap <= -1.0 && below < -1.0)) {
                int direction = gap >= 0 ? 1 : -1;

                double parabolic = parabolic(i, direction);
                if (heights[i - 1] < parabolic && parabolic < heights[i + 1]) {
                    heights[i] = parabolic;
                } else {
                    heights[i] = linear(i, direction);
                }
                positions[i] += direction;
            }
        }
    }

    private double parabolic(int i, int direction) {
        double pPrev = positions[i - 1];
        double pCurr = positions[i];
        double pNext = positions[i + 1];
        double hPrev = heights[i - 1];
        double hCurr = heights[i];
        double hNext = heights[i + 1];

        return hCurr + direction / (pNext - pPrev)
                * ((pCurr - pPrev + direction) * (hNext - hCurr) / (pNext - pCurr)
                + (pNext - pCurr - direction) * (hCurr - hPrev) / (pCurr - pPrev));
    }

    private double linear(int i, int direction) {
        int neighbour = i + direction;
        return heights[i] + direction * (heights[neighbour] - heights[i])
                / (positions[neighbour] - positions[i]);
    }

    public double estimate() {
        if (count == 0) {
            return 0.0;
        }
        if (count < 5) {
            double[] partial = java.util.Arrays.copyOf(heights, (int) count);
            java.util.Arrays.sort(partial);
            return partial[Math.min(partial.length - 1, (int) (target * partial.length))];
        }
        return heights[2];
    }

    public double target() {
        return target;
    }

    public long count() {
        return count;
    }

    public boolean isReliable() {
        return count >= 50;
    }

    public Snapshot snapshot() {
        return new Snapshot(target, count,
                heights.clone(), positions.clone(), desired.clone());
    }

    public static P2Quantile restore(Snapshot snapshot) {
        return new P2Quantile(snapshot.target(), snapshot.count(),
                snapshot.heights(), snapshot.positions(), snapshot.desired());
    }

    public record Snapshot(double target, long count, double[] heights, double[] positions,
                           double[] desired) {
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "p%.0f=%.4f (n=%d)",
                target * 100, estimate(), count);
    }
}
