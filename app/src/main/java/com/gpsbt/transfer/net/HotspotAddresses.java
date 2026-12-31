package com.gpsbt.transfer.net;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

public final class HotspotAddresses {

    public static final class Candidate {
        public final String ifName;
        public final String ip;

        public Candidate(String ifName, String ip) {
            this.ifName = ifName == null ? "" : ifName;
            this.ip = ip == null ? "" : ip;
        }
    }

    private HotspotAddresses() {
    }

    public static List<Candidate> localIpv4() {
        List<Candidate> result = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return result;
            }
            while (interfaces.hasMoreElements()) {
                NetworkInterface nic = interfaces.nextElement();
                Enumeration<InetAddress> addresses = nic.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        result.add(new Candidate(nic.getName(), address.getHostAddress()));
                    }
                }
            }
        } catch (SocketException ignored) {
        }
        return result;
    }

    public static Candidate pickLikelyHotspot(List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        List<Candidate> usable = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (!isLoopback(candidate.ip)) {
                usable.add(candidate);
            }
        }
        if (usable.isEmpty()) {
            return null;
        }
        for (Candidate candidate : usable) {
            if (looksLikeAccessPoint(candidate.ifName)) {
                return candidate;
            }
        }
        for (Candidate candidate : usable) {
            if (looksLikeGateway(candidate.ip)) {
                return candidate;
            }
        }
        return usable.get(0);
    }

    private static boolean looksLikeAccessPoint(String ifName) {
        String name = ifName.toLowerCase(Locale.US);
        return name.startsWith("ap")
                || name.startsWith("softap")
                || name.startsWith("swlan")
                || name.equals("wlan1");
    }

    private static boolean looksLikeGateway(String ip) {
        return ip.startsWith("192.168.") && ip.endsWith(".1");
    }

    private static boolean isLoopback(String ip) {
        return ip.startsWith("127.");
    }
}
