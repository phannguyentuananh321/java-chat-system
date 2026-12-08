package edu.hcmus.chat.common.protocol;

import edu.hcmus.chat.common.protocol.frame.ApAction;
import edu.hcmus.chat.common.protocol.frame.ApEvent;
import edu.hcmus.chat.common.protocol.frame.ApFrame;
import edu.hcmus.chat.common.protocol.frame.ApFrameReader;
import edu.hcmus.chat.common.protocol.frame.ApFrameWriter;
import edu.hcmus.chat.common.protocol.frame.ApProtocolException;
import edu.hcmus.chat.common.protocol.frame.ApRequest;
import edu.hcmus.chat.common.protocol.frame.ApResponse;
import edu.hcmus.chat.common.protocol.frame.ApStatus;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Parser and serializer, without any socket: frames go through a byte buffer.
 */
class ApFrameTest {

    private static byte[] write(ApFrame... frames) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ApFrameWriter writer = new ApFrameWriter(bytes);
        for (ApFrame frame : frames) {
            writer.write(frame);
        }
        return bytes.toByteArray();
    }

    private static ApFrameReader reader(byte[] bytes) {
        return new ApFrameReader(new ByteArrayInputStream(bytes));
    }

    private static ApFrameReader reader(String text) {
        return reader(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void requestIsWrittenInTheAgreedFormat() throws IOException {
        ApRequest request = new ApRequest(ApAction.SEND, "/messages");
        request.header("Target", "17");
        request.bodyText("Hi Bob!");

        String text = new String(write(request), StandardCharsets.UTF_8);

        assertEquals("AP-1.0 SEND /messages\r\n-Target: 17\r\n-Body-Length: 7\r\n\r\nHi Bob!", text);
    }

    @Test
    void frameWithoutBodyHasNoBodyLengthHeader() throws IOException {
        String text = new String(write(new ApResponse(ApStatus.OK)), StandardCharsets.UTF_8);
        assertEquals("AP-1.0 200-OK\r\n\r\n", text);
    }

    @Test
    void bodyLengthCountsBytesNotCharacters() throws IOException {
        ApRequest request = new ApRequest(ApAction.SEND, "/messages");
        request.bodyText("Xin chào, bạn khỏe không?"); // 25 characters, more bytes in UTF-8

        ApRequest read = reader(write(request)).readRequest();

        assertEquals("Xin chào, bạn khỏe không?", read.bodyText());
        assertEquals(request.bodyText().getBytes(StandardCharsets.UTF_8).length,
                read.headers().getLong("Body-Length", -1));
    }

    @Test
    void allThreeKindsRoundTripBackToBackOnOneStream() throws IOException {
        ApRequest request = new ApRequest(ApAction.GET, "/friends");
        ApResponse response = new ApResponse(404, "NotFound");
        response.bodyText("{\"message\":\"no\"}");
        ApEvent event = new ApEvent("message.new");
        event.header("Event-Secret", "abc");
        // a body that looks like the end of headers must not confuse the reader
        event.bodyText("line1\r\n\r\nline2");

        ApFrameReader reader = reader(write(request, response, event));

        ApRequest r1 = reader.readRequest();
        assertEquals(ApAction.GET, r1.action());
        assertEquals("/friends", r1.route());
        assertFalse(r1.hasBody());

        ApResponse r2 = reader.readResponse();
        assertEquals(404, r2.statusCode());
        assertEquals("NotFound", r2.statusName());
        assertEquals(ApStatus.NOT_FOUND, r2.status());
        assertEquals("{\"message\":\"no\"}", r2.bodyText());

        ApEvent r3 = reader.readEvent();
        assertEquals("message.new", r3.name());
        assertEquals("abc", r3.headers().get("event-secret")); // names are case-insensitive
        assertEquals("line1\r\n\r\nline2", r3.bodyText());

        assertNull(reader.read(), "clean end of stream between frames gives null");
    }

    @Test
    void statusNameMayContainSpaces() throws IOException {
        ApResponse response = reader("AP-1.0 418-I am a teapot\r\n\r\n").readResponse();
        assertEquals(418, response.statusCode());
        assertEquals("I am a teapot", response.statusName());
        assertNull(response.status());
    }

    @Test
    void headerSpacingIsTolerated() throws IOException {
        ApRequest request = reader("AP-1.0 GET /x\r\n-Key:value\r\n-Other :  spaced  \r\n\r\n").readRequest();
        assertEquals("value", request.headers().get("Key"));
        assertEquals("spaced", request.headers().get("Other"));
    }

    @Test
    void malformedFramesAreRejected() {
        assertThrows(ApProtocolException.class, () -> reader("HTTP/1.1 GET /x\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-2.0 GET /x\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 DELETE /x\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\n\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\r\nNoDash: 1\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\r\n-NoColon\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\r\n-Body-Length: abc\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\r\n-Body-Length: 999999999\r\n\r\n").read());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 20-OK\r\n\r\n").read());
    }

    @Test
    void streamEndingMidFrameIsAnError() {
        assertThrows(EOFException.class, () -> reader("AP-1.0 GET /x\r\n-Body-Length: 10\r\n\r\nshort").read());
        assertThrows(EOFException.class, () -> reader("AP-1.0 GET /x\r\n-Head").read());
    }

    @Test
    void wrongKindIsAnError() {
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 200-OK\r\n\r\n").readRequest());
        assertThrows(ApProtocolException.class, () -> reader("AP-1.0 GET /x\r\n\r\n").readEvent());
    }

    @Test
    void headerValuesCantSmuggleNewLines() {
        ApRequest request = new ApRequest(ApAction.GET, "/x");
        assertThrows(IllegalArgumentException.class, () -> request.header("Name", "a\r\n-Evil: 1"));
        assertThrows(IllegalArgumentException.class, () -> new ApRequest(ApAction.GET, "/x y"));
        assertThrows(IllegalArgumentException.class, () -> new ApEvent("two words"));
    }
}
