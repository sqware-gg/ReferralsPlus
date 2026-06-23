package dev.referralsplus.playtime;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class PlaytimeActiveTimeProvider {
    private final JavaPlugin plugin;

    public PlaytimeActiveTimeProvider(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public Optional<Long> activeMillis(Player player) {
        Optional<Long> apiValue = activeMillisFromPlaytimePlusApi(player.getUniqueId());
        if (apiValue.isPresent()) {
            return apiValue;
        }
        return activeMillisFromPlaceholderApi(player);
    }

    private Optional<Long> activeMillisFromPlaytimePlusApi(UUID uuid) {
        try {
            Class<?> apiClass = Class.forName("dev.playtimeplus.api.PlaytimePlusApi");
            Method snapshotMethod = apiClass.getMethod("snapshot", UUID.class);
            Object optional = snapshotMethod.invoke(null, uuid);
            if (!(optional instanceof Optional<?> snapshot) || snapshot.isEmpty()) {
                return Optional.empty();
            }
            Object view = snapshot.get();
            Method activeMillisMethod = view.getClass().getMethod("activeMillis");
            Object value = activeMillisMethod.invoke(view);
            if (value instanceof Number number) {
                return Optional.of(Math.max(0L, number.longValue()));
            }
        } catch (ClassNotFoundException e) {
            return Optional.empty();
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Could not read PlaytimePlus active-ms: " + e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<Long> activeMillisFromPlaceholderApi(Player player) {
        try {
            Class<?> placeholderApi = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
            Method setPlaceholders = placeholderApi.getMethod("setPlaceholders", Player.class, String.class);
            Object value = setPlaceholders.invoke(null, player, "%playtimeplus_active_seconds%");
            if (!(value instanceof String text)) {
                return Optional.empty();
            }
            String trimmed = text.trim();
            if (!trimmed.matches("\\d+(\\.\\d+)?")) {
                return Optional.empty();
            }
            double seconds = Double.parseDouble(trimmed);
            return Optional.of(Math.max(0L, Math.round(seconds * 1000.0D)));
        } catch (ClassNotFoundException e) {
            return Optional.empty();
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Could not read PlaceholderAPI playtimeplus_active_seconds: " + e.getMessage());
            return Optional.empty();
        }
    }
}
