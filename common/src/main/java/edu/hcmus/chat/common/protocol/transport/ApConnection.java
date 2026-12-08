package edu.hcmus.chat.common.protocol.transport;

import edu.hcmus.chat.common.protocol.frame.ApFrame;
import edu.hcmus.chat.common.protocol.frame.ApFrameReader;
import edu.hcmus.chat.common.protocol.frame.ApFrameWriter;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Receiver/Sender layer: one TCP socket, plus the frame reader and writer on top of it.
 *
 * send() is synchronized, so several threads can push frames on one connection
 * (e.g. the server sending events to a client from different handlers) without
 * mixing their bytes. receive() is meant to be called by a single reading thread.
 */
public class ApConnection implements Closeable {

    private final Socket socket;
    private final ApFrameReader reader;
    private final ApFrameWriter writer;

    public ApConnection(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true); // small frames, send them right away
        this.reader = new ApFrameReader(new BufferedInputStream(socket.getInputStream()));
        this.writer = new ApFrameWriter(new BufferedOutputStream(socket.getOutputStream()));
    }

    /**
     * Opens a new TCP connection.
     *
     * @param timeoutMillis how long to wait for the other side to accept
     */
    public static ApConnection connect(String host, int port, int timeoutMillis) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            return new ApConnection(socket);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    public synchronized void send(ApFrame frame) throws IOException {
        writer.write(frame);
    }

    /**
     * Blocks until a whole frame arrives. Returns null when the other side closed cleanly.
     */
    public ApFrame receive() throws IOException {
        return reader.read();
    }

    public ApFrameReader reader() {
        return reader;
    }

    public InetAddress remoteAddress() {
        return socket.getInetAddress();
    }

    public boolean isClosed() {
        return socket.isClosed();
    }

    /**
     * Closing also wakes up a thread blocked in receive(): it gets an IOException.
     */
    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing useful to do if close itself fails
        }
    }
}
