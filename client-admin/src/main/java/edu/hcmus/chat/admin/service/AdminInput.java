package edu.hcmus.chat.admin.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

/**
 * Checks the text the admin types into the filter bars (dates and counts)
 * and turns it into values for the DAOs. Shared by the report services.
 */
final class AdminInput {

    // uuuu + STRICT so dates like 31/02/2026 are rejected instead of being rolled over
    private static final DateTimeFormatter DATE_INPUT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);

    private AdminInput() {
        // static helpers only
    }

    /**
     * Empty text gives null (no limit on that side).
     *
     * @param fieldName shown in the error, e.g. "Từ ngày"
     */
    static LocalDate parseDate(String text, String fieldName) throws ServiceException {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(text, DATE_INPUT);
        } catch (DateTimeParseException e) {
            throw new ServiceException(fieldName + " phải có dạng dd/MM/yyyy, ví dụ 15/05/2026.");
        }
    }

    /**
     * Like parseDate, but the date can't be left empty.
     */
    static LocalDate parseRequiredDate(String text, String fieldName) throws ServiceException {
        LocalDate date = parseDate(text, fieldName);
        if (date == null) {
            throw new ServiceException("Vui lòng nhập " + fieldName.toLowerCase() + ".");
        }
        return date;
    }

    /**
     * Either side may be null; when both are set, "from" can't be after "to".
     */
    static void checkRange(LocalDate from, LocalDate to) throws ServiceException {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ServiceException("Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.");
        }
    }

    /**
     * The number next to the "=, <, >" picker. Empty text gives null (no count filter).
     */
    static Integer parseCount(String text) throws ServiceException {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            int count = Integer.parseInt(text);
            if (count < 0) {
                throw new ServiceException("Số lượng không được âm.");
            }
            return count;
        } catch (NumberFormatException e) {
            throw new ServiceException("Số lượng phải là số nguyên, ví dụ 3.");
        }
    }
}
