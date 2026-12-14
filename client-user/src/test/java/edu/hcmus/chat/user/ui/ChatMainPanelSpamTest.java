package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatMainPanelSpamTest {

    private static DummyMessage message(long id, int senderId, String senderName) {
        return new DummyMessage(id, senderId, senderName, "tin " + id, "09:00", senderId == 7);
    }

    @Test
    void candidatesExcludeSelfAndKeepFirstAppearanceOrder() {
        var candidates = ChatMainPanel.spamReportCandidates(List.of(
                message(1, 7, "Tôi"),
                message(2, 8, "Bob Nguyen"),
                message(3, 9, "Carol Tran"),
                message(4, 8, "Bob Nguyen"),
                message(5, 7, "Tôi")), 7);

        assertEquals(Map.of(8, "Bob Nguyen", 9, "Carol Tran"), candidates);
        assertEquals(List.of(8, 9), List.copyOf(candidates.keySet()));
    }

    @Test
    void candidatesEmptyWhenOnlySelfSpokeOrInputMissing() {
        assertTrue(ChatMainPanel.spamReportCandidates(List.of(message(1, 7, "Tôi")), 7).isEmpty());
        assertTrue(ChatMainPanel.spamReportCandidates(List.of(), 7).isEmpty());
        assertTrue(ChatMainPanel.spamReportCandidates(null, 7).isEmpty());
    }
}
