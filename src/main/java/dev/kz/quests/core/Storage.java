package dev.kz.quests.core;

import java.sql.*;
import java.util.*;

/** Plain JDBC. Every method runs on the database worker thread only. */
public final class Storage implements AutoCloseable {
    public record Config(boolean mysql, String sqliteFile, String host, int port, String database,
                         String user, String password, String prefix, String properties) {}

    public record Loaded(Quest quest, long savedAt, Set<UUID> hiddenBars, Map<UUID, Map<UUID, Double>> damage) {}

    public record Claimed(long id, UUID player, String kind, List<String> commands, boolean interrupted) {}

    public record RewardRow(long id, String kind, String state, String error, boolean interrupted) {}

    private static final String INTERRUPTED = "INTERRUPTED";

    private final Config cfg;
    private Connection connection;

    public Storage(Config cfg) { this.cfg = cfg; }

    private Connection conn() throws SQLException {
        if (connection != null && !connection.isClosed() && (!cfg.mysql() || connection.isValid(2))) return connection;
        close();
        if (cfg.mysql()) {
            connection = DriverManager.getConnection("jdbc:mysql://" + cfg.host() + ":" + cfg.port() + "/"
                    + cfg.database() + "?" + cfg.properties(), cfg.user(), cfg.password());
        } else {
            connection = DriverManager.getConnection("jdbc:sqlite:" + cfg.sqliteFile());
            try (Statement s = connection.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA synchronous=FULL");
                s.execute("PRAGMA busy_timeout=5000");
            }
        }
        return connection;
    }

    public boolean healthy() {
        try {
            return connection != null && !connection.isClosed() && connection.isValid(2);
        } catch (SQLException e) {
            return false;
        }
    }

    private String t(String name) { return cfg.prefix() + name; }

    private interface Work<T> { T run(Connection c) throws SQLException; }

    private <T> T tx(Work<T> work) throws SQLException {
        Connection c = conn();
        c.setAutoCommit(false);
        try {
            T result = work.run(c);
            c.commit();
            return result;
        } catch (SQLException | RuntimeException e) {
            try { c.rollback(); } catch (SQLException ignored) { }
            throw e;
        } finally {
            try { c.setAutoCommit(true); } catch (SQLException ignored) { }
        }
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... args) throws SQLException {
        PreparedStatement p = c.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) p.setObject(i + 1, args[i]);
        return p;
    }

    private static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement p = prepare(c, sql, args)) {
            return p.executeUpdate();
        }
    }

    private String upsert(String table, String keys, String columns) {
        List<String> all = new ArrayList<>(List.of(keys.split(",")));
        all.addAll(List.of(columns.split(",")));
        String sql = "INSERT INTO " + t(table) + " (" + String.join(",", all) + ") VALUES ("
                + String.join(",", Collections.nCopies(all.size(), "?")) + ") ";
        List<String> sets = new ArrayList<>();
        for (String col : columns.split(",")) {
            sets.add(col + "=" + (cfg.mysql() ? "VALUES(" + col + ")" : "excluded." + col));
        }
        return sql + (cfg.mysql() ? "ON DUPLICATE KEY UPDATE " : "ON CONFLICT(" + keys + ") DO UPDATE SET ")
                + String.join(",", sets);
    }

    private String insertIgnore() { return cfg.mysql() ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO "; }

    public void init() throws SQLException {
        String id = cfg.mysql() ? "BIGINT PRIMARY KEY AUTO_INCREMENT" : "INTEGER PRIMARY KEY AUTOINCREMENT";
        try (Statement s = conn().createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS " + t("quest") + " (slot INT PRIMARY KEY, id VARCHAR(36), target BIGINT,"
                    + " duration BIGINT, remaining BIGINT, progress BIGINT, seq BIGINT, status VARCHAR(16),"
                    + " milestones VARCHAR(1024), saved_at BIGINT)");
            s.execute("CREATE TABLE IF NOT EXISTS " + t("contrib") + " (quest VARCHAR(36), player VARCHAR(36),"
                    + " name VARCHAR(64), score BIGINT, reached BIGINT, PRIMARY KEY (quest, player))");
            s.execute("CREATE TABLE IF NOT EXISTS " + t("death") + " (quest VARCHAR(36), entity VARCHAR(36),"
                    + " PRIMARY KEY (quest, entity))");
            s.execute("CREATE TABLE IF NOT EXISTS " + t("damage") + " (entity VARCHAR(36), player VARCHAR(36),"
                    + " amount DOUBLE, PRIMARY KEY (entity, player))");
            s.execute("CREATE TABLE IF NOT EXISTS " + t("reward") + " (id " + id + ", quest VARCHAR(36),"
                    + " player VARCHAR(36), kind VARCHAR(32), commands TEXT, state VARCHAR(16), error TEXT,"
                    + " created BIGINT, expires BIGINT, UNIQUE (quest, player, kind))");
            s.execute("CREATE TABLE IF NOT EXISTS " + t("bar_hidden") + " (player VARCHAR(36) PRIMARY KEY)");
        }
    }

    /** Loads state. Claims left half-done by a crash become FAILED so they are never re-run automatically. */
    public Loaded load() throws SQLException {
        return tx(c -> {
            update(c, "UPDATE " + t("reward") + " SET state='FAILED', error=? WHERE state='CLAIMING'", INTERRUPTED);
            Set<UUID> hidden = new HashSet<>();
            try (PreparedStatement p = prepare(c, "SELECT player FROM " + t("bar_hidden")); ResultSet r = p.executeQuery()) {
                while (r.next()) hidden.add(UUID.fromString(r.getString(1)));
            }
            Map<UUID, Map<UUID, Double>> damage = new HashMap<>();
            try (PreparedStatement p = prepare(c, "SELECT entity,player,amount FROM " + t("damage")); ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    damage.computeIfAbsent(UUID.fromString(r.getString(1)), k -> new HashMap<>())
                            .put(UUID.fromString(r.getString(2)), r.getDouble(3));
                }
            }
            Quest quest = null;
            long savedAt = 0;
            try (PreparedStatement p = prepare(c, "SELECT * FROM " + t("quest") + " WHERE slot=1"); ResultSet r = p.executeQuery()) {
                if (r.next()) {
                    UUID id = UUID.fromString(r.getString("id"));
                    List<Integer> milestones = new ArrayList<>();
                    for (String m : r.getString("milestones").split(",")) {
                        if (!m.isEmpty()) milestones.add(Integer.parseInt(m));
                    }
                    List<Contribution> contributions = new ArrayList<>();
                    try (PreparedStatement q = prepare(c, "SELECT player,name,score,reached FROM " + t("contrib")
                            + " WHERE quest=?", id.toString()); ResultSet cr = q.executeQuery()) {
                        while (cr.next()) {
                            contributions.add(new Contribution(UUID.fromString(cr.getString(1)), cr.getString(2),
                                    cr.getLong(3), cr.getLong(4)));
                        }
                    }
                    List<UUID> deaths = new ArrayList<>();
                    try (PreparedStatement q = prepare(c, "SELECT entity FROM " + t("death") + " WHERE quest=?",
                            id.toString()); ResultSet dr = q.executeQuery()) {
                        while (dr.next()) deaths.add(UUID.fromString(dr.getString(1)));
                    }
                    savedAt = r.getLong("saved_at");
                    quest = Quest.restore(id, r.getLong("target"), r.getLong("duration"), r.getLong("remaining"),
                            r.getLong("progress"), r.getLong("seq"), QuestStatus.valueOf(r.getString("status")),
                            milestones, contributions, deaths);
                }
            }
            return new Loaded(quest, savedAt, hidden, damage);
        });
    }

    /** Progress, contributions, counted deaths and new rewards commit together or not at all. */
    public void save(Quest.Snapshot s, List<RewardPlanner.Reward> rewards, long now) throws SQLException {
        tx(c -> {
            update(c, upsert("quest", "slot", "id,target,duration,remaining,progress,seq,status,milestones,saved_at"),
                    1, s.id().toString(), s.target(), s.duration(), s.remaining(), s.progress(), s.sequence(),
                    s.status().name(), String.join(",", s.milestones().stream().map(String::valueOf).toList()), now);
            for (Contribution x : s.contributors()) {
                update(c, upsert("contrib", "quest,player", "name,score,reached"), s.id().toString(),
                        x.player().toString(), x.name(), x.score(), x.reached());
            }
            for (UUID death : s.deaths()) {
                update(c, insertIgnore() + t("death") + " (quest,entity) VALUES (?,?)", s.id().toString(), death.toString());
            }
            for (RewardPlanner.Reward r : rewards) {
                update(c, insertIgnore() + t("reward") + " (quest,player,kind,commands,state,created,expires)"
                                + " VALUES (?,?,?,?,'PENDING',?,?)", r.quest().toString(), r.player().toString(), r.kind(),
                        String.join("\n", r.commands()), r.created(), r.expires());
            }
            return null;
        });
    }

    public void saveDamage(Map<UUID, Map<UUID, Double>> damage) throws SQLException {
        tx(c -> {
            update(c, "DELETE FROM " + t("damage"));
            for (var entity : damage.entrySet()) {
                for (var player : entity.getValue().entrySet()) {
                    update(c, "INSERT INTO " + t("damage") + " (entity,player,amount) VALUES (?,?,?)",
                            entity.getKey().toString(), player.getKey().toString(), player.getValue());
                }
            }
            return null;
        });
    }

    public void setBarHidden(UUID player, boolean hidden) throws SQLException {
        if (hidden) update(conn(), insertIgnore() + t("bar_hidden") + " (player) VALUES (?)", player.toString());
        else update(conn(), "DELETE FROM " + t("bar_hidden") + " WHERE player=?", player.toString());
    }

    /**
     * Atomically moves this player's rewards from {@code from} (PENDING or FAILED) to CLAIMING.
     * Only rows this call actually changed are returned, so a reward can never be handed out twice.
     */
    public List<Claimed> claim(UUID player, String from, long now) throws SQLException {
        return tx(c -> {
            List<Claimed> found = new ArrayList<>();
            try (PreparedStatement p = prepare(c, "SELECT id,kind,commands,error FROM " + t("reward")
                    + " WHERE player=? AND state=? AND (state='FAILED' OR expires=0 OR expires>?) ORDER BY id",
                    player.toString(), from, now); ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    found.add(new Claimed(r.getLong(1), player, r.getString(2),
                            List.of(r.getString(3).split("\n")), INTERRUPTED.equals(r.getString(4))));
                }
            }
            List<Claimed> won = new ArrayList<>();
            for (Claimed x : found) {
                if (update(c, "UPDATE " + t("reward") + " SET state='CLAIMING' WHERE id=? AND state=?", x.id(), from) == 1) {
                    won.add(x);
                }
            }
            return won;
        });
    }

    public void paid(long id) throws SQLException {
        update(conn(), "UPDATE " + t("reward") + " SET state='PAID', error=NULL WHERE id=? AND state='CLAIMING'", id);
    }

    /** Keeps only the commands that failed, so a reissue does not repeat the successful ones. */
    public void failed(long id, List<String> remaining, String error) throws SQLException {
        update(conn(), "UPDATE " + t("reward") + " SET state='FAILED', commands=?, error=? WHERE id=? AND state='CLAIMING'",
                String.join("\n", remaining), error, id);
    }

    /** Puts a claim back when no command was run. */
    public void release(long id, String to) throws SQLException {
        update(conn(), "UPDATE " + t("reward") + " SET state=? WHERE id=? AND state='CLAIMING'", to, id);
    }

    public List<RewardRow> openRewards(UUID player, long now) throws SQLException {
        List<RewardRow> out = new ArrayList<>();
        try (PreparedStatement p = prepare(conn(), "SELECT id,kind,state,error FROM " + t("reward")
                + " WHERE player=? AND (state IN ('FAILED','CLAIMING') OR (state='PENDING' AND (expires=0 OR expires>?)))"
                + " ORDER BY id", player.toString(), now); ResultSet r = p.executeQuery()) {
            while (r.next()) {
                out.add(new RewardRow(r.getLong(1), r.getString(2), r.getString(3), r.getString(4),
                        INTERRUPTED.equals(r.getString(4))));
            }
        }
        return out;
    }

    public int expire(long now) throws SQLException {
        return update(conn(), "UPDATE " + t("reward") + " SET state='EXPIRED' WHERE state='PENDING' AND expires>0 AND expires<=?", now);
    }

    @Override
    public void close() {
        if (connection != null) {
            try { connection.close(); } catch (SQLException ignored) { }
            connection = null;
        }
    }
}
