package app.naghola.proxy;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Pattern;

final class OpenVpnProbe {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern WRAPPED_CONTROL = Pattern.compile(
            "(?mi)^\\s*(?:<?tls-(?:auth|crypt(?:-v2)?)\\b|secret\\s)");

    static boolean supports(SeasonEntry entry) {
        return entry.type.equals("OpenVPN") && entry.extension.equals("ovpn") && entry.fileUrl.isEmpty()
                && !entry.host.isEmpty() && !WRAPPED_CONTROL.matcher(entry.payload).find();
    }

    static long check(SeasonEntry entry, NetworkScope net, Relay relay, int timeout) throws IOException {
        long start = System.nanoTime();
        long sessionId = RANDOM.nextLong();
        byte[] reset = request(sessionId);
        if (entry.tcp) {
            Socket socket = net.open(entry.host, entry.port, timeout, relay);
            ScheduledFuture<?> deadline = net.deadline(socket, timeout);
            try {
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                out.writeShort(reset.length);
                out.write(reset);
                DataInputStream input = new DataInputStream(socket.getInputStream());
                int length = input.readUnsignedShort();
                if (length < 26 || length > 4096) throw new IOException("Invalid OpenVPN reply");
                verify(MtProtoProbe.read(input, length), length, sessionId);
            } finally {
                deadline.cancel(false);
                net.release(socket);
            }
        } else {
            DatagramSocket socket = net.openUdp(entry.host, entry.port, timeout);
            try {
                socket.send(new DatagramPacket(reset, reset.length));
                byte[] buffer = new byte[4096];
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                socket.receive(response);
                verify(buffer, response.getLength(), sessionId);
            } finally {
                net.release(socket);
            }
        }
        return ProxyProbe.elapsed(start);
    }

    static byte[] request(long sessionId) {
        return ByteBuffer.allocate(14).put((byte) 0x38).putLong(sessionId).put((byte) 0).putInt(0).array();
    }

    static void verify(byte[] reply, int length, long sessionId) throws IOException {
        if (length < 26 || (reply[0] & 255) != 0x40) throw new IOException("OpenVPN reset not received");
        int acknowledgments = reply[9] & 255;
        int acknowledgedSession = 10 + 4 * acknowledgments;
        if (acknowledgments == 0 || acknowledgedSession + 12 > length
                || ByteBuffer.wrap(reply).getInt(10) != 0
                || ByteBuffer.wrap(reply).getLong(acknowledgedSession) != sessionId) {
            throw new IOException("OpenVPN reset did not acknowledge this session");
        }
    }
}
