package transport;

import model.DroneOperationState;
import model.DroneStatusReport;
import model.EventType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;
import org.junit.jupiter.api.Test;

import java.net.DatagramSocket;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

public class UdpTransportTest {
    private static final int SOCKET_TIMEOUT_MS = 1000;

    @Test
    public void sendReceive_fireEventMessage_preservesTypeAndFields() throws Exception {
        DatagramSocket senderSocket = new DatagramSocket(0);
        DatagramSocket receiverSocket = new DatagramSocket(0);

        try {
            senderSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            receiverSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport senderTransport = new UdpTransport(senderSocket, new MessageCodec());
            UdpTransport receiverTransport = new UdpTransport(receiverSocket, new MessageCodec());
            TransportAddress receiverAddress = addressFor(receiverSocket);

            FireEvent fireEvent = new FireEvent("FIRE-1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.High);
            senderTransport.send(receiverAddress, new Message(MessageType.ASSIGNMENT, fireEvent.id, "SCHEDULER", fireEvent));

            ReceivedMessage received = receiverTransport.receive();

            assertEquals(MessageType.ASSIGNMENT, received.message.type);
            assertNotNull(received.message.fireEvent);
            assertEquals("FIRE-1", received.message.fireEvent.id);
            assertEquals(Severity.High, received.message.fireEvent.severity);
        } finally {
            senderSocket.close();
            receiverSocket.close();
        }
    }

    @Test
    public void sendReceive_droneStatusMessage_preservesTypeAndFields() throws Exception {
        DatagramSocket senderSocket = new DatagramSocket(0);
        DatagramSocket receiverSocket = new DatagramSocket(0);

        try {
            senderSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            receiverSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport senderTransport = new UdpTransport(senderSocket, new MessageCodec());
            UdpTransport receiverTransport = new UdpTransport(receiverSocket, new MessageCodec());
            TransportAddress receiverAddress = addressFor(receiverSocket);

            DroneStatusReport report = new DroneStatusReport(
                    "DRONE-6001",
                    DroneOperationState.EN_ROUTE,
                    1,
                    2,
                    11.0,
                    9.0,
                    "FIRE-2",
                    Severity.Moderate,
                    4,
                    0
            );
            senderTransport.send(receiverAddress, new Message(MessageType.DRONE_STATUS, "DRONE-6001", "DRONE-6001", report));

            ReceivedMessage received = receiverTransport.receive();

            assertEquals(MessageType.DRONE_STATUS, received.message.type);
            assertNotNull(received.message.droneStatus);
            assertEquals("DRONE-6001", received.message.droneStatus.droneId);
            assertEquals(2, received.message.droneStatus.targetZoneId);
            assertEquals(4.0, received.message.droneStatus.currentAssignmentRequiredLitres);
            assertEquals(0, received.message.droneStatus.completedCount);
        } finally {
            senderSocket.close();
            receiverSocket.close();
        }
    }

    @Test
    public void receive_returnsActualSenderAddress() throws Exception {
        DatagramSocket senderSocket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket receiverSocket = new DatagramSocket(0);

        try {
            senderSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            receiverSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport senderTransport = new UdpTransport(senderSocket, new MessageCodec());
            UdpTransport receiverTransport = new UdpTransport(receiverSocket, new MessageCodec());
            TransportAddress receiverAddress = addressFor(receiverSocket);

            senderTransport.send(receiverAddress, new Message(MessageType.NO_TASK, "none", "SCHEDULER", (FireEvent) null));

            ReceivedMessage received = receiverTransport.receive();

            assertEquals(senderSocket.getLocalPort(), received.sender.port);
            assertEquals(senderSocket.getLocalAddress(), received.sender.host);
        } finally {
            senderSocket.close();
            receiverSocket.close();
        }
    }

    @Test
    public void receive_corruptedPacket_returnsNullMessageWithoutThrowing() throws Exception {
        DatagramSocket senderSocket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket receiverSocket = new DatagramSocket(0);

        try {
            senderSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            receiverSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport receiverTransport = new UdpTransport(receiverSocket, new MessageCodec());
            TransportAddress receiverAddress = addressFor(receiverSocket);

            byte[] data = "not|a|valid".getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(data, data.length, receiverAddress.host, receiverAddress.port);
            senderSocket.send(packet);

            ReceivedMessage received = receiverTransport.receive();

            assertNull(received.message);
            assertEquals(senderSocket.getLocalPort(), received.sender.port);
        } finally {
            senderSocket.close();
            receiverSocket.close();
        }
    }

    private TransportAddress addressFor(DatagramSocket socket) throws Exception {
        return new TransportAddress(InetAddress.getByName("127.0.0.1"), socket.getLocalPort());
    }
}
