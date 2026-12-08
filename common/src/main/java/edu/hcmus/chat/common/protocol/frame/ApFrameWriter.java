package edu.hcmus.chat.common.protocol.frame;

import edu.hcmus.chat.common.protocol.ApProtocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Serializer: turns a frame into bytes on the stream.
 *
 *   AP-1.0 &lt;start line&gt;\r\n
 *   -Name: Value\r\n      (one per header)
 *   \r\n
 *   &lt;body bytes&gt;
 *
 * Body-Length is always set from the real byte count here, so it can't disagree
 * with the body (character count != byte count for Vietnamese text).
 */
public class ApFrameWriter {

    private static final byte[] LINE_END = {'\r', '\n'};

    private final OutputStream output;

    public ApFrameWriter(OutputStream output) {
        this.output = output;
    }

    /**
     * The whole frame is built in memory first and written in one go, so two
     * threads writing to the same stream (through a lock) never interleave half frames.
     */
    public void write(ApFrame frame) throws IOException {
        if (frame.hasBody()) {
            frame.headers().set(ApProtocol.HEADER_BODY_LENGTH, frame.body().length);
        } else {
            frame.headers().remove(ApProtocol.HEADER_BODY_LENGTH);
        }

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        writeLine(buffer, ApProtocol.VERSION + " " + frame.startLineContent());
        for (String name : frame.headers().names()) {
            writeLine(buffer, "-" + name + ": " + frame.headers().get(name));
        }
        buffer.write(LINE_END);
        buffer.write(frame.body());

        output.write(buffer.toByteArray());
        output.flush();
    }

    private static void writeLine(ByteArrayOutputStream buffer, String line) throws IOException {
        buffer.write(line.getBytes(StandardCharsets.UTF_8));
        buffer.write(LINE_END);
    }
}
