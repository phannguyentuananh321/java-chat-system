package edu.hcmus.chat.user.ui.components;

import org.junit.jupiter.api.Test;

import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatBubblePanelTest {

    private static MouseEvent click(ChatBubblePanel bubble, int button) {
        return new MouseEvent(bubble, MouseEvent.MOUSE_CLICKED, 0L, 0, 5, 5, 1, false, button);
    }

    @Test
    void leftClickRequestsPopupWhenNotInSelectionMode() {
        ChatBubblePanel bubble = new ChatBubblePanel(42L, 8, "Bob Nguyen", "hello", "09:00", false);
        AtomicInteger popups = new AtomicInteger();
        bubble.setOnPopupRequest(event -> popups.incrementAndGet());

        bubble.handleBubbleClick(click(bubble, MouseEvent.BUTTON1));

        assertEquals(1, popups.get(), "clicking a message must ask for its operations popup");
        assertEquals(42L, bubble.getMessageId());
        assertEquals(8, bubble.getSenderId());
        assertFalse(bubble.isMine());
    }

    @Test
    void leftClickTogglesSelectionWhenSelectable() {
        ChatBubblePanel bubble = new ChatBubblePanel(7L, 7, "Tôi", "mine", "09:00", true);
        AtomicInteger popups = new AtomicInteger();
        AtomicLong toggledId = new AtomicLong(-1);
        bubble.setOnPopupRequest(event -> popups.incrementAndGet());
        bubble.setSelectable(true, toggledId::set);

        bubble.handleBubbleClick(click(bubble, MouseEvent.BUTTON1));

        assertTrue(bubble.isSelected());
        assertEquals(7L, toggledId.get());
        assertEquals(0, popups.get(), "no popup while multi-selecting");
        assertTrue(bubble.isMine());
    }
}
