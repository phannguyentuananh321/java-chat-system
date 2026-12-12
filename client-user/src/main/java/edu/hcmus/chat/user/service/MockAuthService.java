package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.session.SessionValidationResult;

import java.time.LocalDate;

/**
 * Hiện thực AuthService dùng dữ liệu mẫu cho Phiên bản 1.
 */
public class MockAuthService implements AuthService {

    @Override
    public boolean login(String username, String password) {
        // Cho phép đăng nhập thử nghiệm thành công
        return username != null && !username.trim().isEmpty() && password != null && !password.isEmpty();
    }

    @Override
    public boolean register(String username, String password, String fullName, String email, String address, LocalDate dateOfBirth, GenderType gender) {
        return true;
    }

    @Override
    public boolean requestPasswordReset(String email) {
        return email != null && email.contains("@");
    }

    @Override
    public boolean confirmPasswordReset(String token, String newPassword) {
        return token != null && !token.isBlank() && newPassword != null && !newPassword.isEmpty();
    }

    @Override
    public boolean changePassword(String username, String oldPassword, String newPassword) {
        return true;
    }

    @Override
    public boolean changePassword(String username, String oldPassword, String newPassword, long currentSessionId) {
        return true;
    }

    @Override
    public LogoutResult logout() {
        return LogoutResult.SUCCESS;
    }

    @Override
    public LogoutResult logout(long sessionId) {
        return LogoutResult.SUCCESS;
    }

    @Override
    public SessionValidationResult validateSession() {
        return SessionValidationResult.VALID;
    }

    @Override
    public SessionValidationResult validateSession(long expectedSessionId) {
        return SessionValidationResult.VALID;
    }

    @Override
    public SessionValidationResult touchSession() {
        return SessionValidationResult.VALID;
    }

    @Override
    public SessionValidationResult touchSession(long expectedSessionId) {
        return SessionValidationResult.VALID;
    }
}
