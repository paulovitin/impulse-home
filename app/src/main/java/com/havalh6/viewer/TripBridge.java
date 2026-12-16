package com.havalh6.viewer;

/** On-demand access to recorded trips for the native dashboard and export tools. */
final class TripBridge {
    private static final int MAX_POINTS = 1500;
    private final TripRecorder recorder;

    TripBridge(TripRecorder recorder) {
        this.recorder = recorder;
    }

    /** The open trip's totals, or "" when there is none. */
    public String getLiveTrip() {
        return recorder.liveJson();
    }

    /**
     * Which trips had camera video, from {@code fromMs} (as a string, like getTrip):
     * [{trip, first, last, videoMs, deleted?}]. {@code deleted} is set once all of it was pruned.
     */
    public String getTripVideo(String fromMs) {
        try {
            return recorder.videoJson(Long.parseLong(fromMs.trim()));
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    public String getTrips(int offset, int limit) {
        return recorder.tripsJson(offset, limit);
    }

    /**
     * One trip with its samples, its compact route (kept forever) and its
     * refuel and charging stops. Saved trip identifiers are decimal strings.
     */
    public String getTrip(String startMs, int maxPoints) {
        try {
            int cap = maxPoints <= 0 ? MAX_POINTS : Math.min(MAX_POINTS, maxPoints);
            return recorder.tripJson(Long.parseLong(startMs.trim()), cap);
        } catch (RuntimeException e) {
            return "null";
        }
    }

    /**
     * The trip being recorded, for the live map: its points after {@code afterT}
     * (0 for all of them, thinned to {@code maxPoints}), including those not saved
     * yet, and its stops. Times as strings, as in getTrip.
     */
    public String getTripPointsSince(String startMs, String afterT, int maxPoints) {
        try {
            int cap = maxPoints <= 0 ? MAX_POINTS : Math.min(MAX_POINTS, maxPoints);
            return recorder.livePointsJson(Long.parseLong(startMs.trim()), Long.parseLong(afterT.trim()), cap);
        } catch (RuntimeException e) {
            return "null";
        }
    }

    /**
     * The trip's map snapshot as a {@code data:image/jpeg} URL, or "" while it
     * has not been drawn (offline) or cannot be (no GPS fix). Bind it to an
     * {@code <img src>}, never a style: the template engine splits a style on
     * ";" and a data URL always contains one (docs/architecture/ui-surfaces.md).
     */
    public String getTripMap(String startMs) {
        try {
            return recorder.tripMapDataUrl(Long.parseLong(startMs.trim()));
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Days as {@code yyyy-MM-dd}, inclusive. */
    public String getDays(String fromDay, String toDay) {
        return recorder.daysJson(fromDay, toDay);
    }

    public String getMonths() {
        return recorder.monthsJson();
    }

    /** Distance and use by 20 km/h band, over the trips since {@code fromDay} (yyyy-MM-dd, "" for all). */
    public String getSpeedBins(String fromDay) {
        return recorder.speedBinsJson(fromDay);
    }

    /** Everything ever recorded: distance (EV / engine), fuel, electricity, stops, measured battery capacity. */
    public String getTotals() {
        return recorder.totalsJson();
    }

    /**
     * EXPORTAR VIAGENS: starts writing every stored trip to
     * /sdcard/HavalH6Viewer/exports and returns at once with the status
     * ({@link #getExportStatus}); the page polls that until it is done or error.
     */
    public String exportTrips() {
        return recorder.exportTrips(null);
    }

    /**
     * The same, for the chosen trips only: their start times, comma-separated
     * (strings, as in getTrip). Unknown times are skipped; none at all is an error.
     */
    public String exportTripsOf(String startMsList) {
        return recorder.exportTrips(TripExport.parseStarts(startMsList));
    }

    /** {state: idle | running | done | error}; done carries the folder, file names and counts, error a reason. */
    public String getExportStatus() {
        return recorder.exportStatusJson();
    }

    /**
     * ENVIAR POR BLUETOOTH: opens the system's Bluetooth device picker for an
     * export's zip (the {@code zip} name a done status carries). False when the
     * head unit has no Bluetooth file transfer or the file is gone.
     */
    public boolean sendExportBluetooth(String zipName) {
        return recorder.sendExportBluetooth(zipName);
    }

    /**
     * QR CODE: serves an export's files on the unit's Wi-Fi for 5 minutes and
     * returns the links with their codes (TripRecorder.exportLinkJson).
     */
    public String startExportLink(String zipName) {
        return recorder.exportLinkJson(zipName, false);
    }

    /** The same, with the chosen trips' camera video too. */
    public String startTripLink(String zipName) {
        return recorder.exportLinkJson(zipName, true);
    }

    /** {on, sending, percent, done}: how the phone's download is going. */
    public String exportLinkStatus() {
        return recorder.exportLinkStatusJson();
    }

    /** ENVIAR: these trips' video (start times, comma-separated) to the driver's own cloud. {state: queued | none | off}. */
    public String sendTripsToCloud(String startMsList) {
        return recorder.sendToCloud(TripExport.parseStarts(startMsList));
    }

    /** Closing the code stops the server at once. */
    public void stopExportLink() {
        recorder.stopExportLink();
    }

    /** FINALIZAR VIAGEM: ends the open trip; a new one starts at once if the car is still READY. */
    public void finishTrip() {
        recorder.finishTrip();
    }

    /**
     * The page's history-based EV range in km and the SOC it was worked out for,
     * as strings ("" when it has none). The page calls this on change, a few
     * times a minute at most; the recorder stores it with the next sample.
     */
    public void setRangeForecast(String evKm, String atSoc) {
        recorder.rangeForecast(parse(evKm), parse(atSoc));
    }

    /** The newest range-forecast cycles, newest first; the newest carries its samples. */
    public String getRangeCycles(int limit) {
        return recorder.rangeCyclesJson(Math.max(1, Math.min(40, limit)));
    }

    private static double parse(String raw) {
        try {
            return raw == null || raw.trim().isEmpty() ? Double.NaN : Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** Each refuel and charge since {@code fromMs} (as a string: see getTrip), oldest first. */
    public String getStops(String fromMs) {
        try {
            return recorder.stopsJson(Long.parseLong(fromMs.trim()));
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    /** Refuels and charges since {@code fromMs} (as a string: see getTrip): counts and level points added. */
    public String getStopTotals(String fromMs) {
        try {
            return recorder.stopTotalsJson(Long.parseLong(fromMs.trim()));
        } catch (RuntimeException e) {
            return "{}";
        }
    }
}
