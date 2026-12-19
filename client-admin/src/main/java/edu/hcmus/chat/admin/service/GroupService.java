package edu.hcmus.chat.admin.service;

import edu.hcmus.chat.admin.dao.GroupDao;
import edu.hcmus.chat.admin.dao.GroupSortOrder;
import edu.hcmus.chat.admin.model.GroupMemberRecord;
import edu.hcmus.chat.admin.model.GroupRecord;
import edu.hcmus.chat.common.model.MemberRole;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin requirement 3: group chats, their members and their group admins.
 * The admin only looks here; groups are managed by their own members in the user app.
 */
public class GroupService {

    private final GroupDao groupDao;

    public GroupService() {
        this(new GroupDao());
    }

    public GroupService(GroupDao groupDao) {
        this.groupDao = groupDao;
    }

    public List<GroupRecord> getGroups(String keyword, GroupSortOrder sortOrder) throws ServiceException {
        try {
            return groupDao.findGroups(keyword, sortOrder);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Everyone in the group, group admins included (requirement 3c).
     */
    public List<GroupMemberRecord> getMembers(int conversationId) throws ServiceException {
        try {
            return groupDao.findMembers(conversationId);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Only the group admins (requirement 3d), picked out of a member list.
     */
    public List<GroupMemberRecord> getAdmins(List<GroupMemberRecord> members) {
        List<GroupMemberRecord> admins = new ArrayList<>();
        for (GroupMemberRecord member : members) {
            if (member.role() == MemberRole.ADMIN) {
                admins.add(member);
            }
        }
        return admins;
    }
}
