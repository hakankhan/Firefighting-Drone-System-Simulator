package transport;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Objects;

// Concrete UDP destination/source address.
public class TransportAddress {
    public final InetAddress host;
    public final int port;

    public TransportAddress(InetAddress host, int port) {
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
    }

    public InetSocketAddress toSocketAddress() {
        return new InetSocketAddress(host, port);
    }

    public static TransportAddress from(InetAddress host, int port) {
        return new TransportAddress(host, port);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TransportAddress that)) return false;
        return port == that.port && host.equals(that.host);
    }

    @Override
    public int hashCode() {
        return Objects.hash(host, port);
    }

    @Override
    public String toString() {
        return host.getHostAddress() + ":" + port;
    }
}
