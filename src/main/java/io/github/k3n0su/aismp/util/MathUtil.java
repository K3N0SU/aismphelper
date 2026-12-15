package io.github.k3n0su.aismp.util;

public final class MathUtil {

    private MathUtil() {
    }

    public static double clamp(double v, double min, double max) {
        return v < min ? min : (v > max ? max : v);
    }

    public static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    public static float wrapDegrees(float deg) {
        float d = deg % 360.0f;
        if (d >= 180.0f) {
            d -= 360.0f;
        }
        if (d < -180.0f) {
            d += 360.0f;
        }
        return d;
    }

    public static float angleDelta(float a, float b) {
        return Math.abs(wrapDegrees(a - b));
    }

    public static double hypot2d(double dx, double dz) {
        return Math.sqrt(dx * dx + dz * dz);
    }

    public static long gcd(long a, long b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            long t = b;
            b = a % b;
            a = t;
        }
        return a;
    }

    public static long rotationGcd(float[] deltas, int count) {
        long g = 0;
        for (int i = 0; i < count; i++) {
            float d = Math.abs(deltas[i]);
            if (d < 1.0e-4f) {
                continue;
            }
            long scaled = Math.round(d * 1_000_000.0);
            g = (g == 0) ? scaled : gcd(g, scaled);
            if (g <= 1) {
                break;
            }
        }
        return g;
    }

    public static double round(double value, int places) {
        if (!Double.isFinite(value)) {
            return value;
        }
        double factor = Math.pow(10, places);
        return Math.round(value * factor) / factor;
    }

    public static double linearFitR2(double[] y) {
        int n = y.length;
        if (n < 3) {
            return 0.0;
        }
        double sumX = 0, sumY = 0, sumXX = 0, sumXY = 0;
        for (int i = 0; i < n; i++) {
            sumX += i;
            sumY += y[i];
            sumXX += (double) i * i;
            sumXY += (double) i * y[i];
        }
        double denomX = n * sumXX - sumX * sumX;
        if (denomX == 0.0) {
            return 0.0;
        }
        double slope = (n * sumXY - sumX * sumY) / denomX;
        double intercept = (sumY - slope * sumX) / n;

        double meanY = sumY / n;
        double ssTot = 0, ssRes = 0;
        for (int i = 0; i < n; i++) {
            double predicted = slope * i + intercept;
            double dt = y[i] - meanY;
            double dr = y[i] - predicted;
            ssTot += dt * dt;
            ssRes += dr * dr;
        }
        if (ssTot == 0.0) {
            return 0.0;
        }
        return clamp(1.0 - ssRes / ssTot, 0.0, 1.0);
    }

    public static double headingDegrees(double dx, double dz) {
        double deg = Math.toDegrees(Math.atan2(dz, dx));
        return deg < 0 ? deg + 360.0 : deg;
    }

    public static double safeDiv(double numerator, double denominator, double fallback) {
        if (denominator == 0.0 || !Double.isFinite(denominator)) {
            return fallback;
        }
        double r = numerator / denominator;
        return Double.isFinite(r) ? r : fallback;
    }
}
