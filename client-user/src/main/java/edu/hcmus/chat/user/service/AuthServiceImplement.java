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
            // Only ACTIVE accounts may log in, not merely non-LOCKED ones.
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
     * Loads the decrypted private key into memory after a successful login. Accounts
     * without a key pair yet (or whose password was just reset, making the old key
     * undecryptable) get a fresh key pair generated and stored; encrypted group history
     * under the old key then becomes unreadable — an inherent E2EE limitation
     * with no key recovery; plain login/chat are unaffected.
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
        // Validate at the Service layer before touching DB/BCrypt: username format,
        // shared password policy, non-blank full name, properly formatted email.
        // Passwords are never trimmed before checking.
        if (!InputValidator.isValidUsername(username) || !PasswordPolicy.isValid(password)
                || InputValidator.isBlank(fullName) || !InputValidator.isValidEmail(email)
                || (dateOfBirth != null && dateOfBirth.isAfter(LocalDate.now(clock)))) {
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
            // No pre-check: the DB UNIQUE constraint also handles the case of
            // two people registering the same email at the same moment.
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
        Long sentPendingRequestId = null;

        try {
            Optional<User> maybeUser = userDao.findByEmail(normalizedEmail);
            if (maybeUser.isEmpty()) {
                // Never reveals whether the email exists.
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

            // Transaction 1 (commits before sending mail, holding no lock while
            // SMTP runs): rate-limit check under the user-row lock, invalidate stale
            // pending requests, and store the pending temporary password's hash.
            // The old password stays valid until activation in transaction 2.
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
                // SMTP error or timeout (even if the mail may have slipped through
                // to the server): treat as not sent, invalidate the pending request
                // and keep the old password. Never report success
                // without proof the SMTP server accepted the message.
                try {
                    resetRequestDao.invalidateById(pendingRequestId, clock.instant());
                } catch (DataAccessException invalidateError) {
                    LOGGER.log(Level.WARNING,
                            "Không vô hiệu hoá được yêu cầu đặt lại mật khẩu sau lỗi gửi mail", invalidateError);
                }
                return false;
            }

            sentPendingRequestId = pendingRequestId;

            // Transaction 2: activates only if the pending request is still valid and
            // not superseded/invalidated; password change, session closing and
            // pending consumption happen in this single transaction.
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
            if (!activated) {
                invalidatePendingQuietly(sentPendingRequestId);
            }
            return activated;
        } catch (DataAccessException e) {
            // Transaction rolled back: password and sessions keep their previous state.
            // If the mail was already accepted, drop the pending row so the
            // dead temporary password cannot be mistaken for a usable one.
            invalidatePendingQuietly(sentPendingRequestId);
            return false;
        }
    }

    private void invalidatePendingQuietly(Long pendingRequestId) {
        if (pendingRequestId == null) {
            return;
        }
        try {
            resetRequestDao.invalidateById(pendingRequestId, clock.instant());
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Không vô hiệu hoá được yêu cầu đặt lại mật khẩu tồn đọng", e);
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

        // Session ownership verification happens inside the changePassword
        // transaction to avoid TOCTOU.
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
                if (BCrypt.checkpw(newPassword, user.passwordHash())) {
                    return false;
                }

                // Update the password first, then revoke other sessions. If either
                // step fails, rollback prevents wrongful session revocation.
                int updated = userDao.updatePasswordByUserId(connection, user.userId(), newPasswordHash, false);
                if (updated != 1) {
                    throw new DataAccessException("Không cập nhật được mật khẩu, huỷ transaction");
                }

                // Re-encrypt the private key with the new password in the same transaction
                // so the next login can still unlock it; failure here rolls back
                // the whole password change instead of stranding the key under the old password.
                var privateKey = UserKeyHolder.getPrivateKey(user.userId());
                boolean hasStoredKey = user.encryptedPrivateKey() != null && !user.encryptedPrivateKey().isBlank();
                if (hasStoredKey && privateKey == null) {
                    throw new DataAccessException("Không nạp được khoá riêng hiện tại, huỷ transaction");
                }
                if (privateKey != null && hasStoredKey) {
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
        // Clear local state only if the session to close is still the current one.
        // Prevents a late-finishing background revocation from signing out
        // a newly logged-in session by mistake.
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
     * Verifies session {@code expectedSessionId}. Returns {@code SUPERSEDED} immediately when
     * the current session differs, before touching the DB or {@link SessionContext},
     * so a stale session's background worker cannot affect the new session.
     *
     * <p>Returns {@code UNVERIFIABLE} when the DB cannot be read/written; deliberately
     * does <b>not</b> {@code signOut()} so the monitor can retry.</p>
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

            // The session may have been logged out/replaced while reading the DB.
            if (SessionContext.currentSessionId() != expectedSessionId) {
                return SessionValidationResult.SUPERSEDED;
            }

            if (touch) {
                sessionDao.touch(expectedSessionId, now);
            }
            return SessionValidationResult.VALID;
        } catch (DataAccessException e) {
            // Validity is unknown yet; the caller tracks this and
            // fails safe if it persists.
            return SessionValidationResult.UNVERIFIABLE;
        }
    }

    private void closeExpiredSession(long sessionId, Instant now) {
        try {
            sessionDao.closeSession(sessionId, now);
        } catch (DataAccessException e) {
            // The session is expired by policy; closing it or not does not make
            // it reusable. Logged for later cleanup.
            LOGGER.log(Level.FINE, "Không đóng được phiên đã hết hạn " + sessionId, e);
        }
    }

    private LogoutResult closeSessionQuietly(long sessionId) {
        try {
            sessionDao.closeSession(sessionId, clock.instant());
            return LogoutResult.SUCCESS;
        } catch (DataAccessException e) {
            // Local session cleared; the server session will expire on its own.
            return LogoutResult.LOCAL_SESSION_CLEARED_DB_ERROR;
        }
    }

    private void bestEffortCleanupHistory(Instant now) {
        try {
            resetRequestDao.deleteHistoryOlderThan(now.minus(SessionPolicy.RESET_HISTORY_RETENTION));
        } catch (DataAccessException ignored) {
            // Cleanup is best-effort and must never block a reset request.
        }
    }
}
