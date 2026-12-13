package com.havalh6.viewer;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * Sends one trip's video (one file, or more when the clips were encoded differently) and can stop
 * at any byte and go on later, after a restart too. {@link Job} is what must be kept for that.
 * Pure Java: DriveClientTest.
 */
final class DriveUpload {
    /** Where a trip's upload stands. CloudCopy stores it each time {@link Host#save} is called. */
    static final class Job {
        final long trip;
        /** When it was asked for: stamped in the video's data, so laying it out again gives the same bytes. */
        final long askedAt;
        int part;
        String session;
        /** Which bytes the session is for: a trip that changed since starts over. */
        long signature;

        Job(long trip, long askedAt) {
            this.trip = trip;
            this.askedAt = askedAt;
        }
    }

    interface Host {
        /** Asked between writes: false stops at once, to go on later. */
        boolean go();

        void progress(long done, long total);

        void save() throws IOException;
    }

    /** Not an error: the car drove off, or recording started. */
    static final class Paused extends IOException {
        Paused() {
            super("paused");
        }
    }

    private DriveUpload() {}

    /** All of {@code videos} into {@code folder}; returns the last file's id. */
    static String send(DriveClient drive, DriveClient.Net net, String access, String folder,
            List<TripExportSite.Video> videos, Job job, Host host) throws IOException {
        long total = 0, before = 0;
        for (TripExportSite.Video v : videos) total += v.length();
        String last = null;
        for (int i = 0; i < videos.size(); i++) {
            TripExportSite.Video v = videos.get(i);
            if (i < job.part) {
                before += v.length();
                continue;
            }
            last = file(drive, net, access, folder, v, job, host, before, total);
            before += v.length();
            job.part = i + 1;
            job.session = null;
            host.save();
        }
        return last;
    }

    private static String file(DriveClient drive, DriveClient.Net net, String access, String folder,
            TripExportSite.Video v, Job job, Host host, long before, long total) throws IOException {
        long length = v.length();
        DriveClient.Progress p = null;
        if (job.session != null && job.signature == v.signature()) {
            try {
                p = drive.progress(net, access, job.session, length);
            } catch (DriveClient.Refused e) {
                // Expired after a week, or forgotten: start over. 401 is the token's, not the session's.
                if (e.code == 401 || e.code >= 500) throw e;
            }
        }
        if (p == null) {
            if (!host.go()) throw new Paused();
            job.session = drive.startUpload(net, access, folder, v.name(), length);
            job.signature = v.signature();
            host.save();
            p = new DriveClient.Progress();
        }
        while (p.fileId == null) {
            long from = p.next, to = Math.min(length, from + DriveClient.CHUNK);
            // All bytes in but no file yet: ask again rather than send an empty range.
            p = from == to ? drive.progress(net, access, job.session, length)
                    : drive.put(net, access, job.session, from, to, length,
                            out -> v.write(new Watched(out, host, before + from, total), from, to));
            if (p.fileId == null && from == to) throw new IOException("upload did not finish");
            host.progress(before + p.next, total);
        }
        return p.fileId;
    }

    private static final class Watched extends FilterOutputStream {
        private final Host host;
        private final long total;
        private long at;

        Watched(OutputStream out, Host host, long at, long total) {
            super(out);
            this.host = host;
            this.at = at;
            this.total = total;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (!host.go()) throw new Paused();
            out.write(b, off, len);
            at += len;
            host.progress(at, total);
        }
    }
}
