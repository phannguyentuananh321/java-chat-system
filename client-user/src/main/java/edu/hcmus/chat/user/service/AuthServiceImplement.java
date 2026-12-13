package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.common.model.UserSession;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.PasswordResetTokenDao;
import edu.hcmus.chat.user.dao.PasswordResetTokenDaoImplement;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.SessionDaoImplement;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.security.TokenUtil;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.validation.InputValidator;
import edu.hcmus.chat.user.validation.PasswordPolicy;
import edu.hcmus.chat.user.session.SessionPolicy;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.mindrot.jbcrypt.BCrypt;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AuthServiceImplement implements AuthService {

    private static final Logger LOGGER = Logger.getLogger(AuthServiceImplement.class.getName());

    private static final int BCRYPT_ROUNDS = 12;

    private final UserDao userDao;
    private final SessionDao sessionDao;
    private final PasswordResetTokenDao resetTokenDao;
    private final TransactionManager transactionManager;
    private final EmailSender emailSender;
    private final Clock clock;

    public AuthServiceImplement() {
        this(new UserDaoImplement(),
                new SessionDaoImplement(),
                new PasswordResetTokenDaoImplement(),
                new JdbcTransactionManager(),
                new OutboxEmailSender(),
                Clock.systemUTC());
    }

    public AuthServiceImplement(UserDao userDao,
                                SessionDao sessionDao,
                                PasswordResetTokenDao resetTokenDao,
                                TransactionManager transactionManager,
                                EmailSender emailSender,
                                Clock clock) {
        this.userDao = userDao;
        this.sessionDao = sessionDao;
        this.resetTokenDao = resetTokenDao;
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
            return true;
        } catch (IllegalArgumentException | DataAccessException e) {
            return false;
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

        User newUser = new User(
                0,
                username.trim(),
                fullName.trim(),
                email.trim(),
                address != null ? address.trim() : "",
                dateOfBirth,
                gender != null ? gender : GenderType.OTHER,
                AccountStatus.ACTIVE,
                UserRole.USER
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

            String rawToken = TokenUtil.newToken();
            String tokenHash = TokenUtil.sha256Hex(rawToken);

            boolean created = transactionManager.inTransaction(connection -> {
                // Khoá dòng người dùng để hai yêu cầu đồng thời không cùng lọt rate limit.
                userDao.findByIdForUpdate(connection, user.userId())
                        .orElseThrow(() -> new DataAccessException("Người dùng không còn tồn tại"));

                int inCooldown = resetTokenDao.countRequestsSince(
                        connection, user.userId(), now.minus(SessionPolicy.RESET_REQUEST_COOLDOWN));
                int inWindow = resetTokenDao.countRequestsSince(
                        connection, user.userId(), now.minus(SessionPolicy.RESET_REQUEST_WINDOW));

                if (inCooldown > 0 || inWindow >= SessionPolicy.RESET_MAX_REQUESTS_PER_WINDOW) {
                    return false;
                }

                resetTokenDao.insertToken(connection, user.userId(), tokenHash, now,
                        now.plus(SessionPolicy.RESET_TOKEN_TTL));
                return true;
            });

            if (!created) {
                return false;
            }

            try {
                emailSender.sendResetToken(user.email(), rawToken);
                return true;
            } catch (Exception deliveryError) {
                // Không để token sống tiếp khi email không gửi được.
                resetTokenDao.invalidateByTokenHash(tokenHash, clock.instant());
                return false;
            }
        } catch (DataAccessException e) {
            return false;
        }
    }

    @Override
    public boolean confirmPasswordReset(String token, String newPassword) {
        if (InputValidator.isBlank(token) || !PasswordPolicy.isValid(newPassword)) {
            return false;
        }

        String tokenHash = TokenUtil.sha256Hex(token.trim());
        String newPasswordHash = BCrypt.hashpw(newPassword, BCrypt.gensalt(BCRYPT_ROUNDS));
        Instant now = clock.instant();

        try {
            return transactionManager.inTransaction(connection -> {
                Optional<PasswordResetTokenDao.ResetToken> maybeToken =
                        resetTokenDao.findForUpdate(connection, tokenHash);
                if (maybeToken.isEmpty()) {
                    return false;
                }

                PasswordResetTokenDao.ResetToken resetToken = maybeToken.get();
                if (resetToken.isConsumed()) {
                    return false;
                }
                if (resetToken.attempts() >= SessionPolicy.RESET_MAX_ATTEMPTS) {
                    return false;
                }
                if (!resetToken.expiresAt().isAfter(now)) {
                    resetTokenDao.incrementAttempts(connection, resetToken.tokenId());
                    return false;
                }

                // Tiêu thụ token, đổi mật khẩu và đóng phiên nằm trong cùng transaction.
                // Bất kỳ bước nào lỗi sẽ rollback, nên token không bị mất và phiên
                // không bị đóng khi mật khẩu chưa thực sự đổi.
                if (!resetTokenDao.consume(connection, resetToken.tokenId(), now)) {
                    return false;
                }

                int updated = userDao.updatePasswordByUserId(
                        connection, resetToken.userId(), newPasswordHash, false);
                if (updated != 1) {
                    throw new DataAccessException("Không cập nhật được mật khẩu, huỷ transaction");
                }

                sessionDao.closeAllSessions(connection, resetToken.userId(), now);
                resetTokenDao.invalidateRemaining(connection, resetToken.userId(), resetToken.tokenId(), now);
                return true;
            });
        } catch (DataAccessException e) {
            // Transaction đã rollback: token, phiên và mật khẩu giữ nguyên trạng thái cũ.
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
        SessionContext.signOut();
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
        SessionContext.signOutIfCurrent(sessionId);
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
            resetTokenDao.deleteHistoryOlderThan(now.minus(SessionPolicy.RESET_HISTORY_RETENTION));
        } catch (DataAccessException ignored) {
            // Dọn dẹp là việc phụ, không được chặn yêu cầu đặt lại mật khẩu.
        }
    }
}
