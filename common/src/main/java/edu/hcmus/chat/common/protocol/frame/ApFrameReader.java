package edu.hcmus.chat.common.protocol.frame;

import edu.hcmus.chat.common.protocol.ApProtocol;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Parser: reads one frame at a time from the stream.
 *
 * Everything is read as raw bytes on purpose. A BufferedReader would decode
 * characters and read ahead, swallowing part of the body; here the header lines
 * are read byte by byte up to "\r\n", then exactly Body-Length bytes of body.
 * Pass in a BufferedInputStream so the byte-by-byte reads stay cheap.
 */
public class ApFrameReader {

    private final InputStream input;

    public ApFrameReader(InputStream input) {
        this.input = input;
    }

    /**
     * Reads the next frame, whatever kind it is.
     * Returns null when the other side closed the connection cleanly between frames.
     */
    public ApFrame read() throws IOException {
        String startLine = readLine(true);
        if (startLine == null) {
            return null;
        }
        ApFrame frame = parseStartLine(startLine);
        readHeaders(frame);
        readBody(frame);
        return frame;
    }

    public ApRequest readRequest() throws IOException {
        return expect(read(), ApRequest.class);
    }

    public ApResponse readResponse() throws IOException {
        return expect(read(), ApResponse.class);
    }

    public ApEvent readEvent() throws IOException {
        return expect(read(), ApEvent.class);
    }

    private static <T extends ApFrame> T expect(ApFrame frame, Class<T> type) throws ApProtocolException {
        if (frame == null || type.isInstance(frame)) {
            return type.cast(frame);
        }
        throw new ApProtocolException("Expected " + type.getSimpleName() + " but got: " + frame.startLineContent());
    }

    /**
     * "AP-1.0 GET /route"   -> request
     * "AP-1.0 200-OK"       -> response (second part starts with a digit)
     * "AP-1.0 EVENT name"   -> event
     */
    private ApFrame parseStartLine(String line) throws ApProtocolException {
        String[] parts = line.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("AP-")) {
            throw new ApProtocolException("Not an AP start line: " + line);
        }
        if (!parts[0].equals(ApProtocol.VERSION)) {
            throw new ApProtocolException("Unsupported protocol version: " + parts[0]);
        }

        // Response: "<code>-<name>", and the name may contain spaces
        if (Character.isDigit(parts[1].charAt(0))) {
            String status = line.substring(parts[0].length() + 1);
            int dash = status.indexOf('-');
            if (dash != 3) {
                throw new ApProtocolException("Bad status, expected <3 digits>-<name>: " + status);
            }
            try {
                return new ApResponse(Integer.parseInt(status.substring(0, 3)), status.substring(4));
            } catch (IllegalArgumentException e) {
                throw new ApProtocolException("Bad status: " + status);
            }
        }

        if (parts.length != 3) {
            throw new ApProtocolException("Expected '<action> <route>' or 'EVENT <name>': " + line);
        }
        try {
            if (parts[1].equals(ApEvent.KEYWORD)) {
                return new ApEvent(parts[2]);
            }
            return new ApRequest(ApAction.valueOf(parts[1]), parts[2]);
        } catch (IllegalArgumentException e) {
            throw new ApProtocolException("Bad start line: " + line);
        }
    }

    private void readHeaders(ApFrame frame) throws IOException {
        for (int count = 0; ; count++) {
            String line = readLine(false);
            if (line.isEmpty()) {
                return;
            }
            if (count >= ApProtocol.MAX_HEADER_COUNT) {
                throw new ApProtocolException("Too many headers");
            }
            int colon = line.indexOf(':');
            if (!line.startsWith("-") || colon < 2) {
                throw new ApProtocolException("Bad header line, expected '-Name: Value': " + line);
            }
            try {
                frame.headers().set(line.substring(1, colon), line.substring(colon + 1));
            } catch (IllegalArgumentException e) {
                throw new ApProtocolException("Bad header line: " + line);
            }
        }
    }

    private void readBody(ApFrame frame) throws IOException {
        long length;
        try {
            length = frame.headers().getLong(ApProtocol.HEADER_BODY_LENGTH, 0);
        } catch (NumberFormatException e) {
            throw new ApProtocolException("Body-Length is not a number");
        }
        if (length < 0 || length > ApProtocol.MAX_BODY_BYTES) {
            throw new ApProtocolException("Body-Length out of range: " + length);
        }
        byte[] body = input.readNBytes((int) length);
        if (body.length != length) {
            throw new EOFException("Connection closed in the middle of a body");
        }
        frame.body(body);
    }

    /**
     * Reads up to "\r\n" and returns the line without it.
     *
     * @param allowCleanEnd true only before a frame starts: there, end of stream
     *                      means "no more frames" and returns null
     */
    private String readLine(boolean allowCleanEnd) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (true) {
            int b = input.read();
            if (b == -1) {
                if (allowCleanEnd && line.size() == 0) {
                    return null;
                }
                throw new EOFException("Connection closed in the middle of a frame");
            }
            if (b == '\r') {
                if (input.read() != '\n') {
                    throw new ApProtocolException("Line must end with \\r\\n");
                }
                return line.toString(StandardCharsets.UTF_8);
            }
            if (b == '\n') {
                throw new ApProtocolException("Line must end with \\r\\n, found a bare \\n");
            }
            line.write(b);
            if (line.size() > ApProtocol.MAX_LINE_BYTES) {
                throw new ApProtocolException("Line too long");
            }
        }
    }
}
