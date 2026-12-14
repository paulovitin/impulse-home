package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class TripExportLinkTest {
    @Test public void stopAndExpiryRevokeAnAcceptedSocket() throws Exception {
        for (boolean expire : new boolean[]{true, false}) {
            AtomicLong elapsed = new AtomicLong(1000);
            try (ServerSocket listener = new ServerSocket();
                 Socket client = new Socket();
                 TripExportLink.Session lease = new TripExportLink.Session(listener, elapsed::get, 300000)) {
                lease.attach(client);
                elapsed.set(300999);
                lease.check();
                assertFalse(client.isClosed());
                if (expire) elapsed.incrementAndGet();
                else lease.close();
                assertThrows(IOException.class, lease::check);
                assertTrue(client.isClosed());
                assertTrue(listener.isClosed());
                assertThrows(IOException.class, () -> lease.attach(client));
            }
        }
    }

    @Test public void expiryCanCloseAClientWithoutWaitingForAnotherReadOrWrite() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        try (ServerSocket listener = new ServerSocket();
             Socket client = new Socket() {
                 @Override public void close() throws IOException {
                     super.close();
                     closed.countDown();
                 }
             };
             TripExportLink.Session lease = new TripExportLink.Session(listener, () -> 0, 500)) {
            lease.attach(client);
            assertTrue(closed.await(5, TimeUnit.SECONDS));
            assertTrue(listener.isClosed());
        }
    }

    private static String read(String text) throws IOException {
        return TripExportLink.requestLine(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test public void metadataMustBeCompleteAndWithinBothLimits() throws Exception {
        String first = "GET /token/ HTTP/1.1";
        assertEquals(first, read(first + "\r\nHost: test\r\n\r\n"));
        assertThrows(IOException.class, () -> read(first + "\r\n"));
        assertEquals(2048, read("a".repeat(2048) + "\n\n").length());
        assertThrows(IOException.class, () -> read("a".repeat(2049) + "\n\n"));
        String header = "a".repeat(16384 - first.length() - 3);
        assertEquals(first, read(first + "\n" + header + "\n\n"));
        assertThrows(IOException.class, () -> read(first + "\n" + header + "a\n\n"));
    }
}
