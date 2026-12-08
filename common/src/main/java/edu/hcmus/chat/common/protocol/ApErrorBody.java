package edu.hcmus.chat.common.protocol;

/**
 * Body of every error response: {"message": "..."}.
 */
public record ApErrorBody(String message) {
}
