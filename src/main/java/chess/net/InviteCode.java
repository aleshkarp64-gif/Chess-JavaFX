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

/**
 * Код помещает версию протокола, IPv4-адрес, порт и ключ приглашения в одну строку.
 * С 1.5.0 код длиной 15 символов. Код 1.4.1 из 14 символов распознаётся отдельно,
 * чтобы подсказать обновить обе игры, а не искать ошибку в символах.
 */
public record InviteCode(Inet4Address address, int port, int key) {
    /** Код из версии игры с другим протоколом. */
    public static final class OtherVersion extends IllegalArgumentException {
        public OtherVersion() {
            super("Для сетевой игры обновите оба приложения до одной версии.");
        }
    }

    public record Address(Inet4Address ip, String name, boolean wireless) {
        @Override
        public String toString() {
            return (wireless ? "Wi-Fi" : name) + " · " + ip.getHostAddress();
        }
    }

    public static final int PROTOCOL = 2;
    private static final int CODE_BYTES = 11;

    public String encode() {
        byte[] data = ByteBuffer.allocate(CODE_BYTES).put((byte) PROTOCOL).put(address.getAddress())
                .putShort((short) port).putInt(key).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static InviteCode parse(String code) {
        String clean = code.strip();
        if (clean.length() == 14 && clean.matches("[A-Za-z0-9_-]+")) {
            throw new OtherVersion();
        }
        if (clean.length() != 15) {
            throw new IllegalArgumentException("Неверный код партии.");
        }
        byte[] data = Base64.getUrlDecoder().decode(clean);
        ByteBuffer bytes = ByteBuffer.wrap(data);
        if (bytes.get() != PROTOCOL) {
            throw new OtherVersion();
        }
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
