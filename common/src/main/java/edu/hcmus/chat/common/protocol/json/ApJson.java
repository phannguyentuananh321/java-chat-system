package edu.hcmus.chat.common.protocol.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import edu.hcmus.chat.common.protocol.frame.ApFrame;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.function.Function;

/**
 * Serializer/Deserializer layer: object <-> JSON body, using Gson.
 *
 * Works with plain classes and with records (Gson 2.10+). Dates travel as
 * ISO text ("2026-11-30", "2026-11-30T21:15:00"), because Gson can't read
 * java.time fields on Java 17 without an adapter.
 */
public final class ApJson {

    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(LocalDate.class, isoAdapter(LocalDate::toString, LocalDate::parse).nullSafe())
            .registerTypeAdapter(LocalDateTime.class, isoAdapter(LocalDateTime::toString, LocalDateTime::parse).nullSafe())
            .disableHtmlEscaping()
            .create();

    private ApJson() {
        // static helpers only
    }

    public static String toJson(Object value) {
        return GSON.toJson(value);
    }

    /**
     * @throws JsonParseException when the text isn't valid JSON for that type
     */
    public static <T> T fromJson(String json, Class<T> type) {
        return GSON.fromJson(json, type);
    }

    /**
     * Puts the object in the frame body as JSON. null means no body.
     */
    public static void writeBody(ApFrame frame, Object value) {
        frame.bodyText(value == null ? null : toJson(value));
    }

    /**
     * Reads the frame body as the given type. Empty body, or type Void, gives null.
     */
    public static <T> T readBody(ApFrame frame, Class<T> type) {
        if (type == null || type == Void.class || !frame.hasBody()) {
            return null;
        }
        return fromJson(frame.bodyText(), type);
    }

    /**
     * Gson's own reflection can't open java.time classes on Java 17+,
     * so these types are written as their ISO text instead.
     */
    private static <T> TypeAdapter<T> isoAdapter(Function<T, String> format, Function<String, T> parse) {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, T value) throws IOException {
                out.value(format.apply(value));
            }

            @Override
            public T read(JsonReader in) throws IOException {
                if (in.peek() != JsonToken.STRING) {
                    throw new JsonParseException("Expected a date string at " + in.getPath());
                }
                try {
                    return parse.apply(in.nextString());
                } catch (RuntimeException e) {
                    throw new JsonParseException("Bad date at " + in.getPath(), e);
                }
            }
        };
    }
}
