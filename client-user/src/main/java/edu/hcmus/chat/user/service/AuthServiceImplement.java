package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.common.model.UserSession;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.PasswordResetRequestDao;
import edu.hcmus.chat.user.dao.PasswordResetRequestDaoImplement;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.SessionDaoImplement;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.security.GroupCrypto;
import edu.hcmus.chat.user.security.RandomPasswordGenerator;
import edu.hcmus.chat.user.security.UserKeyHolder;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.validation.InputValidator;
import edu.hcmus.chat.user.validation.PasswordPolicy;
import edu.hcmus.chat.user.session.SessionPolicy;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.mindrot.jbcrypt.BCrypt;

import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AuthServiceImplement implements AuthService {

    private static final Logger LOGGER = Logger.getLogger(AuthServiceImplement.class.getName());

    private static final int BCRYPT_ROUNDS = 12;
    private static final RandomPasswordGenerator PASSWORD_GENERATOR = new RandomPasswordGenerator();

    private final UserDao userDao;
    private final SessionDao sessionDao;
    private final PasswordResetRequestDao resetRequestDao;
    private final TransactionManager transactionManager;
    private final EmailSender emailSender;
    private final Clock clock;

    public AuthServiceImplement() {
        this(new UserDaoImplement(),
                new SessionDaoImplement(),
                new PasswordResetRequestDaoImplement(),
                new JdbcTransactionManager(),
                EmailSenderFactory.createFromEnvironment(),
                Clock.systemUTC());
    }

    public AuthServiceImplement(UserDao userDao,
                                SessionDao sessionDao,
                                PasswordResetRequestDao resetRequestDao,
                                TransactionManager transactionManager,
                                EmailSender emailSender,
                                Clock clock) {
        this.userDao = userDao;
        this.sessionDao = sessionDao;
        this.resetRequestDao = resetRequestDao;
        this.transactionManager = transactionManager;
        this.emailSender = emailSender;
        this.clock = clock;
    }

    @Override
    public boolean login(String username, String password) {
        if (InputValidator.isBlank(username) || password == null || password.isEmpty()) {
            return false;
        }

        try {
            Optional<User> maybeUser = userDao.findByUsername(username.trim());
            if (maybeUser.isEmpty()) {
                return false;
            }

            User user = maybeUser.get();
            // Chỉ trạng thái ACTIVE mới được đăng nhập, không chỉ loại trừ LOCKED.
            if (user.accountStatus() != AccountStatus.ACTIVE) {
                return false;
            }
            if (!BCrypt.checkpw(password, user.passwordHash())) {
                return false;
            }

            long sessionId = sessionDao.createSession(user.userId(), clock.instant());
            SessionContext.signIn(user.userId(), user.username(), sessionId);
            unlockPrivateKeyFor(user, password);
            return true;
        } catch (IllegalArgumentException | DataAccessException e) {
            return false;
        }
    }

    /**
     * Nạp khoá riêng đã giải mã vào bộ nhớ sau đăng nhập thành công. Tài khoản
     * cũ chưa có cặp khoá (hoặc mật khẩu vừa bị đặt lại qua email khiến khoá cũ
     * không mở được nữa) sẽ được sinh cặp khoá mới và lưu lại; lịch sử nhóm đã
     * mã hoá bằng khoá cũ khi đó không đọc được nữa — giới hạn cố hữu của E2EE
     * không có khôi phục khoá, không ảnh hưởng đăng nhập/chat thường.
     */
    private void unlockPrivateKeyFor(User user, String password) {
        try {
            String encrypted = user.encryptedPrivateKey();
            if (encrypted != null && !encrypted.isBlank()) {
                try {
                    UserKeyHolder.putPrivateKey(user.userId(), GroupCrypto.unlockPrivateKey(encrypted, password));
                    return;
                } catch (GeneralSecurityException unlockFailed) {
                    LOGGER.log(Level.WARNING,
                            "Không giải mã được khoá riêng (mật khẩu có thể vừa bị đặt lại); tạo cặp khoá mới", unlockFailed);
                }
            }
            GroupCrypto.UserKeyPair keyPair = GroupCrypto.generateUserKeyPair(password);
            userDao.updateUserKeys(user.userId(), keyPair.publicKeyBase64(), keyPair.encryptedPrivateKeyBase64());
            UserKeyHolder.putPrivateKey(user.userId(),
                    GroupCrypto.unlockPrivateKey(keyPair.encryptedPrivateKeyBase64(), password));
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Không nạp được khoá riêng cho người dùng " + user.userId(), e);
        }
    }

    @Override
    public boolean register(String username, String password, String fullName, String email, String address,
                            LocalDate dateOfBirth, GenderType gender) {
        // Kiểm tra tại Service trước khi chạm DB/BCrypt: username đúng định
        // dạng, mật khẩu đạt chính sách dùng chung, họ tên không rỗng, email
        // đúng định dạng cơ bản. Mật khẩu không trim trước khi kiểm tra.
        if (!InputValidator.isValidUsername(username) || !PasswordPolicy.isValid(password)
                || InputValidator.isBlank(fullName) || !InputValidator.isValidEmail(email)) {
            return false;
        }

        GroupCrypto.UserKeyPair keyPair;
        try {
            keyPair = GroupCrypto.generateUserKeyPair(password);
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không tạo được cặp khoá mã hoá khi đăng ký", e);
            return false;
        }

        User newUser = new User(
                0,
                username.trim(),
                "",
                false,
                fullName.trim(),
                email.trim(),
                address != null ? address.trim() : "",
                dateOfBirth,
                gender != null ? gender : GenderType.OTHER,
                AccountStatus.ACTIVE,
                UserRole.USER,
                keyPair.publicKeyBase64(),
                keyPair.encryptedPrivateKeyBase64(),
                null,
                null,
                null
        );

        String passwordHash = BCrypt.hashpw(password, BCrypt.gensalt(BCRYPT_ROUNDS));
        try {
            // Không kiểm tra trước: UNIQUE constraint ở CSDL xử lý cả trường hợp
            // hai người cùng đăng ký một email tại cùng thời điểm.
            userDao.insertUser(newUser, passwordHash);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        } catch (DataAccessException e) {
            return false;
        }
    }

    @Override
    public boolean requestPasswordReset(String email) {
        if (!InputValidator.isValidEmail(email)) {
            return false;
        }
        String normalizedEmail = email.trim();

        try {
            Optional<User> maybeUser = userDao.findByEmail(normalizedEmail);
            if (maybeUser.isEmpty()) {
                // Không tiết lộ email có tồn tại hay không.
                return true;
            }

            User user = maybeUser.get();
            if (user.accountStatus() != AccountStatus.ACTIVE) {
                return true;
            }

            Instant now = clock.instant();
            bestEffortCleanupHistory(now);

            String temporaryPassword = PASSWORD_GENERATOR.generate();
            String pendingPasswordHash = BCrypt.hashpw(temporaryPassword, BCrypt.gensalt(BCRYPT_ROUNDS));

            // Transaction 1 (commit trước khi gửi mail, không giữ lock lúc chờ
            // SMTP): kiểm tra rate limit dưới khoá dòng user, vô hiệu hoá các
            // yêu cầu chờ cũ và lưu hash của mật khẩu tạm đang chờ kích hoạt.
            // Mật khẩu cũ vẫn hiệu lực cho tới khi kích hoạt ở transaction 2.
            Long pendingRequestId = transactionManager.inTransaction(connection -> {
                userDao.findByIdForUpdate(connection, user.userId())
                        .orElseThrow(() -> new DataAccessException("Người dùng không còn tồn tại"));

                int inCooldown = resetRequestDao.countRequestsSince(
                        connection, user.userId(), now.minus(SessionPolicy.RESET_REQUEST_COOLDOWN));
                int inWindow = resetRequestDao.countRequestsSince(
                        connection, user.userId(), now.minus(SessionPolicy.RESET_REQUEST_WINDOW));

                if (inCooldown > 0 || inWindow >= SessionPolicy.RESET_MAX_REQUESTS_PER_WINDOW) {
                    return null;
                }

                resetRequestDao.invalidateRemaining(connection, user.userId(), -1L, now);
                return resetRequestDao.insertPending(connection, user.userId(), pendingPasswordHash, now,
                        now.plus(SessionPolicy.RESET_PENDING_TTL));
            });

            if (pendingRequestId == null) {
                return false;
            }

            try {
                emailSender.sendTemporaryPassword(user.email(), temporaryPassword);
            } catch (Exception deliveryError) {
                // SMTP lỗi hoặc timeout (kể cả khi mail có thể đã lọt được
                // tới máy chủ): coi như chưa gửi được, vô hiệu hoá yêu cầu
                // chờ và giữ nguyên mật khẩu cũ. Tuyệt đối không báo thành
                // công khi chưa có bằng chứng SMTP chấp nhận thư.
                try {
                    resetRequestDao.invalidateById(pendingRequestId, clock.instant());
                } catch (DataAccessException invalidateError) {
                    LOGGER.log(Level.WARNING,
                            "Không vô hiệu hoá được yêu cầu đặt lại mật khẩu sau lỗi gửi mail", invalidateError);
                }
                return false;
            }

            // Transaction 2: chỉ kích hoạt khi yêu cầu chờ còn hiệu lực và
            // chưa bị thay thế/vô hiệu hoá; đổi mật khẩu, đóng mọi phiên và
            // tiêu thụ yêu cầu nằm trong cùng một transaction.
            Instant activationTime = clock.instant();
            boolean activated = transactionManager.inTransaction(connection -> {
                Optional<PasswordResetRequestDao.PendingReset> maybePending =
                        resetRequestDao.findPendingForUpdate(connection, pendingRequestId);
                if (maybePending.isEmpty()) {
                    return false;
                }
                PasswordResetRequestDao.PendingReset pending = maybePending.get();
                if (pending.isConsumed() || !pending.expiresAt().isAfter(activationTime)) {
                    return false;
                }

                int updated = userDao.updatePasswordByUserId(
                        connection, pending.userId(), pending.pendingPasswordHash(), false);
                if (updated != 1) {
                    throw new DataAccessException("Không cập nhật được mật khẩu, huỷ transaction");
                }

                sessionDao.closeAllSessions(connection, pending.userId(), activationTime);
                if (!resetRequestDao.consume(connection, pending.requestId(), activationTime)) {
                    throw new DataAccessException("Không tiêu thụ được yêu cầu đặt lại mật khẩu, huỷ transaction");
                }
                resetRequestDao.invalidateRemaining(
                        connection, pending.userId(), pending.requestId(), activationTime);
                return true;
            });
            return activated;
        } catch (DataAccessException e) {
            // Transaction đã rollback: mật khẩu và phiên giữ nguyên trạng thái cũ.
            return false;
        }
    }

    @Override
    public boolean changePassword(String username, String oldPassword, String newPassword) {
        if (!SessionContext.isOperational()) {
            return false;
        }

        String currentUsername = SessionContext.currentUsername();
        long sessionId = SessionContext.currentSessionId();
        if (currentUsername == null || username == null
                || !currentUsername.equals(username.trim()) || sessionId <= 0) {
            return false;
        }

        // Việc xác minh phiên thuộc đúng tài khoản được thực hiện bên trong
        // transaction của changePassword(...) để tránh TOCTOU.
        return changePassword(currentUsername, oldPassword, newPassword, sessionId);
    }

    @Override
    public boolean changePassword(String username, String oldPassword, String newPassword, long currentSessionId) {
        if (InputValidator.isBlank(username) || oldPassword == null || oldPassword.isEmpty()
                || !PasswordPolicy.isValid(newPassword)
                || currentSessionId <= 0) {
            return false;
        }

        String newPasswordHash = BCrypt.hashpw(newPassword, BCrypt.gensalt(BCRYPT_ROUNDS));
        Instant now = clock.instant();

        try {
            return transactionManager.inTransaction(connection -> {
                Optional<User> maybeUser = userDao.findByUsernameForUpdate(connection, username.trim());
                if (maybeUser.isEmpty()) {
                    return false;
                }

                User user = maybeUser.get();
                Optional<UserSession> maybeSession =
                        sessionDao.findByIdForUpdate(connection, currentSessionId);
                if (maybeSession.isEmpty()) {
                    return false;
                }
                UserSession session = maybeSession.get();
                if (session.logoutAt() != null
                        || session.userId() != user.userId()
                        || SessionPolicy.isExpired(session, now)) {
                    return false;
                }

                if (user.accountStatus() != AccountStatus.ACTIVE) {
                    return false;
                }
                if (!BCrypt.checkpw(oldPassword, user.passwordHash())) {
                    return false;
                }

                // Cập nhật mật khẩu trước, rồi mới thu hồi phiên khác. Nếu một trong
                // hai bước lỗi, transaction rollback nên phiên không bị thu hồi oan.
                int updated = userDao.updatePasswordByUserId(connection, user.userId(), newPasswordHash, false);
                if (updated != 1) {
                    throw new DataAccessException("Không cập nhật được mật khẩu, huỷ transaction");
                }

                // Mã hoá lại khoá riêng bằng mật khẩu mới trong cùng transaction
                // để lần đăng nhập sau vẫn mở được khoá; lỗi ở bước này rollback
                // cả việc đổi mật khẩu thay vì để khoá riêng bị khoá theo mật khẩu cũ.
                var privateKey = UserKeyHolder.getPrivateKey(user.userId());
                if (privateKey != null && user.encryptedPrivateKey() != null && !user.encryptedPrivateKey().isBlank()) {
                    try {
                        String reEncrypted = GroupCrypto.encryptPrivateKey(privateKey, newPassword);
                        if (userDao.updateEncryptedPrivateKey(connection, user.userId(), reEncrypted) != 1) {
                            throw new DataAccessException("Không mã hoá lại được khoá riêng, huỷ transaction");
                        }
                    } catch (GeneralSecurityException e) {
                        throw new DataAccessException("Không mã hoá lại được khoá riêng, huỷ transaction", e);
                    }
                }

                sessionDao.closeOtherSessions(connection, user.userId(), currentSessionId, now);
                return true;
            });
        } catch (IllegalArgumentException | DataAccessException e) {
            return false;
        }
    }

    @Override
    public LogoutResult logout() {
        long sessionId = SessionContext.currentSessionId();
        Integer userId = SessionContext.currentUserId();
        SessionContext.signOut();
        if (userId != null) {
            UserKeyHolder.clearUser(userId);
        }
        if (sessionId <= 0) {
            return LogoutResult.SUCCESS;
        }
        return closeSessionQuietly(sessionId);
    }

    @Override
    public LogoutResult logout(long sessionId) {
        // Chỉ xoá trạng thái cục bộ nếu phiên cần đóng vẫn là phiên hiện tại.
        // Tránh trường hợp tác vụ thu hồi chạy nền kết thúc muộn và đăng xuất
        // nhầm một phiên mới vừa đăng nhập.
        Integer userId = SessionContext.currentUserId();
        boolean signedOut = SessionContext.signOutIfCurrent(sessionId);
        if (signedOut && userId != null) {
            UserKeyHolder.clearUser(userId);
        }
        if (sessionId <= 0) {
            return LogoutResult.SUCCESS;
        }
        return closeSessionQuietly(sessionId);
    }

    @Override
    public SessionValidationResult validateSession() {
        return validateSession(SessionContext.currentSessionId());
    }

    @Override
    public SessionValidationResult validateSession(long expectedSessionId) {
        return checkSession(expectedSessionId, false);
    }

    @Override
    public SessionValidationResult touchSession() {
        return touchSession(SessionContext.currentSessionId());
    }

    @Override
    public SessionValidationResult touchSession(long expectedSessionId) {
        return checkSession(expectedSessionId, true);
    }

    /**
     * Xác minh phiên {@code expectedSessionId}. Trả {@code SUPERSEDED} ngay khi
     * phiên hiện tại đã khác, trước khi chạm CSDL hay {@link SessionContext},
     * để worker nền của phiên cũ không thể tác động phiên mới.
     *
     * <p>Trả {@code UNVERIFIABLE} khi không đọc/ghi được CSDL; khi đó cố ý
     * <b>không</b> {@code signOut()} để monitor còn thử lại.</p>
     */
    private SessionValidationResult checkSession(long expectedSessionId, boolean touch) {
        if (expectedSessionId <= 0) {
            return SessionValidationResult.EXPIRED;
        }
        if (SessionContext.currentSessionId() != expectedSessionId) {
            return SessionValidationResult.SUPERSEDED;
        }

        Instant now = clock.instant();
        try {
            Optional<UserSession> maybeSession = sessionDao.findById(expectedSessionId);
            if (maybeSession.isEmpty() || maybeSession.get().logoutAt() != null) {
                SessionContext.signOutIfCurrent(expectedSessionId);
                return SessionValidationResult.EXPIRED;
            }

            UserSession session = maybeSession.get();
            if (SessionPolicy.isExpired(session, now)) {
                closeExpiredSession(expectedSessionId, now);
                SessionContext.signOutIfCurrent(expectedSessionId);
                return SessionValidationResult.EXPIRED;
            }

            // Phiên có thể đã bị logout/đăng nhập lại trong lúc đọc CSDL.
            if (SessionContext.currentSessionId() != expectedSessionId) {
                return SessionValidationResult.SUPERSEDED;
            }

            if (touch) {
                sessionDao.touch(expectedSessionId, now);
            }
            return SessionValidationResult.VALID;
        } catch (DataAccessException e) {
            // Chưa biết phiên còn hiệu lực hay không; caller theo dõi và
            // fail-safe nếu tình trạng kéo dài.
            return SessionValidationResult.UNVERIFIABLE;
        }
    }

    private void closeExpiredSession(long sessionId, Instant now) {
        try {
            sessionDao.closeSession(sessionId, now);
        } catch (DataAccessException e) {
            // Phiên đã hết hạn theo chính sách; đóng được hay không không làm
            // nó dùng lại được. Ghi log để còn dọn dẹp sau.
            LOGGER.log(Level.FINE, "Không đóng được phiên đã hết hạn " + sessionId, e);
        }
    }

    private LogoutResult closeSessionQuietly(long sessionId) {
        try {
            sessionDao.closeSession(sessionId, clock.instant());
            return LogoutResult.SUCCESS;
        } catch (DataAccessException e) {
            // Phiên cục bộ đã bị xoá; phiên máy chủ sẽ tự hết hạn.
            return LogoutResult.LOCAL_SESSION_CLEARED_DB_ERROR;
        }
    }

    private void bestEffortCleanupHistory(Instant now) {
        try {
            resetRequestDao.deleteHistoryOlderThan(now.minus(SessionPolicy.RESET_HISTORY_RETENTION));
        } catch (DataAccessException ignored) {
            // Dọn dẹp là việc phụ, không được chặn yêu cầu đặt lại mật khẩu.
        }
    }
}
