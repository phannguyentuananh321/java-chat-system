package edu.hcmus.chat.user.dao;

/**
 * Chạy một khối việc trong transaction.
 *
 * <p>Được tách thành interface để unit test có thể thay bằng bản giả lập
 * (snapshot / rollback trên kho dữ liệu trong bộ nhớ).</p>
 */
public interface TransactionManager {

    /**
     * Chạy {@code work} với một connection đang ở chế độ transaction.
     * Commit khi thành công, rollback khi có exception.
     */
    <T> T inTransaction(TransactionWork<T> work);
}
