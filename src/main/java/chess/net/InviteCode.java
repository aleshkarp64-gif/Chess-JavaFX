package chess.net;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Код помещает IPv4-адрес, порт и ключ приглашения в одну строку. */
public record InviteCode(Inet4Address address, int port, int key) {
    public record Address(Inet4Address ip, String name, boolean wireless) {
        @Override
        public String toString() {
            return (wireless ? "Wi-Fi" : name) + " · " + ip.getHostAddress();
        }
    }

    private static final int CODE_BYTES = 10;

    public String encode() {
        byte[] data = ByteBuffer.allocate(CODE_BYTES).put(address.getAddress())
                .putShort((short) port).putInt(key).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static InviteCode parse(String code) {
        String clean = code.strip();
        if (clean.length() != 14) {
            throw new IllegalArgumentException("Неверный код партии.");
        }
        byte[] data = Base64.getUrlDecoder().decode(clean);
        ByteBuffer bytes = ByteBuffer.wrap(data);
        byte[] ip = new byte[4];
        bytes.get(ip);
        Inet4Address address = ipv4(ip);
        int port = Short.toUnsignedInt(bytes.getShort());
        if (port == 0 || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            throw new IllegalArgumentException("Неверный адрес партии.");
        }
        return new InviteCode(address, port, bytes.getInt());
    }

    InetSocketAddress endpoint() {
        return new InetSocketAddress(address, port);
    }

    String accessKey() {
        return accessKey(key);
    }

    static String accessKey(int key) {
        return HexFormat.of().toHexDigits(key);
    }

    public static List<Address> localAddresses() throws SocketException {
        List<Address> addresses = new ArrayList<>();
        for (NetworkInterface adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!adapter.isUp() || adapter.isLoopback()) {
                continue;
            }
            String name = adapter.getDisplayName();
            String label = (name + " " + adapter.getName()).toLowerCase(Locale.ROOT);
            boolean wireless = label.matches(".*(wi-?fi|wlan|wireless|802\\.11|беспровод).*");
            for (InetAddress address : Collections.list(adapter.getInetAddresses())) {
                if (address instanceof Inet4Address ip) {
                    addresses.add(new Address(ip, name, wireless));
                }
            }
        }
        addresses.sort(Comparator.comparing(Address::wireless).reversed()
                .thenComparing(address -> address.ip().isLinkLocalAddress()));
        addresses.add(new Address(ipv4(new byte[]{127, 0, 0, 1}), "Этот компьютер", false));
        return List.copyOf(addresses);
    }

    private static Inet4Address ipv4(byte[] bytes) {
        try {
            return (Inet4Address) InetAddress.getByAddress(bytes);
        } catch (UnknownHostException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }
}
