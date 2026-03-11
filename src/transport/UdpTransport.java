package transport;

import model.Message;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;

// DatagramSocket-backed transport implementation.
public class UdpTransport implements Transport {
    private final DatagramSocket socket;
    private final MessageCodec codec;

    public UdpTransport(int listenPort) throws SocketException {
        this(new DatagramSocket(listenPort), new MessageCodec());
    }

    public UdpTransport(DatagramSocket socket, MessageCodec codec) {
        this.socket = socket;
        this.codec = codec;
    }

    @Override
    public void send(TransportAddress to, Message msg) throws IOException {
        String encoded = codec.encode(msg);
        byte[] data = encoded.getBytes(StandardCharsets.UTF_8);
        DatagramPacket packet = new DatagramPacket(data, data.length, to.host, to.port);
        socket.send(packet);
    }

    @Override
    public ReceivedMessage receive() throws IOException {
        byte[] buffer = new byte[UdpConfig.MAX_PACKET_SIZE];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        socket.receive(packet);

        String encoded = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
        Message message = codec.decode(encoded);

        InetAddress senderHost = packet.getAddress();
        int senderPort = packet.getPort();
        return new ReceivedMessage(message, new TransportAddress(senderHost, senderPort));
    }

    @Override
    public void close() {
        socket.close();
    }
}
