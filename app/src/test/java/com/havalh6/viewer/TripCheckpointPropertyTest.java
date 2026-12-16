package com.havalh6.viewer;

import org.junit.Test;

import com.havalh6.viewer.TripStore.Checkpoint;

import java.util.Random;

import static org.junit.Assert.*;

public class TripCheckpointPropertyTest {
    @Test public void onlyADelayedCloseMayReferToAnOlderTrip() {
        Checkpoint row = new Checkpoint("open=1\nstartMs=12\n", 20);
        for (Checkpoint.Event event : Checkpoint.Event.values()) {
            assertSame(Checkpoint.EMPTY, row.transition(event, 12));
        }
        assertSame(row, row.transition(Checkpoint.Event.CLOSE, 7));
        assertThrows(AssertionError.class, () -> row.transition(Checkpoint.Event.DISCARD, 7));
        assertThrows(AssertionError.class, () -> row.transition(Checkpoint.Event.ALREADY_COUNTED, 7));
        assertSame(Checkpoint.EMPTY, Checkpoint.EMPTY.transition(Checkpoint.Event.DISCARD, 12));
        assertThrows(AssertionError.class, () -> Checkpoint.EMPTY.transition(Checkpoint.Event.ALREADY_COUNTED, 12));
    }

    @Test public void historyMustLeaveEvenAnAbsentCheckpointUntouched() {
        Checkpoint row = new Checkpoint("open=1\nstartMs=12\n", 20);
        assertTrue(row.unchanged(new Checkpoint(row.encoded, 20)));
        assertFalse(row.unchanged(new Checkpoint(row.encoded, 21)));
        assertFalse(row.unchanged(new Checkpoint("open=1\nstartMs=13\n", 20)));
        assertFalse(Checkpoint.EMPTY.unchanged(row));
        assertFalse(row.unchanged(Checkpoint.EMPTY));
    }

    // The disk contract is independent of field order and Java field names.
    private static final String[] FLAGS = "open odoFromOpen wasMoving guided arrived".split(" ");
    private static final String[] INTEGERS = ("startMs lastT readyOffAt lastPointT lastOdoT driveMs idleMs evMs "
            + "plannedS guideStartT guideEndT lastNavT").split(" ");
    private static final String[] COUNTS = "odoJumps stops harshAccel harshBrake".split(" ");
    private static final String[] MEASURES = ("odoStart odoLast odoKm distInt distIntAtOdo evKm iceKm kwhOut kwhIn "
            + "fuelL maxKmh climbM altRef startLat startLon endLat endLon fuelPctStart fuelPctEnd "
            + "plannedKm guideStartKm guideEndKm lastRemainingM socStart socEnd").split(" ");
    // The road-class and speed split of 1.0.3 (TripBucket): one comma-separated bucket each.
    private static final String[] BUCKETS = "city road bin0 bin1 bin2 bin3 bin4 bin5 bin6".split(" ");

    @Test public void fieldValuesSurvivePowerLossAndRepeatedRestores() {
        Random random = new Random(0x1a02);
        for (int sample = 0; sample < 64; sample++) {
            java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
            for (String field : FLAGS) values.put(field, random.nextBoolean() ? "1" : "0");
            for (String field : INTEGERS) values.put(field, Long.toString(random.nextLong() & Long.MAX_VALUE));
            for (String field : COUNTS) values.put(field, Integer.toString(random.nextInt(1000)));
            for (String field : MEASURES) values.put(field, Double.toString(random.nextDouble() * 200 - 100));
            for (String field : BUCKETS) {
                TripBucket bucket = new TripBucket();
                bucket.km = random.nextDouble() * 100;
                bucket.ms = random.nextLong() & Long.MAX_VALUE;
                bucket.fuelL = random.nextDouble() * 10;
                bucket.kwhOut = random.nextDouble() * 10;
                bucket.kwhIn = random.nextDouble() * 10;
                bucket.evKm = random.nextDouble() * 100;
                bucket.iceKm = random.nextDouble() * 100;
                values.put(field, bucket.encode());
            }
            values.put("settingsSig", "mode=eco|temperature=" + sample);
            values.put("rf.first", "{1," + sample + "}");
            values.put("rl.first", "tail=" + (sample + 1));
            StringBuilder wire = new StringBuilder();
            values.forEach((k, v) -> wire.append(k).append('=').append(v).append('\n'));
            String encoded = TripState.decode(wire.toString()).encode();
            java.util.Map<String, String> actual = new java.util.LinkedHashMap<>();
            for (String line : encoded.split("\n")) {
                String[] pair = line.split("=", 2);
                assertNull(pair[0], actual.put(pair[0], pair[1]));
            }
            assertEquals("sample " + sample, values, actual);
            assertEquals(encoded, TripState.decode(encoded).encode());
        }
    }

    @Test public void isolatedCorruptionCannotOverwriteUnrelatedFields() {
        assertFalse(TripState.decode(null).open);
        for (String bad : new String[]{"", "=1", "absent", "nextVersion=1", "odoKm=bad", "stops=1.2", "startMs=!"}) {
            TripState saved = TripState.decode("open=1\n" + bad + "\nrf.value=x=y\nrl.value=end\nlastT=75\n");
            assertTrue(saved.open);
            assertEquals(75, saved.lastT);
            assertEquals("x=y", saved.rawFirst.get("value"));
            assertEquals("end", saved.rawLast.get("value"));
            assertEquals(0, saved.odoKm, 0);
            assertEquals(0, saved.stops);
            assertEquals(0, saved.startMs);
            saved.rawLast.put("value", "end\nopen=0");
            TripState again = TripState.decode(saved.encode());
            assertTrue(again.open);
            assertEquals("end open=0", again.rawLast.get("value"));
        }
    }
}
