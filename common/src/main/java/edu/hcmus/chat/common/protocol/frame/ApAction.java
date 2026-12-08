package edu.hcmus.chat.common.protocol.frame;

/**
 * What a request wants. GET only reads (safe to repeat), SEND changes something.
 */
public enum ApAction {
    GET,
    SEND
}
