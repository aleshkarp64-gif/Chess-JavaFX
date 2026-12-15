package chess.net;

import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;

/**
 * Код клуба связывает адрес с отпечатком временного сертификата и ключом входа.
 * Первая буква — версия протокола: «C» у 1.4.1, «D» с 1.5.0.
 */
final class ClubTls {
    static final String PREFIX = "D";
    static final String OLD_PREFIX = "C";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int PART = 16;
    private static final int LENGTH = 6 + PART * 2;

    record Host(SSLServerSocket socket, String code, String secret) {}

    static Host host(Inet4Address address) throws GeneralSecurityException, IOException {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        var pair = generator.generateKeyPair();
        var owner = new X500Principal("CN=Chess Club");
        var now = Instant.now();
        X509Certificate cert;
        try {
            var builder = new JcaX509v3CertificateBuilder(owner, new BigInteger(128, RANDOM),
                    Date.from(now.minusSeconds(60)), Date.from(now.plus(30, ChronoUnit.DAYS)),
                    owner, pair.getPublic());
            var signed = builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(pair.getPrivate()));
            cert = new JcaX509CertificateConverter().getCertificate(signed);
        } catch (OperatorCreationException failure) {
            throw new GeneralSecurityException(failure);
        }
        var keys = KeyStore.getInstance("PKCS12");
        keys.load(null);
        char[] pass = new char[0];
        keys.setKeyEntry("club", pair.getPrivate(), pass, new X509Certificate[]{cert});
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, pass);
        var tls = SSLContext.getInstance("TLSv1.3");
        tls.init(km.getKeyManagers(), null, RANDOM);
        byte[] secret = new byte[PART];
        RANDOM.nextBytes(secret);
        byte[] pin = fingerprint(cert);
        var socket = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket(0, 16, address);
        socket.setEnabledProtocols(new String[]{"TLSv1.3"});
        byte[] bytes = ByteBuffer.allocate(LENGTH).put(address.getAddress()).putShort((short) socket.getLocalPort())
                .put(pin).put(secret).array();
        return new Host(socket, PREFIX + ENCODER.encodeToString(bytes), ENCODER.encodeToString(secret));
    }

    record Guest(SSLSocket socket, InetSocketAddress endpoint, String secret) {}

    static Guest guest(String code) throws IOException, GeneralSecurityException {
        if (!code.startsWith(PREFIX) || code.length() != 52) throw new IllegalArgumentException();
        var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(code.substring(1)));
        if (bytes.remaining() != LENGTH) throw new IllegalArgumentException();
        byte[] ip = new byte[4];
        bytes.get(ip);
        InetAddress address = InetAddress.getByAddress(ip);
        int port = Short.toUnsignedInt(bytes.getShort());
        if (port == 0 || address.isMulticastAddress() || address.isAnyLocalAddress()) {
            throw new IllegalArgumentException();
        }
        byte[] pin = new byte[PART];
        byte[] secret = new byte[PART];
        bytes.get(pin).get(secret);
        var tls = SSLContext.getInstance("TLSv1.3");
        tls.init(null, new TrustManager[]{new PinnedServer(pin)}, RANDOM);
        var socket = (SSLSocket) tls.getSocketFactory().createSocket();
        socket.setEnabledProtocols(new String[]{"TLSv1.3"});
        return new Guest(socket, new InetSocketAddress(address, port), ENCODER.encodeToString(secret));
    }

    private static byte[] fingerprint(X509Certificate cert) throws CertificateException {
        try {
            return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()), PART);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private record PinnedServer(byte[] pin) implements X509TrustManager {
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
            throw new CertificateException("Unexpected client certificate");
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
            if (chain.length != 1 || !MessageDigest.isEqual(pin, fingerprint(chain[0]))) {
                throw new CertificateException("Wrong club");
            }
        }
    }
}
