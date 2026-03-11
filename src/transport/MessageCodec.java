package transport;

import model.EventType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;

public class MessageCodec {

    public String encode(Message message) {
        if (message.fireEvent == null) {
            return message.type + "|" + message.correlationId + "|" + message.senderId + "|null";
        }

        FireEvent e = message.fireEvent;
        return message.type + "|" + message.correlationId + "|" + message.senderId + "|"
                + e.id + "|" + e.time + "|" + e.zoneId + "|" + e.type + "|" + e.severity;
    }

    public Message decode(String data) {
        String[] fields = data.split("\\|");

        if (fields.length != 4 && fields.length != 8) {
            throw new IllegalArgumentException("Invalid message format: expected 4 or 8 fields, got " + fields.length);
        }

        MessageType messageType = MessageType.valueOf(fields[0]);
        String correlationId = fields[1];
        String senderId = fields[2];

        if (fields.length == 4) {
            if (!fields[3].equals("null")) {
                throw new IllegalArgumentException("Invalid 4-field message: last field must be 'null'");
            }
            return new Message(messageType, correlationId, senderId, null);
        }

        FireEvent fireEvent = new FireEvent(
                fields[3],
                fields[4],
                Integer.parseInt(fields[5]),
                EventType.valueOf(fields[6]),
                Severity.valueOf(fields[7])
        );

        return new Message(messageType, correlationId, senderId, fireEvent);
    }
}
