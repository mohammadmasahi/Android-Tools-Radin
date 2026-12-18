package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** A single unauthenticated req_pq_multi, with a fresh nonce for each connection. */
final class MtProtoProbe {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] CHANGE_CIPHER_SPEC = {20, 3, 3, 0, 1, 1};
    private static final int REQ_PQ_MULTI = 0xbe7e8ef1;
    private static final int RES_PQ = 0x05162463;

    static void check(InputStream input, OutputStream output, byte[] secret, int dc)
            throws IOException, GeneralSecurityException {
        boolean padded = secret.length >= 17;
        boolean tls = padded && secret[0] == (byte) 0xee;
        byte[] key = padded ? Arrays.copyOfRange(secret, 1, 17) : secret;

        if (tls) {
            String domain = new String(secret, 17, secret.length - 17, StandardCharsets.US_ASCII);
            fakeTlsHandshake(input, output, key, domain);
        }

        byte[] seed = transportSeed(padded, dc);
        byte[] reverse = new byte[48];
        for (int i = 0; i < reverse.length; i++) reverse[i] = seed[55 - i];
        Cipher encrypt = transportCipher(Arrays.copyOfRange(seed, 8, 56), key);
        Cipher decrypt = transportCipher(reverse, key);
        byte[] encryptedSeed = encrypt.update(seed);
        System.arraycopy(encryptedSeed, 56, seed, 56, 8);

        byte[] nonce = randomBytes(16);
        int padding = padded ? RANDOM.nextInt(32) + 1 : 0;
        ByteBuffer frame = little((padded ? 4 : 1) + 40 + padding);
        if (padded) frame.putInt(40 + padding);
        else frame.put((byte) 10);
        frame.putLong(0);
        // Client message IDs are multiples of four and approximate Unix time * 2^32.
        long now = System.currentTimeMillis();
        frame.putLong((now / 1000L << 32) | (((now % 1000L) << 32) / 1000L & ~3L));
        frame.putInt(20).putInt(REQ_PQ_MULTI).put(nonce).put(randomBytes(padding));
        byte[] encryptedFrame = encrypt.update(frame.array());

        ByteArrayOutputStream packet = new ByteArrayOutputStream(160);
        packet.write(seed);
        packet.write(encryptedFrame);
        if (tls) {
            output.write(CHANGE_CIPHER_SPEC);
            output.write(record(23, 3, packet.toByteArray()));
            input = new TlsRecords(input);
        } else {
            packet.writeTo(output);
        }
        output.flush();

        DataInputStream incoming = new DataInputStream(input);
        int byteLength;
        if (padded) {
            byteLength = ByteBuffer.wrap(decrypt.update(read(incoming, 4)))
                    .order(ByteOrder.LITTLE_ENDIAN).getInt();
        } else {
            int words = decrypt.update(read(incoming, 1))[0] & 255;
            if (words == 127) {
                byte[] length = decrypt.update(read(incoming, 3));
                words = (length[0] & 255) | ((length[1] & 255) << 8) | ((length[2] & 255) << 16);
            }
            byteLength = words * 4;
        }
        if (byteLength < 60 || byteLength > 4096) throw new IOException("Invalid MTProto frame");

        ByteBuffer response = ByteBuffer.wrap(decrypt.update(read(incoming, byteLength)))
                .order(ByteOrder.LITTLE_ENDIAN);
        long authId = response.getLong();
        long messageId = response.getLong();
        int messageSize = response.getInt();
        if (authId != 0 || (messageId & 1) != 1 || messageSize < 40 || messageSize > response.remaining()
                || response.getInt() != RES_PQ) {
            throw new IOException("Unexpected MTProto response");
        }
        byte[] echoedNonce = new byte[16];
        response.get(echoedNonce);
        if (!MessageDigest.isEqual(nonce, echoedNonce)) throw new IOException("MTProto nonce mismatch");
    }

    private static byte[] transportSeed(boolean padded, int dc) {
        while (true) {
            byte[] seed = randomBytes(64);
            int prefix = ByteBuffer.wrap(seed).getInt();
            if ((seed[0] & 255) == 0xef || prefix == 0x48454144 || prefix == 0x504f5354
                    || prefix == 0x47455420 || prefix == 0x4f505449 || prefix == 0x16030102
                    || prefix == 0xeeeeeeee || prefix == 0xdddddddd
                    || ByteBuffer.wrap(seed).getInt(4) == 0) continue;

            Arrays.fill(seed, 56, 60, (byte) (padded ? 0xdd : 0xef));
            if (dc != 0) {
                seed[60] = (byte) dc;
                seed[61] = (byte) (dc >> 8);
            }
            return seed;
        }
    }

    private static Cipher transportCipher(byte[] material, byte[] secret) throws GeneralSecurityException {
        byte[] key = Arrays.copyOf(material, 32);
        if (secret.length != 0) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(key);
            key = digest.digest(secret);
        }
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(material, 32, 16));
        return cipher;
    }

    private static void fakeTlsHandshake(InputStream input, OutputStream output, byte[] key, String domain)
            throws IOException, GeneralSecurityException {
        byte[] hello = clientHello(domain);
        byte[] clientRandom = hmac(key, hello);
        int unixSeconds = (int) (System.currentTimeMillis() / 1000L);
        for (int i = 0; i < 4; i++) clientRandom[28 + i] ^= (byte) (unixSeconds >> (8 * i));
        System.arraycopy(clientRandom, 0, hello, 11, 32);
        output.write(hello);
        output.flush();

        DataInputStream incoming = new DataInputStream(input);
        byte[] response = readRecord(incoming, 22);
        if (response.length < 43 || response[5] != 2) throw new IOException("Missing MTProxy server hello");
        byte[] ccs = readRecord(incoming, 20);
        if (!Arrays.equals(ccs, CHANGE_CIPHER_SPEC)) throw new IOException("Bad MTProxy TLS sequence");
        byte[] appData = readRecord(incoming, 23);

        byte[] serverRandom = Arrays.copyOfRange(response, 11, 43);
        Arrays.fill(response, 11, 43, (byte) 0);
        ByteArrayOutputStream proof = new ByteArrayOutputStream();
        proof.write(clientRandom);
        proof.write(response);
        proof.write(ccs);
        proof.write(appData);
        if (!MessageDigest.isEqual(serverRandom, hmac(key, proof.toByteArray()))) {
            throw new IOException("MTProxy TLS authentication failed");
        }
    }

    private static byte[] clientHello(String domain) throws IOException {
        byte[] name = domain.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream extensions = new ByteArrayOutputStream();
        ByteBuffer names = ByteBuffer.allocate(5 + name.length);
        names.putShort((short) (3 + name.length)).put((byte) 0).putShort((short) name.length).put(name);
        extension(extensions, 0, names.array());
        extension(extensions, 10, new byte[]{0, 4, 0, 29, 0, 23});
        extension(extensions, 13, new byte[]{0, 8, 4, 3, 8, 4, 8, 5, 4, 1});
        extension(extensions, 16, new byte[]{0, 12, 2, 'h', '2', 8, 'h', 't', 't', 'p', '/', '1', '.', '1'});
        extension(extensions, 43, new byte[]{4, 3, 4, 3, 3});
        extension(extensions, 45, new byte[]{1, 1});
        ByteBuffer share = ByteBuffer.allocate(38);
        share.putShort((short) 36).putShort((short) 29).putShort((short) 32).put(randomBytes(32));
        extension(extensions, 51, share.array());

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        DataOutputStream fields = new DataOutputStream(body);
        fields.writeShort(0x0303);
        fields.write(new byte[32]);
        fields.writeByte(32);
        fields.write(randomBytes(32));
        fields.writeShort(8);
        fields.writeLong(0x130113021303c02fL);
        fields.writeShort(0x0100);
        int padding = 517 - 9 - body.size() - 2 - extensions.size() - 4;
        extension(extensions, 21, new byte[Math.max(0, padding)]);
        fields.writeShort(extensions.size());
        extensions.writeTo(fields);

        byte[] contents = body.toByteArray();
        ByteBuffer handshake = ByteBuffer.allocate(contents.length + 4);
        handshake.putInt(0x01000000 | contents.length).put(contents);
        return record(22, 1, handshake.array());
    }

    private static void extension(ByteArrayOutputStream stream, int type, byte[] body) throws IOException {
        DataOutputStream data = new DataOutputStream(stream);
        data.writeShort(type);
        data.writeShort(body.length);
        data.write(body);
    }

    private static byte[] record(int type, int version, byte[] body) {
        ByteBuffer record = ByteBuffer.allocate(5 + body.length);
        record.put((byte) type).put((byte) 3).put((byte) version).putShort((short) body.length).put(body);
        return record.array();
    }

    private static byte[] readRecord(DataInputStream stream, int expectedType) throws IOException {
        byte[] header = read(stream, 5);
        int length = ((header[3] & 255) << 8) | (header[4] & 255);
        if ((header[0] & 255) != expectedType || header[1] != 3 || header[2] != 3 || length > 16640) {
            throw new IOException("Unexpected MTProxy TLS record");
        }
        byte[] record = Arrays.copyOf(header, length + 5);
        stream.readFully(record, 5, length);
        return record;
    }

    private static byte[] hmac(byte[] key, byte[] bytes) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(bytes);
    }

    private static ByteBuffer little(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static byte[] read(DataInputStream stream, int length) throws IOException {
        byte[] bytes = new byte[length];
        stream.readFully(bytes);
        return bytes;
    }

    private static final class TlsRecords extends InputStream {
        private final DataInputStream source;
        private byte[] record = new byte[0];
        private int offset;

        TlsRecords(InputStream stream) {
            source = new DataInputStream(stream);
        }

        @Override
        public int read() throws IOException {
            refill();
            return record[offset++] & 255;
        }

        @Override
        public int read(byte[] bytes, int start, int length) throws IOException {
            if (length == 0) return 0;
            refill();
            int count = Math.min(length, record.length - offset);
            System.arraycopy(record, offset, bytes, start, count);
            offset += count;
            return count;
        }

        private void refill() throws IOException {
            if (offset < record.length) return;
            record = readRecord(source, 23);
            offset = 5;
            if (record.length == 5) throw new EOFException("Empty MTProxy data record");
        }
    }
}
