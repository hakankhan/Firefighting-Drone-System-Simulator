package transport;

import model.Message;

import java.util.Objects;

// A decoded message together with the sender UDP address.
public class ReceivedMessage {
    public final Message message;
    public final TransportAddress sender;

    public ReceivedMessage(Message message, TransportAddress sender) {
        this.message = Objects.requireNonNull(message, "message");
        this.sender = Objects.requireNonNull(sender, "sender");
    }
}
