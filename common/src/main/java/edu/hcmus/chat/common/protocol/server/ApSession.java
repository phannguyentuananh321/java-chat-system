package edu.hcmus.chat.common.protocol.server;

import edu.hcmus.chat.common.protocol.event.ApEventSender;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * State of one client connection, alive as long as the connection is.
 * Logging in = putting the user id here (auth is bound to the connection).
 *
 * Thread-safe: the connection's own thread reads it, other connections'
 * handlers may look at it too (e.g. to send this user an event).
 */
public class ApSession {

    private final long id;
    private final InetAddress remoteAddress;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private volatile ApEventSender eventSender;

    public ApSession(long id, InetAddress remoteAddress) {
        this.id = id;
        this.remoteAddress = remoteAddress;
    }

    /** Unique per server run, handy for logs and for maps of online users. */
    public long id() {
        return id;
    }

    public InetAddress remoteAddress() {
        return remoteAddress;
    }

    /**
     * Stores any value under a name, e.g. set("userId", 5). null removes it.
     */
    public void set(String name, Object value) {
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
    }

    /**
     * Returns null when nothing is stored under that name.
     */
    @SuppressWarnings("unchecked")
    public <T> T get(String name) {
        return (T) attributes.get(name);
    }

    public void clear() {
        attributes.clear();
    }

    /**
     * The open event connection to this client, or null if it never registered
     * (the admin app, for example) or the connection was lost.
     */
    public ApEventSender eventSender() {
        return eventSender;
    }

    public void eventSender(ApEventSender sender) {
        ApEventSender old = this.eventSender;
        this.eventSender = sender;
        if (old != null && old != sender) {
            old.close();
        }
    }
}
