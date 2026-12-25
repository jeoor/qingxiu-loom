package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Transaction-participating persistence for irreversible account erasure. */
public final class AccountRepository {
    private AccountRepository() { }

    public static void deleteAccountData(Connection con, long userId) throws SQLException {
        List<Long> works = ids(con, "SELECT id FROM design_work WHERE owner_id=?", userId);
        for (Long workId : works) WorkRepository.deleteWorkDependents(con, workId);
        exec(con, "DELETE FROM design_work WHERE owner_id=?", userId);
        exec(con, "DELETE FROM work_comment WHERE user_id=?", userId);
        exec(con, "DELETE FROM work_like WHERE user_id=?", userId);
        exec(con, "DELETE FROM favorite WHERE user_id=?", userId);
        exec(con, "DELETE FROM visit_event WHERE user_id=?", userId);
        exec(con, "DELETE FROM audit_log WHERE actor_id=?", userId);
        exec(con, "UPDATE ai_task SET retry_of_id=NULL WHERE owner_id=?", userId);
        exec(con, "DELETE FROM ai_task WHERE owner_id=?", userId);
        exec(con, "DELETE FROM media_resource WHERE owner_id=?", userId);
        exec(con, "DELETE FROM ai_conversation WHERE user_id=?", userId);
        exec(con, "DELETE FROM account_verification WHERE user_id=?", userId);
        exec(con, "DELETE FROM remember_token WHERE user_id=?", userId);
        exec(con, "DELETE FROM notification_preference WHERE user_id=?", userId);
        String role = string(con, "SELECT role FROM app_user WHERE id=?", userId);
        exec(con, "DELETE FROM app_user WHERE id=?", userId);
        if ("ADMIN".equals(role)) {
            execNoArg(con, "UPDATE app_user SET role='ADMIN' WHERE deleted_at IS NULL AND status='ACTIVE' "
                + "AND NOT EXISTS(SELECT 1 FROM (SELECT 1 FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL) x) "
                + "ORDER BY id ASC LIMIT 1");
        }
    }

    private static List<Long> ids(Connection con, String sql, long value) throws SQLException {
        List<Long> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) rows.add(rs.getLong(1)); }
        }
        return rows;
    }

    private static void exec(Connection con, String sql, long value) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            ps.executeUpdate();
        }
    }

    private static void execNoArg(Connection con, String sql) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) { ps.executeUpdate(); }
    }

    private static String string(Connection con, String sql, long value) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : ""; }
        }
    }
}
