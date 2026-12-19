package edu.hcmus.chat.admin.dao;

/**
 * The "=, <, >" choice of the count filters (admin requirements 7c and 8c).
 * Same order as the picker in the UI. Each value maps to a fixed SQL operator,
 * so text from the UI never ends up inside the SQL string.
 */
public enum CountComparison {
    EQUAL("="),
    LESS_THAN("<"),
    GREATER_THAN(">");

    private final String sqlOperator;

    CountComparison(String sqlOperator) {
        this.sqlOperator = sqlOperator;
    }

    public String sqlOperator() {
        return sqlOperator;
    }
}
