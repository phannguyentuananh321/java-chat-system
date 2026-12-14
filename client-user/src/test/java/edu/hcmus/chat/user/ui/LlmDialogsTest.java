package edu.hcmus.chat.user.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class LlmDialogsTest {

    @Test
    void suggestionDialogStartsEmptyAndAppliesChosenSuggestion() {
        LlmSuggestionDialog dialog = new LlmSuggestionDialog(null,
                List.of("Gợi ý một", "Gợi ý hai", "Gợi ý ba"));
        try {
            assertNull(dialog.getSelectedSuggestion());
            dialog.applySuggestionAt(1);
            assertEquals("Gợi ý hai", dialog.getSelectedSuggestion());
        } finally {
            dialog.dispose();
        }
    }

    @Test
    void rewriteDialogStartsUnacceptedAndExposesRewrittenText() {
        LlmRewriteDialog dialog = new LlmRewriteDialog(null, "bản nháp gốc", "bản đã sửa");
        try {
            assertFalse(dialog.isAccepted());
            assertEquals("bản đã sửa", dialog.getRewrittenText());
        } finally {
            dialog.dispose();
        }
    }
}
