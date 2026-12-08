package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.*;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import org.mindrot.jbcrypt.BCrypt;

import java.time.LocalDate;

public class AuthServiceImplement implements AuthService {
    private final UserDao userDao = new UserDaoImplement();

    @Override
    public boolean login(String username, String password) {
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            return false;
        }

        User user = userDao.findByUsername(username);
        if (user == null) {
            return false;
        }

        if (user.accountStatus() == AccountStatus.LOCKED) {
            return false;
        }

        try {
            return BCrypt.checkpw(password, user.passwordHash());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public boolean register(String username, String password, String fullName, String email, String address, LocalDate dateOfBirth, GenderType gender) {
        if (username == null || username.trim().isEmpty() ||
            password == null || password.isEmpty() ||
            fullName == null || fullName.trim().isEmpty() ||
            email == null || email.trim().isEmpty()) {
            return false;
        }

        if (userDao.findByUsername(username.trim()) != null) {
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

        String passwordHash = BCrypt.hashpw(password, BCrypt.gensalt(12));
        return userDao.insertUser(newUser, passwordHash);
    }

    @Override
    public boolean resetPassword(String email) {
        if (email == null || email.trim().isEmpty() || !email.contains("@")) {
            return false;
        }
        String tempPassword = "Reset@" + (int) (Math.random() * 9000 + 1000);
        String passwordHash = BCrypt.hashpw(tempPassword, BCrypt.gensalt(12));
        boolean success = userDao.updatePasswordByEmail(email.trim(), passwordHash);
        if (success) {
            System.out.println(">>> Mật khẩu mới của " + email.trim() + " là: " + tempPassword);
        }
        return success;
    }

    @Override
    public boolean changePassword(String username, String oldPassword, String newPassword) {
        if (username == null || username.trim().isEmpty()
                || oldPassword == null || oldPassword.isEmpty()
                || newPassword == null || newPassword.isEmpty()) {
            return false;
        }

        User user = userDao.findByUsername(username.trim());
        if (user == null || user.accountStatus() == AccountStatus.LOCKED) {
            return false;
        }

        try {
            if (!BCrypt.checkpw(oldPassword, user.passwordHash())) {
                return false;
            }
        } catch (IllegalArgumentException e) {
            return false;
        }

        String newHash = BCrypt.hashpw(newPassword, BCrypt.gensalt(12));
        return userDao.updatePasswordByUsername(username.trim(), newHash);
    }
}
