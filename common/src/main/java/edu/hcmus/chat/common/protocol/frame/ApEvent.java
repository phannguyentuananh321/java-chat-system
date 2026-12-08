package edu.hcmus.chat.common.protocol.frame;

/**
 * "AP-1.0 EVENT &lt;event_name&gt;" plus headers and body.
 * One-way: the server sends it to a client's event listener, nothing answers it.
 */
public class ApEvent extends ApFrame {

    public static final String KEYWORD = "EVENT";

    private final String name;

    public ApEvent(String name) {
        if (name == null || name.isBlank() || name.contains(" ") || name.contains("\r") || name.contains("\n")) {
            throw new IllegalArgumentException("Event name must be one word: " + name);
        }
        this.name = name;
    }

    public String name() {
        return name;
    }

    @Override
    public String startLineContent() {
        return KEYWORD + " " + name;
    }
}
