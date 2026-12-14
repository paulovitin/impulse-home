package com.havalh6.viewer;

import java.util.Locale;

/** Recorded time and distance samples used by the AGORA graphs. */
final class NativePanelEnergyChart {
    private NativePanelEnergyChart() {}
    static final String SPAN_KEY = "h6_energy_chart_span";
    static final String DENSITY_KEY = "h6_energy_chart_density";
    static final long MIN_INTERVAL_MS = 900;
    static final long GAP_MS = 3000;
    private static final int[] STEPS = {1, 2, 5, 10, 20, 25, 50, 100, 200, 500};
    static final int ENGINE_UNKNOWN = 0, ELECTRIC = 1, ENGINE_RUNNING = 2;

    enum Span {
        M10("10m", "10 min", 600_000, false), M30("30m", "30 min", 1_800_000, false),
        M60("60m", "60 min", 3_600_000, false), KM10("10km", "10 km", 10, true),
        KM50("50km", "50 km", 50, true), KM100("100km", "100 km", 100, true);

        final String key, label, title;
        final double size;
        final boolean distance;
        Span(String key, String label, double size, boolean distance) {
            this.key = key; this.label = label; this.size = size; this.distance = distance;
            title = "ÚLTIMOS " + label.toUpperCase(Locale.ROOT);
        }
        static Span parse(String raw, boolean wide) {
            for (Span span : values()) if (span.key.equals(raw)) return span;
            return wide ? M60 : M10;
        }
    }

    enum Density {
        SMOOTH("low", "Suave", 40), NORMAL("mid", "Normal", 120), DETAIL("high", "Detalhado", 0);

        final String key, label;
        final int points;
        Density(String key, String label, int points) {
            this.key = key; this.label = label; this.points = points;
        }
        static Density parse(String raw) {
            for (Density density : values()) if (density.key.equals(raw)) return density;
            return DETAIL;
        }
    }

    static final class Samples {
        private final long[] time;
        private final double[] distance;
        private final float[] power, fuel, speed;
        private final byte[] engine;
        private int head, count;
        private long last;
        private double km;

        Samples(int capacity) {
            time = new long[capacity];
            distance = new double[capacity];
            power = new float[capacity];
            fuel = new float[capacity];
            speed = new float[capacity];
            engine = new byte[capacity];
        }

        boolean append(long now, double speed, double kw, double litresPer100) {
            return append(now, speed, kw, litresPer100, ENGINE_UNKNOWN);
        }

        boolean append(long now, double speed, double kw, double litresPer100, int engine) {
            if (count != 0 && now - last < MIN_INTERVAL_MS) return false;
            if (count != 0 && now - last <= GAP_MS && speed > 0 && NativePanelData.finite(speed)) {
                km += speed * (now - last) / 3_600_000;
            }
            time[head] = now;
            distance[head] = km;
            power[head] = (float) kw;
            fuel[head] = (float) litresPer100;
            this.speed[head] = (float) speed;
            this.engine[head] = (byte) engine;
            last = now;
            head = (head + 1) % time.length;
            count = Math.min(count + 1, time.length);
            return true;
        }

        int windowCapacity(Span span, Density density) {
            if (density.points != 0) return density.points + 2;
            // Time windows exclude the left edge. A stationary car can put the
            // entire history inside a distance window, even at the same km.
            if (span.distance) return time.length;
            return Math.min(time.length, (int) Math.ceil(span.size / MIN_INTERVAL_MS));
        }

        void collect(Window output, Span span, Density density, long now) {
            output.reset();
            double right = span.distance ? km : now;
            double left = right - span.size;
            // Both axes are nondecreasing in chronological ring order.
            int start = 0, end = count;
            while (start < end) {
                int mid = (start + end) >>> 1;
                int slot = index(mid);
                if ((span.distance ? distance[slot] : time[slot]) <= left) start = mid + 1;
                else end = mid;
            }
            for (int i = start; i < count; i++) {
                int slot = index(i);
                double at = span.distance ? distance[slot] : time[slot];
                if (at > right) continue;
                output.sample(at, time[slot], power[slot], fuel[slot], speed[slot], engine[slot], left, span, density);
            }
            output.finish();
        }

        private int index(int chronological) { return (head + time.length - count + chronological) % time.length; }
    }

    static final class Scale {
        int high, low, fuelTop;

        void fit(double minKw, double maxKw, double maxFuel) {
            for (int step : STEPS) {
                high = Math.max(step, (int) Math.ceil(Math.max(1, maxKw) / step) * step);
                low = minKw < -.5 ? Math.min(-step, (int) Math.floor(minKw / step) * step) : 0;
                if ((high - low) / step <= 5) break;
            }
            double half = Math.max(1, maxFuel / 2);
            fuelTop = 2000;
            for (int step : STEPS) if (half <= step) {
                fuelTop = Math.max(5, step * 2);
                break;
            }
        }

        float powerY(double power, float top, float bottom) {
            return top + (float) NativePanelData.clamp((high - power) / (high - low), 0, 1) * (bottom - top);
        }

        float bandY(float power, boolean drive, float top, float bottom, float zero) {
            // Both filled curves share the same precomputed zero line.
            if (drive ? power <= 0 : power >= 0) return zero;
            return powerY(power, top, bottom);
        }

        float fuelY(double litres, float top, float zero) {
            return zero - (float) NativePanelData.clamp(litres / fuelTop, 0, 1) * (zero - top);
        }
    }

    static float boundedControl(float end, float before, float after, float destination) {
        return Math.max(Math.min(end, destination), Math.min(Math.max(end, destination), end + (after - before) / 6));
    }

    static double electricDisplay(double energyPer100, boolean distancePerKwh) {
        if (!distancePerKwh) return energyPer100;
        return energyPer100 > .5 && NativePanelData.finite(energyPer100) ? 100 / energyPer100 : Double.NaN;
    }

    static final class Window {
        final float[] x, kw, fuel;
        final boolean[] linked;
        final Scale scale = new Scale();
        int count, kwCount, fuelCount;
        private int measuredEnergyIntervals;
        double kwSum, fuelSum;
        private double minKw, maxKw, maxFuel, km, fuelUsed, kwh, electricKm, knownKm;
        private long time = Long.MIN_VALUE;
        private long bucket = Long.MIN_VALUE;
        private int bkKwCount, bkFuelCount;
        private double bkKw, bkFuel;
        private float bkX;
        private boolean bkLinked;

        Window(int capacity) {
            x = new float[capacity];
            kw = new float[capacity];
            fuel = new float[capacity];
            linked = new boolean[capacity];
        }

        void reset() {
            count = kwCount = fuelCount = 0;
            measuredEnergyIntervals = 0;
            kwSum = fuelSum = 0;
            minKw = maxKw = maxFuel = km = fuelUsed = kwh = electricKm = knownKm = 0;
            time = Long.MIN_VALUE;
            bucket = Long.MIN_VALUE;
        }

        void sample(double at, long nextTime, float power, float litres, float speed, int engine,
                    double left, Span span, Density density) {
            long delta = time == Long.MIN_VALUE ? 0 : nextTime - time;
            boolean follows = delta > 0 && delta <= GAP_MS;
            time = nextTime;
            if (engine == ELECTRIC) litres = Float.NaN;
            if (NativePanelData.finite(power)) {
                kwSum += power;
                kwCount++;
                minKw = Math.min(minKw, power);
                maxKw = Math.max(maxKw, power);
            }
            if (NativePanelData.finite(litres)) {
                fuelSum += litres;
                fuelCount++;
                maxFuel = Math.max(maxFuel, litres);
            }
            if (follows) {
                double driven = NativePanelData.finite(speed) && speed > 0 ? speed * delta / 3_600_000d : 0;
                km += driven;
                if (NativePanelData.finite(litres)) fuelUsed += litres * driven / 100;
                if (NativePanelData.finite(power)) {
                    measuredEnergyIntervals++;
                    kwh += (double) power * delta / 3_600_000;
                }
                if (engine == ELECTRIC) electricKm += driven;
                if (engine != ENGINE_UNKNOWN) knownKm += driven;
            }
            if (density.points == 0) {
                push((float) ((at - left) / span.size), power, litres, follows);
                return;
            }
            double width = span.size / density.points;
            long key = (long) Math.floor(at / width);
            if (key != bucket) {
                boolean adjacent = follows && bucket != Long.MIN_VALUE && key - bucket == 1;
                flush();
                bucket = key;
                bkKwCount = bkFuelCount = 0;
                bkKw = bkFuel = 0;
                bkLinked = adjacent;
                bkX = (float) NativePanelData.clamp(((key + .5) * width - left) / span.size, 0, 1);
            }
            if (NativePanelData.finite(power)) { bkKw += power; bkKwCount++; }
            if (NativePanelData.finite(litres)) { bkFuel += litres; bkFuelCount++; }
        }

        void finish() {
            flush();
            scale.fit(minKw, maxKw, maxFuel);
        }

        double fuelEconomy() { return fuelUsed >= .01 && km > 0 ? km / fuelUsed : Double.NaN; }
        double electricConsumption() { return km >= .1 && measuredEnergyIntervals > 0 ? kwh * 100 / km : Double.NaN; }
        double electricShare() { return knownKm >= .05 ? electricKm / knownKm : Double.NaN; }

        private void flush() {
            if (bucket == Long.MIN_VALUE) return;
            push(bkX, bkKwCount == 0 ? Float.NaN : (float) (bkKw / bkKwCount),
                    bkFuelCount == 0 ? Float.NaN : (float) (bkFuel / bkFuelCount), bkLinked);
            bucket = Long.MIN_VALUE;
        }

        private void push(float at, float power, float litres, boolean joined) {
            if (count == x.length) return;
            x[count] = at;
            kw[count] = power;
            fuel[count] = litres;
            linked[count] = joined;
            count++;
        }
    }
}
