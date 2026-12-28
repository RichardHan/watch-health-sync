package dev.watchhealth.sync;

import java.net.InetAddress;
import java.util.Locale;

/**
 * Decides whether an address is on the person's own network, where plain http is allowed for a
 * self-hosted model server. Anything else must use https, because an API key may travel with it.
 */
final class LocalNetwork {
    private LocalNetwork() {}

    /** True for names that can only mean this phone or the local network, without a DNS lookup. */
    static boolean privateName(String host) {
        if (host == null || host.isEmpty()) return false;
        String name = host.toLowerCase(Locale.ROOT);
        if (name.startsWith("[") && name.endsWith("]")) name = name.substring(1, name.length() - 1);
        if (name.equals("localhost") || name.endsWith(".local") || name.endsWith(".lan")
                || name.endsWith(".home.arpa") || name.endsWith(".internal")) return true;
        byte[] ip = literal(name);
        return ip != null && privateAddress(ip);
    }

    /** True for loopback, private (10/8, 172.16/12, 192.168/16), link-local, CGNAT/Tailscale 100.64/10, IPv6 ULA and link-local. */
    static boolean privateAddress(byte[] ip) {
        if (ip.length == 4) {
            int a = ip[0] & 0xff, b = ip[1] & 0xff;
            return a == 10 || a == 127 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168)
                    || (a == 169 && b == 254) || (a == 100 && b >= 64 && b <= 127);
        }
        if (ip.length == 16) {
            boolean loopback = true;
            for (int i = 0; i < 15; i++) if (ip[i] != 0) loopback = false;
            if (loopback && ip[15] == 1) return true;
            int first = ip[0] & 0xff, second = ip[1] & 0xff;
            return (first & 0xfe) == 0xfc || (first == 0xfe && (second & 0xc0) == 0x80);
        }
        return false;
    }

    /** Every address the name resolves to is private. Called before an http request is sent. */
    static boolean resolvesPrivately(String host) {
        try {
            InetAddress[] all = InetAddress.getAllByName(host);
            if (all.length == 0) return false;
            for (InetAddress address : all) if (!privateAddress(address.getAddress())) return false;
            return true;
        } catch (java.net.UnknownHostException | SecurityException e) {
            return false;
        }
    }

    /** The bytes of an IPv4 or IPv6 literal, or null for a name (never looks it up). */
    static byte[] literal(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length == 4) {
            byte[] out = new byte[4];
            for (int i = 0; i < 4; i++) {
                if (!parts[i].matches("\\d{1,3}")) return null;
                int value = Integer.parseInt(parts[i]);
                if (value > 255) return null;
                out[i] = (byte) value;
            }
            return out;
        }
        if (host.contains(":") && host.matches("[0-9a-fA-F:]+")) {
            try {
                return InetAddress.getByName(host).getAddress();
            } catch (java.net.UnknownHostException e) {
                return null;
            }
        }
        return null;
    }
}
