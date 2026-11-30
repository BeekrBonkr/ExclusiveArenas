package com.slg.exclusivearenas;

import de.marcely.bedwars.api.remote.RemoteAPI;
import de.marcely.bedwars.api.remote.RemotePlayer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Knows two things about a player who just joined this server, both of which only matter on a
 * proxy network:
 *
 * <ul>
 *   <li><b>Settling</b>: MBedwars' ProxySync seats a player it moved here a few ticks after
 *       they join. If anything else adds them to an arena first, ProxySync's own add fails with
 *       "already inside" and it sends the player back to the hub. Nobody may add a player to
 *       an arena locally until that window has passed.</li>
 *   <li><b>Server hop</b>: whether the join was a switch from another server of the network
 *       rather than a login to the network.</li>
 * </ul>
 */
public final class ArrivalTracker {

    /** ProxySync seats arrivals 5 ticks after the join; leave generous room for a slow tick. */
    private static final int SETTLE_TICKS = 20;
    /** How long a "just left another server" sighting still marks the next join as a hop. */
    private static final long REMOTE_QUIT_WINDOW_MS = 10_000L;

    private final Map<UUID, Integer> joinTick = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> hopped = new ConcurrentHashMap<>();
    private final Map<UUID, Long> remoteQuitAt = new ConcurrentHashMap<>();

    /** Call first thing in the server join, before the network has caught up with it. */
    public void onServerJoin(UUID playerId) {
        joinTick.put(playerId, Bukkit.getCurrentTick());
        hopped.put(playerId, detectHop(playerId));
    }

    public void onServerQuit(UUID playerId) {
        joinTick.remove(playerId);
        hopped.remove(playerId);
    }

    /** A player was dropped from another server of the network (may be called off-thread). */
    public void onRemoteQuit(UUID playerId) {
        long now = System.currentTimeMillis();
        remoteQuitAt.put(playerId, now);
        if (remoteQuitAt.size() > 256) {
            remoteQuitAt.values().removeIf(at -> now - at > REMOTE_QUIT_WINDOW_MS);
        }
    }

    /** True when this player's current stay on this server began with a server switch. */
    public boolean isServerHop(UUID playerId) {
        return Boolean.TRUE.equals(hopped.get(playerId));
    }

    /** Ticks until it is safe to add this player to an arena locally; 0 when it already is. */
    public int settleTicksLeft(Player player) {
        if (ArenaNames.remoteApi() == null) return 0;
        Integer joined = joinTick.get(player.getUniqueId());
        if (joined == null) return 0;
        int elapsed = Bukkit.getCurrentTick() - joined;
        return elapsed < 0 || elapsed >= SETTLE_TICKS ? 0 : SETTLE_TICKS - elapsed;
    }

    /**
     * At the moment a player joins, the network still lists them on the server they came from
     * (it only hears about the move afterwards), so a record on another server means a hop. A
     * login to the network has no record, or only this server's. The recent-quit check covers
     * the rare case where the old server's record was dropped before we looked.
     */
    private boolean detectHop(UUID playerId) {
        RemoteAPI api = ArenaNames.remoteApi();
        if (api == null) return false;
        try {
            RemotePlayer rp = api.getOnlinePlayer(playerId);
            if (rp != null && !rp.isLocal()) return true;
        } catch (Throwable ignored) {
        }
        Long quit = remoteQuitAt.get(playerId);
        return quit != null && System.currentTimeMillis() - quit <= REMOTE_QUIT_WINDOW_MS;
    }
}
