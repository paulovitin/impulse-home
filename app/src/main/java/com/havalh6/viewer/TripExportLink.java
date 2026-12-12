package com.havalh6.viewer;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.Closeable;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;

/**
 * QR CODE: a phone on the same Wi-Fi as the head unit (its hotspot, or the
 * network it joined) takes an export by scanning a code, iPhone included,
 * which Bluetooth file transfer cannot reach.
 *
 * <p>The sockets of it: one {@link TripLink.Site} behind a random token, on the Wi-Fi interfaces
 * only, a few connections at once (a phone's browser opens more than one). Gone {@link #TTL_MS}
 * after the last byte sent or page opened, at {@link #MAX_MS} whatever happens, or when the page
 * closes the code. What it answers is TripLink's.
 */
final class TripExportLink {
    private static final String TAG = "H6Trip";
    static final long TTL_MS = 5 * 60_000L;
    /** A trip of hours over a slow hotspot still fits; a forgotten link does not stay for the day. */
    private static final long MAX_MS = 2 * 60 * 60_000L;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final int MAX_CONNECTIONS = 6;

    /** The link being served; null when none is. */
    private static Server current;

    private TripExportLink() {}

    /** Where a phone reaches the server: a label for the driver and the URL in the code. */
    static final class Link {
        final String label;
        final String url;

        Link(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }

    /**
     * Serves {@code site} and returns one link per Wi-Fi address; empty when the head unit is on no
     * Wi-Fi. A running server is replaced.
     */
    static synchronized List<Link> start(Context c, TripLink.Site site) throws IOException {
        stop();
        List<Link> links = new ArrayList<>();
        List<InetAddress> addrs = wifiAddresses();
        if (addrs.isEmpty()) return links;
        String token = TripExport.newLinkToken(new SecureRandom());
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(0));
        s.setSoTimeout(1_000);
        int clientIp = clientIp(c);
        for (InetAddress a : addrs) {
            String host = a.getHostAddress();
            boolean joined = clientIp != 0 && ipv4(a) == clientIp;
            links.add(new Link(joined ? "Outra rede Wi-Fi" : "Wi-Fi do carro",
                    "http://" + host + ":" + s.getLocalPort() + "/" + token + "/"));
        }
        // The car's own hotspot first: a phone in the car is most likely on it.
        Collections.sort(links, (x, y) -> Boolean.compare(!x.label.startsWith("Wi-Fi"), !y.label.startsWith("Wi-Fi")));
        current = new Server(s, token, site);
        Thread t = new Thread(current, "h6-trip-link");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        Log.w(TAG, "export link on port " + s.getLocalPort());
        return links;
    }

    static synchronized void stop() {
        if (current != null) current.close();
        current = null;
    }

    /** {on, the file going out or "", its percent 0-100, files delivered whole}; the first is 0 when no link is up. */
    static synchronized Object[] status() {
        Server v = current;
        if (v == null || v.socket.isClosed()) return new Object[] {false, "", 0, 0};
        return v.status();
    }

    private static final class Server implements Runnable, TripLink.Watch {
        final ServerSocket socket;
        private final String token;
        private final TripLink.Site site;
        private final long opened = SystemClock.elapsedRealtime();
        private final Set<Socket> open = new HashSet<>();
        private final Semaphore free = new Semaphore(MAX_CONNECTIONS);
        /** Bytes sent per file. A resumed download adds up; a player's extra peeks are capped at whole. */
        private final Map<String, Long> sent = new HashMap<>();
        private final Set<String> whole = new HashSet<>();
        private volatile long active = opened;
        private String sending = "";
        private long sendingSize = 1;
        private long sendingAt;

        Server(ServerSocket socket, String token, TripLink.Site site) {
            this.socket = socket;
            this.token = token;
            this.site = site;
        }

        @Override
        public void run() {
            serve(socket);
        }

        private void serve(ServerSocket s) {
            try {
                while (!s.isClosed()) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - active > TTL_MS || now - opened > MAX_MS) break;
                    Socket conn;
                    try {
                        conn = s.accept();
                    } catch (SocketTimeoutException e) {
                        continue;
                    } catch (IOException e) {
                        // stop() closed the socket.
                        break;
                    }
                    // Only a peer on a Wi-Fi network this unit is on; never the car's internal VLANs.
                    if (!onWifi(conn.getLocalAddress()) || !free.tryAcquire()) {
                        quietly(conn);
                        continue;
                    }
                    synchronized (open) {
                        open.add(conn);
                    }
                    Thread t = new Thread(() -> talk(conn), "h6-trip-link-" + conn.getPort());
                    t.setPriority(Thread.MIN_PRIORITY);
                    t.start();
                }
            } finally {
                close();
                Log.w(TAG, "export link closed");
            }
        }

        private void talk(Socket conn) {
            try {
                TripLink.talk(conn, READ_TIMEOUT_MS, token, site, this);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "export link request ended: " + e.getMessage());
            } finally {
                synchronized (open) {
                    open.remove(conn);
                }
                quietly(conn);
                free.release();
            }
        }

        /** A phone that stopped reading would hold its thread in a write: closing its socket ends that too. */
        void close() {
            quietly(socket);
            synchronized (open) {
                for (Socket c : open) quietly(c);
            }
        }

        private static void quietly(Closeable c) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }

        @Override
        public void seen() {
            active = SystemClock.elapsedRealtime();
        }

        @Override
        public synchronized void sent(TripLink.Item item, long n) {
            active = sendingAt = SystemClock.elapsedRealtime();
            Long before = sent.get(item.name());
            long now = Math.min(item.length(), (before == null ? 0 : before) + n);
            sent.put(item.name(), now);
            sending = item.name();
            sendingSize = Math.max(1, item.length());
            if (now >= item.length()) whole.add(item.name());
        }

        synchronized Object[] status() {
            boolean busy = !sending.isEmpty() && !whole.contains(sending)
                    && SystemClock.elapsedRealtime() - sendingAt < 5_000;
            Long n = sent.get(sending);
            return new Object[] {true, busy ? sending : "", busy && n != null ? (int) (n * 100 / sendingSize) : 0, whole.size()};
        }
    }

    /** IPv4 addresses of the Wi-Fi interfaces that are up: the unit's hotspot and the network it joined. */
    private static List<InetAddress> wifiAddresses() {
        List<InetAddress> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || !TripExport.isWifiInterface(ni.getName())) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) out.add(a);
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "export link: no interfaces", e);
        }
        return out;
    }

    private static boolean onWifi(InetAddress local) {
        for (InetAddress a : wifiAddresses()) {
            if (a.equals(local)) return true;
        }
        return false;
    }

    /** The address on the network the unit joined as a client (0 when none), to tell it from the hotspot. */
    @SuppressWarnings("deprecation")
    private static int clientIp(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            return info == null ? 0 : info.getIpAddress();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** WifiInfo's little-endian int for an IPv4 address. */
    private static int ipv4(InetAddress a) {
        byte[] b = a.getAddress();
        return (b[0] & 0xff) | (b[1] & 0xff) << 8 | (b[2] & 0xff) << 16 | (b[3] & 0xff) << 24;
    }

}
