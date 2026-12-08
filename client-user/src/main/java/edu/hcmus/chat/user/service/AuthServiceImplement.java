package edu.hcmus.chat.user.service;
import edu.hcmus.chat.common.model.*;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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

        String hashedPassword = hashPassword(password);
        return hashedPassword.equals(user.passwordHash());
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

        String passwordHash = hashPassword(password);
        return userDao.insertUser(newUser, passwordHash);
    }

    private String hashPassword(String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(password.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hashBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Không tìm thấy thuật toán băm SHA-256", e);
        }
    }

    @Override 
    public boolean resetPassword(String email) {
        if (email == null || email.trim().isEmpty() || !email.contains("@")) {
            return false;
        }
        String tempPassword = "Reset@" + (int) (Math.random() * 9000 + 1000);
        String passwordHash = hashPassword(tempPassword);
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

        if (!hashPassword(oldPassword).equalsIgnoreCase(user.passwordHash())) {
            return false;
        }

        return userDao.updatePasswordByUsername(username.trim(), hashPassword(newPassword));
    }
}
