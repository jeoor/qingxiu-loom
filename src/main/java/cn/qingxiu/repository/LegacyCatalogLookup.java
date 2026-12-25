package cn.qingxiu.repository;

import cn.qingxiu.service.Db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Compatibility lookup for old numeric /patterns/{id} links. It is the only remaining
 * pattern-table read outside the admin projection and exists solely for redirects; the
 * active catalog itself never comes from MySQL.
 */
public final class LegacyCatalogLookup {
    private LegacyCatalogLookup() { }

    public static Optional<String> assetKeyForLegacyId(long id) {
        String sql = "SELECT asset_key FROM pattern WHERE id=? AND deleted_at IS NULL AND review_status='APPROVED' LIMIT 1";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                String key = rs.getString(1);
                return key != null && key.matches("[A-Za-z0-9_-]{1,80}") ? Optional.of(key) : Optional.empty();
            }
        } catch (SQLException error) {
            return Optional.empty();
        }
    }
}
