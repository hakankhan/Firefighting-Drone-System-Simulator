package transport;

import model.Message;

// A decoded message together with the sender UDP address.
public class ReceivedMessage {
    public final Message message;
    public final TransportAddress sender;

    public ReceivedMessage(Message message, TransportAddress sender) {
        this.message = message;
        this.sender = sender;
    }
}
