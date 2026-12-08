package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.*;

public interface UserDao {
    User findByUsername(String username);
    boolean insertUser(User user, String passwordHash);
    boolean updatePasswordByEmail(String email, String newPasswordHash);
    boolean updatePasswordByUsername(String username, String newPasswordHash);
}
