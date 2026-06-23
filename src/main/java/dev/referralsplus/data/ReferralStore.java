package dev.referralsplus.data;

import dev.referralsplus.config.ReferralsPlusConfig;
import dev.referralsplus.referral.ExternalReferralAcceptResult;
import dev.referralsplus.referral.ReferralAcceptResult;
import dev.referralsplus.referral.ReferralAcceptStatus;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReferralStore {
    private final JavaPlugin plugin;
    private ReferralsPlusConfig config;
    private final SecureRandom random = new SecureRandom();
    private Connection connection;

    public ReferralStore(JavaPlugin plugin, ReferralsPlusConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public synchronized void open() throws SQLException {
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
            Class.forName("org.sqlite.JDBC");
        } catch (Exception e) {
            throw new SQLException("Could not prepare SQLite driver", e);
        }
        Path path = plugin.getDataFolder().toPath().resolve(config.databaseFileName());
        connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        configureConnection();
        createSchema();
    }

    public synchronized void reload(ReferralsPlusConfig config) throws SQLException {
        this.config = config;
        if (connection != null && !connection.isClosed()) {
            configureConnection();
        }
    }

    public synchronized void close() {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not close referral database: " + e.getMessage());
        } finally {
            connection = null;
        }
    }

    public ReferralPlayer ensurePlayer(Player player) throws SQLException {
        String address = address(player);
        long now = System.currentTimeMillis();
        return ensurePlayer(player.getUniqueId(), player.getName(), address, firstSeenMillis(player, now), now);
    }

    public synchronized ReferralPlayer ensurePlayer(UUID uuid, String name, String address, long now) throws SQLException {
        return ensurePlayer(uuid, name, address, now, now);
    }

    public synchronized ReferralPlayer ensurePlayer(UUID uuid, String name, String address, long firstSeen, long now)
            throws SQLException {
        requireOpen();
        return ensurePlayerInternal(uuid, name, address, firstSeen, now);
    }

    public synchronized ReferralAcceptResult accept(Player referredPlayer, String rawCode) throws SQLException {
        requireOpen();
        long now = System.currentTimeMillis();
        String address = address(referredPlayer);
        boolean originalAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            ReferralPlayer referred = ensurePlayerInternal(referredPlayer.getUniqueId(), referredPlayer.getName(),
                    address, firstSeenMillis(referredPlayer, now), now);
            ReferralPlayer referrer = findByCodeInternal(normalizeCode(rawCode));
            if (referrer == null) {
                connection.commit();
                return ReferralAcceptResult.status(ReferralAcceptStatus.INVALID_CODE, referred, null, null);
            }
            if (referrer.uuid().equals(referred.uuid())) {
                connection.commit();
                return ReferralAcceptResult.status(ReferralAcceptStatus.SELF_REFERRAL, referred, referrer, null);
            }
            ReferralRecord existing = referralForReferredInternal(referred.uuid());
            if (existing != null) {
                connection.commit();
                return ReferralAcceptResult.status(ReferralAcceptStatus.ALREADY_REFERRED, referred, referrer, existing);
            }
            long window = config.acceptanceWindowMillis();
            if (window > 0L && now - referred.firstSeenMillis() > window) {
                connection.commit();
                return ReferralAcceptResult.status(ReferralAcceptStatus.NOT_NEW_PLAYER, referred, referrer, null);
            }
            if (config.blockSameAddress() && sameKnownAddress(referred.lastAddress(), referrer.lastAddress())) {
                connection.commit();
                return ReferralAcceptResult.status(ReferralAcceptStatus.SAME_ADDRESS, referred, referrer, null);
            }
            ReferralRecord record = new ReferralRecord(
                    referred.uuid(),
                    referred.name(),
                    referrer.uuid(),
                    referrer.name(),
                    referrer.code(),
                    now,
                    referred.lastAddress(),
                    referrer.lastAddress()
            );
            insertReferralInternal(record);
            connection.commit();
            return ReferralAcceptResult.status(ReferralAcceptStatus.ACCEPTED, referred, referrer, record);
        } catch (SQLException e) {
            rollbackQuietly();
            throw e;
        } finally {
            connection.setAutoCommit(originalAutoCommit);
        }
    }

    public synchronized ReferralPlayer findPlayer(String query) throws SQLException {
        requireOpen();
        if (query == null || query.isBlank()) {
            return null;
        }
        String trimmed = query.trim();
        try {
            ReferralPlayer byUuid = findByUuidInternal(UUID.fromString(trimmed));
            if (byUuid != null) {
                return byUuid;
            }
        } catch (IllegalArgumentException ignored) {
            // Not a UUID; continue with code/name lookup.
        }
        ReferralPlayer byCode = findByCodeInternal(normalizeCode(trimmed));
        if (byCode != null) {
            return byCode;
        }
        return findByNameInternal(trimmed);
    }

    public synchronized ReferralRecord referralFor(UUID referredUuid) throws SQLException {
        requireOpen();
        return referralForReferredInternal(referredUuid);
    }

    public synchronized ExternalReferralRecord externalReferralFor(UUID referredUuid) throws SQLException {
        requireOpen();
        return externalReferralForInternal(referredUuid);
    }

    public synchronized List<ReferralRecord> referralsBy(UUID referrerUuid, int limit) throws SQLException {
        requireOpen();
        List<ReferralRecord> records = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT referred_uuid, referred_name, referrer_uuid, referrer_name, code_used, referred_at,
                       referred_address, referrer_address
                FROM referrals
                WHERE referrer_uuid = ?
                ORDER BY referred_at DESC
                LIMIT ?
                """)) {
            statement.setString(1, referrerUuid.toString());
            statement.setInt(2, Math.max(1, limit));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    records.add(readReferral(resultSet));
                }
            }
        }
        return List.copyOf(records);
    }

    public synchronized List<ExternalReferralRecord> externalReferralsByLinkedAccount(UUID referrerUuid, int limit)
            throws SQLException {
        requireOpen();
        AccountLink accountLink = accountLinkForInternal(referrerUuid);
        if (accountLink == null) {
            return List.of();
        }
        List<ExternalReferralRecord> records = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT referred_uuid, referred_name, referrer_account_id, referrer_username,
                       referrer_minecraft_name, referral_code, referred_at, status, response_body
                FROM external_referrals
                WHERE referrer_account_id = ?
                ORDER BY referred_at DESC
                LIMIT ?
                """)) {
            statement.setLong(1, accountLink.accountId());
            statement.setInt(2, Math.max(1, limit));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    records.add(readExternalReferral(resultSet));
                }
            }
        }
        return List.copyOf(records);
    }

    public synchronized int countReferrals(UUID referrerUuid) throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM referrals WHERE referrer_uuid = ?")) {
            statement.setString(1, referrerUuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : 0;
            }
        }
    }

    public synchronized int countExternalReferralsForLinkedAccount(UUID referrerUuid) throws SQLException {
        requireOpen();
        AccountLink accountLink = accountLinkForInternal(referrerUuid);
        if (accountLink == null) {
            return 0;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM external_referrals WHERE referrer_account_id = ?")) {
            statement.setLong(1, accountLink.accountId());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : 0;
            }
        }
    }

    public synchronized int countPlayers() throws SQLException {
        requireOpen();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM players")) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }

    public synchronized AccountLink accountLinkFor(UUID playerUuid) throws SQLException {
        requireOpen();
        return accountLinkForInternal(playerUuid);
    }

    public synchronized void saveAccountLink(UUID playerUuid, String playerName, long accountId, String username,
                                             String websiteCode, String referralCode, long linkedAtMillis,
                                             String responseBody) throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO account_links(player_uuid, player_name, account_id, username, website_code,
                                          referral_code, linked_at, response_body)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    player_name = excluded.player_name,
                    account_id = excluded.account_id,
                    username = excluded.username,
                    website_code = excluded.website_code,
                    referral_code = excluded.referral_code,
                    linked_at = excluded.linked_at,
                    response_body = excluded.response_body
                """)) {
            statement.setString(1, playerUuid.toString());
            statement.setString(2, playerName);
            statement.setLong(3, accountId);
            statement.setString(4, username);
            statement.setString(5, websiteCode);
            statement.setString(6, referralCode);
            statement.setLong(7, linkedAtMillis);
            statement.setString(8, truncate(blankToNull(responseBody), 1000));
            statement.executeUpdate();
        }
    }

    public synchronized ExternalReferralAcceptResult acceptExternalReferral(Player referredPlayer, String referralCode,
                                                                           long referrerAccountId,
                                                                           String referrerUsername,
                                                                           String referrerMinecraftName,
                                                                           String responseBody) throws SQLException {
        requireOpen();
        long now = System.currentTimeMillis();
        String address = address(referredPlayer);
        boolean originalAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            ReferralPlayer referred = ensurePlayerInternal(referredPlayer.getUniqueId(), referredPlayer.getName(),
                    address, firstSeenMillis(referredPlayer, now), now);
            if (referralForReferredInternal(referred.uuid()) != null || externalReferralForInternal(referred.uuid()) != null) {
                connection.commit();
                return ExternalReferralAcceptResult.status(ReferralAcceptStatus.ALREADY_REFERRED, referred, null);
            }

            AccountLink linkedAccount = accountLinkForInternal(referred.uuid());
            if (selfReferral(linkedAccount, referrerAccountId, referralCode, referrerMinecraftName, referred.name())) {
                connection.commit();
                return ExternalReferralAcceptResult.status(ReferralAcceptStatus.SELF_REFERRAL, referred, null);
            }

            long window = config.acceptanceWindowMillis();
            if (window > 0L && now - referred.firstSeenMillis() > window) {
                connection.commit();
                return ExternalReferralAcceptResult.status(ReferralAcceptStatus.NOT_NEW_PLAYER, referred, null);
            }

            ExternalReferralRecord record = new ExternalReferralRecord(
                    referred.uuid(),
                    referred.name(),
                    referrerAccountId,
                    referrerUsername,
                    blankToNull(referrerMinecraftName),
                    referralCode,
                    now,
                    "pending_playtime",
                    truncate(blankToNull(responseBody), 1000)
            );
            insertExternalReferralInternal(record);
            connection.commit();
            return ExternalReferralAcceptResult.status(ReferralAcceptStatus.ACCEPTED, referred, record);
        } catch (SQLException e) {
            rollbackQuietly();
            throw e;
        } finally {
            connection.setAutoCommit(originalAutoCommit);
        }
    }

    public synchronized void recordWebsiteLinkAttempt(UUID playerUuid, String playerName, String websiteCode,
                                                      long requestedAtMillis, String status, Integer httpStatus,
                                                      String responseBody) throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO website_link_attempts(player_uuid, player_name, website_code, requested_at,
                                                  status, http_status, response_body)
                VALUES(?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, playerUuid.toString());
            statement.setString(2, playerName);
            statement.setString(3, websiteCode);
            statement.setLong(4, requestedAtMillis);
            statement.setString(5, status);
            if (httpStatus == null) {
                statement.setNull(6, java.sql.Types.INTEGER);
            } else {
                statement.setInt(6, httpStatus);
            }
            statement.setString(7, truncate(blankToNull(responseBody), 1000));
            statement.executeUpdate();
        }
    }

    public synchronized void queueReferralBaseline(ReferralBaselinePayload payload) throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO referral_baseline_queue(referrer_uuid, referrer_name, referred_uuid, referred_name,
                                                    active_ms, referred_at, source, attempts, last_attempt_at)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(referrer_uuid, referred_uuid, source) DO UPDATE SET
                    referrer_name = excluded.referrer_name,
                    referred_name = excluded.referred_name,
                    active_ms = excluded.active_ms,
                    referred_at = excluded.referred_at
                """)) {
            statement.setString(1, payload.referrerUuid().toString());
            statement.setString(2, payload.referrerName());
            statement.setString(3, payload.referredUuid().toString());
            statement.setString(4, payload.referredName());
            statement.setLong(5, payload.activeMs());
            statement.setLong(6, payload.referredAt());
            statement.setString(7, payload.source());
            statement.setInt(8, payload.attempts());
            statement.setLong(9, payload.lastAttemptAt());
            statement.executeUpdate();
        }
    }

    public synchronized List<ReferralBaselinePayload> queuedReferralBaselines(int limit) throws SQLException {
        requireOpen();
        List<ReferralBaselinePayload> payloads = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT referrer_uuid, referrer_name, referred_uuid, referred_name, active_ms,
                       referred_at, source, attempts, last_attempt_at
                FROM referral_baseline_queue
                ORDER BY last_attempt_at ASC, referred_at ASC
                LIMIT ?
                """)) {
            statement.setInt(1, Math.max(1, limit));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    payloads.add(readBaselinePayload(resultSet));
                }
            }
        }
        return List.copyOf(payloads);
    }

    public synchronized void markReferralBaselineAttempt(ReferralBaselinePayload payload, long attemptedAt)
            throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE referral_baseline_queue
                SET attempts = attempts + 1, last_attempt_at = ?
                WHERE referrer_uuid = ? AND referred_uuid = ? AND source = ?
                """)) {
            statement.setLong(1, attemptedAt);
            statement.setString(2, payload.referrerUuid().toString());
            statement.setString(3, payload.referredUuid().toString());
            statement.setString(4, payload.source());
            statement.executeUpdate();
        }
    }

    public synchronized void deleteReferralBaseline(ReferralBaselinePayload payload) throws SQLException {
        requireOpen();
        try (PreparedStatement statement = connection.prepareStatement("""
                DELETE FROM referral_baseline_queue
                WHERE referrer_uuid = ? AND referred_uuid = ? AND source = ?
                """)) {
            statement.setString(1, payload.referrerUuid().toString());
            statement.setString(2, payload.referredUuid().toString());
            statement.setString(3, payload.source());
            statement.executeUpdate();
        }
    }

    private void configureConnection() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("PRAGMA synchronous = " + config.synchronousMode());
            statement.execute("PRAGMA busy_timeout = " + config.busyTimeoutMillis());
        }
    }

    private void createSchema() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS meta (
                        key TEXT PRIMARY KEY NOT NULL,
                        value TEXT NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS players (
                        uuid TEXT PRIMARY KEY NOT NULL,
                        name TEXT NOT NULL,
                        code TEXT NOT NULL UNIQUE,
                        first_seen INTEGER NOT NULL,
                        last_seen INTEGER NOT NULL,
                        first_address TEXT,
                        last_address TEXT
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS referrals (
                        referred_uuid TEXT PRIMARY KEY NOT NULL,
                        referred_name TEXT NOT NULL,
                        referrer_uuid TEXT NOT NULL,
                        referrer_name TEXT NOT NULL,
                        code_used TEXT NOT NULL,
                        referred_at INTEGER NOT NULL,
                        referred_address TEXT,
                        referrer_address TEXT,
                        CHECK (referred_uuid <> referrer_uuid),
                        FOREIGN KEY (referred_uuid) REFERENCES players(uuid) ON DELETE RESTRICT,
                        FOREIGN KEY (referrer_uuid) REFERENCES players(uuid) ON DELETE RESTRICT
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS website_link_attempts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        player_uuid TEXT NOT NULL,
                        player_name TEXT NOT NULL,
                        website_code TEXT NOT NULL,
                        requested_at INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        http_status INTEGER,
                        response_body TEXT,
                        FOREIGN KEY (player_uuid) REFERENCES players(uuid) ON DELETE RESTRICT
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS account_links (
                        player_uuid TEXT PRIMARY KEY NOT NULL,
                        player_name TEXT NOT NULL,
                        account_id INTEGER NOT NULL,
                        username TEXT NOT NULL,
                        website_code TEXT NOT NULL,
                        referral_code TEXT NOT NULL,
                        linked_at INTEGER NOT NULL,
                        response_body TEXT,
                        FOREIGN KEY (player_uuid) REFERENCES players(uuid) ON DELETE RESTRICT
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS external_referrals (
                        referred_uuid TEXT PRIMARY KEY NOT NULL,
                        referred_name TEXT NOT NULL,
                        referrer_account_id INTEGER NOT NULL,
                        referrer_username TEXT NOT NULL,
                        referrer_minecraft_name TEXT,
                        referral_code TEXT NOT NULL,
                        referred_at INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        response_body TEXT,
                        FOREIGN KEY (referred_uuid) REFERENCES players(uuid) ON DELETE RESTRICT
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS referral_baseline_queue (
                        referrer_uuid TEXT NOT NULL,
                        referrer_name TEXT NOT NULL,
                        referred_uuid TEXT NOT NULL,
                        referred_name TEXT NOT NULL,
                        active_ms INTEGER NOT NULL,
                        referred_at INTEGER NOT NULL,
                        source TEXT NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0,
                        last_attempt_at INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY (referrer_uuid, referred_uuid, source),
                        FOREIGN KEY (referrer_uuid) REFERENCES players(uuid) ON DELETE RESTRICT,
                        FOREIGN KEY (referred_uuid) REFERENCES players(uuid) ON DELETE RESTRICT
                    )
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS idx_players_name ON players(name COLLATE NOCASE)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_referrals_referrer ON referrals(referrer_uuid, referred_at)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_website_links_player "
                    + "ON website_link_attempts(player_uuid, requested_at)");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_account_links_account "
                    + "ON account_links(account_id)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_account_links_referral_code "
                    + "ON account_links(referral_code)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_external_referrals_referrer "
                    + "ON external_referrals(referrer_account_id, referred_at)");
            statement.execute("INSERT OR REPLACE INTO meta(key, value) VALUES('schema-version', '5')");
        }
    }

    private ReferralPlayer ensurePlayerInternal(UUID uuid, String name, String address, long firstSeen, long now)
            throws SQLException {
        ReferralPlayer existing = findByUuidInternal(uuid);
        if (existing == null) {
            String code = generateUniqueCode();
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO players(uuid, name, code, first_seen, last_seen, first_address, last_address)
                    VALUES(?, ?, ?, ?, ?, ?, ?)
                    """)) {
                statement.setString(1, uuid.toString());
                statement.setString(2, name);
                statement.setString(3, code);
                statement.setLong(4, firstSeen);
                statement.setLong(5, now);
                statement.setString(6, blankToNull(address));
                statement.setString(7, blankToNull(address));
                statement.executeUpdate();
            }
            return findByUuidInternal(uuid);
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE players
                SET name = ?, last_seen = ?, last_address = ?
                WHERE uuid = ?
                """)) {
            statement.setString(1, name);
            statement.setLong(2, now);
            statement.setString(3, blankToNull(address));
            statement.setString(4, uuid.toString());
            statement.executeUpdate();
        }
        return findByUuidInternal(uuid);
    }

    private void insertReferralInternal(ReferralRecord record) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO referrals(referred_uuid, referred_name, referrer_uuid, referrer_name, code_used,
                                      referred_at, referred_address, referrer_address)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, record.referredUuid().toString());
            statement.setString(2, record.referredName());
            statement.setString(3, record.referrerUuid().toString());
            statement.setString(4, record.referrerName());
            statement.setString(5, record.codeUsed());
            statement.setLong(6, record.referredAtMillis());
            statement.setString(7, blankToNull(record.referredAddress()));
            statement.setString(8, blankToNull(record.referrerAddress()));
            statement.executeUpdate();
        }
    }

    private void insertExternalReferralInternal(ExternalReferralRecord record) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO external_referrals(referred_uuid, referred_name, referrer_account_id,
                                               referrer_username, referrer_minecraft_name, referral_code,
                                               referred_at, status, response_body)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, record.referredUuid().toString());
            statement.setString(2, record.referredName());
            statement.setLong(3, record.referrerAccountId());
            statement.setString(4, record.referrerUsername());
            statement.setString(5, blankToNull(record.referrerMinecraftName()));
            statement.setString(6, record.referralCode());
            statement.setLong(7, record.referredAtMillis());
            statement.setString(8, record.status());
            statement.setString(9, truncate(blankToNull(record.responseBody()), 1000));
            statement.executeUpdate();
        }
    }

    private ReferralPlayer findByUuidInternal(UUID uuid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT uuid, name, code, first_seen, last_seen, first_address, last_address
                FROM players
                WHERE uuid = ?
                """)) {
            statement.setString(1, uuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readPlayer(resultSet) : null;
            }
        }
    }

    private ReferralPlayer findByCodeInternal(String code) throws SQLException {
        if (code == null || code.isBlank()) {
            return null;
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT uuid, name, code, first_seen, last_seen, first_address, last_address
                FROM players
                WHERE code = ?
                """)) {
            statement.setString(1, code);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readPlayer(resultSet) : null;
            }
        }
    }

    private ReferralPlayer findByNameInternal(String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT uuid, name, code, first_seen, last_seen, first_address, last_address
                FROM players
                WHERE name = ? COLLATE NOCASE
                ORDER BY last_seen DESC
                LIMIT 1
                """)) {
            statement.setString(1, name);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readPlayer(resultSet) : null;
            }
        }
    }

    private ReferralRecord referralForReferredInternal(UUID referredUuid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT referred_uuid, referred_name, referrer_uuid, referrer_name, code_used, referred_at,
                       referred_address, referrer_address
                FROM referrals
                WHERE referred_uuid = ?
                """)) {
            statement.setString(1, referredUuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readReferral(resultSet) : null;
            }
        }
    }

    private AccountLink accountLinkForInternal(UUID playerUuid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT player_uuid, player_name, account_id, username, website_code, referral_code,
                       linked_at, response_body
                FROM account_links
                WHERE player_uuid = ?
                """)) {
            statement.setString(1, playerUuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readAccountLink(resultSet) : null;
            }
        }
    }

    private ExternalReferralRecord externalReferralForInternal(UUID referredUuid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT referred_uuid, referred_name, referrer_account_id, referrer_username,
                       referrer_minecraft_name, referral_code, referred_at, status, response_body
                FROM external_referrals
                WHERE referred_uuid = ?
                """)) {
            statement.setString(1, referredUuid.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readExternalReferral(resultSet) : null;
            }
        }
    }

    private String generateUniqueCode() throws SQLException {
        String characters = codeCharacters();
        for (int attempt = 0; attempt < 100; attempt++) {
            StringBuilder code = new StringBuilder();
            for (int index = 0; index < config.codeLength(); index++) {
                code.append(characters.charAt(random.nextInt(characters.length())));
            }
            String value = normalizeCode(code.toString());
            if (findByCodeInternal(value) == null) {
                return value;
            }
        }
        throw new SQLException("Could not generate a unique referral code after 100 attempts.");
    }

    private String codeCharacters() {
        String source = config.caseSensitiveCodes()
                ? config.codeCharacters()
                : config.codeCharacters().toUpperCase(Locale.ROOT);
        Set<Character> unique = new LinkedHashSet<>();
        for (char character : source.toCharArray()) {
            if (!Character.isWhitespace(character)) {
                unique.add(character);
            }
        }
        if (unique.size() < 8) {
            return "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        }
        StringBuilder builder = new StringBuilder();
        unique.forEach(builder::append);
        return builder.toString();
    }

    private String normalizeCode(String code) {
        String normalized = code == null ? "" : code.trim();
        return config.caseSensitiveCodes() ? normalized : normalized.toUpperCase(Locale.ROOT);
    }

    private ReferralPlayer readPlayer(ResultSet resultSet) throws SQLException {
        return new ReferralPlayer(
                UUID.fromString(resultSet.getString("uuid")),
                resultSet.getString("name"),
                resultSet.getString("code"),
                resultSet.getLong("first_seen"),
                resultSet.getLong("last_seen"),
                resultSet.getString("first_address"),
                resultSet.getString("last_address")
        );
    }

    private ReferralRecord readReferral(ResultSet resultSet) throws SQLException {
        return new ReferralRecord(
                UUID.fromString(resultSet.getString("referred_uuid")),
                resultSet.getString("referred_name"),
                UUID.fromString(resultSet.getString("referrer_uuid")),
                resultSet.getString("referrer_name"),
                resultSet.getString("code_used"),
                resultSet.getLong("referred_at"),
                resultSet.getString("referred_address"),
                resultSet.getString("referrer_address")
        );
    }

    private AccountLink readAccountLink(ResultSet resultSet) throws SQLException {
        return new AccountLink(
                UUID.fromString(resultSet.getString("player_uuid")),
                resultSet.getString("player_name"),
                resultSet.getLong("account_id"),
                resultSet.getString("username"),
                resultSet.getString("website_code"),
                resultSet.getString("referral_code"),
                resultSet.getLong("linked_at"),
                resultSet.getString("response_body")
        );
    }

    private ExternalReferralRecord readExternalReferral(ResultSet resultSet) throws SQLException {
        return new ExternalReferralRecord(
                UUID.fromString(resultSet.getString("referred_uuid")),
                resultSet.getString("referred_name"),
                resultSet.getLong("referrer_account_id"),
                resultSet.getString("referrer_username"),
                resultSet.getString("referrer_minecraft_name"),
                resultSet.getString("referral_code"),
                resultSet.getLong("referred_at"),
                resultSet.getString("status"),
                resultSet.getString("response_body")
        );
    }

    private ReferralBaselinePayload readBaselinePayload(ResultSet resultSet) throws SQLException {
        return new ReferralBaselinePayload(
                UUID.fromString(resultSet.getString("referrer_uuid")),
                resultSet.getString("referrer_name"),
                UUID.fromString(resultSet.getString("referred_uuid")),
                resultSet.getString("referred_name"),
                resultSet.getLong("active_ms"),
                resultSet.getLong("referred_at"),
                resultSet.getString("source"),
                resultSet.getInt("attempts"),
                resultSet.getLong("last_attempt_at")
        );
    }

    private boolean selfReferral(AccountLink linkedAccount, long referrerAccountId, String referralCode,
                                 String referrerMinecraftName, String referredName) {
        if (linkedAccount != null
                && (linkedAccount.accountId() == referrerAccountId
                || linkedAccount.referralCode().equalsIgnoreCase(referralCode))) {
            return true;
        }
        return referrerMinecraftName != null
                && !referrerMinecraftName.isBlank()
                && referrerMinecraftName.equalsIgnoreCase(referredName);
    }

    private boolean sameKnownAddress(String first, String second) {
        return first != null && second != null && !first.isBlank() && first.equals(second);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private String address(Player player) {
        if (player.getAddress() == null || player.getAddress().getAddress() == null) {
            return "";
        }
        InetAddress address = player.getAddress().getAddress();
        return address.getHostAddress();
    }

    private long firstSeenMillis(Player player, long fallback) {
        long firstPlayed = player.getFirstPlayed();
        return firstPlayed > 0L ? firstPlayed : fallback;
    }

    private void rollbackQuietly() {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // Original exception is more useful.
        }
    }

    private void requireOpen() throws SQLException {
        if (connection == null || connection.isClosed()) {
            throw new SQLException("Referral database is not open.");
        }
    }
}
