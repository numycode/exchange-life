package com.exchangelife;

import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;

/** Direct life transfers: /givelife <player>. Joins and commands both run on the server thread, so they can't overlap. */
public final class Transfer {
    // The rules most likely to change:
    public static final String COMMAND = "givelife";
    public static final long COOLDOWN_HOURS = 24;          // real time, per giver
    public static final int MIN_LIVES = 2;                 // to give one; below 2 the giver would need eliminating here
    public static final boolean BOGEYMAN_CAN_GIVE = false; // while their hunt is running

    /** Every refusal is told to the giver only, and comes before any change. */
    public static int give(ServerPlayer giver, String targetName) {
        LifeStore s = LifeManager.store;
        LifeStore.PlayerRec from = LifeManager.ensure(giver);
        String giverId = LifeManager.uuid(giver);
        Map.Entry<String, LifeStore.PlayerRec> target = s.findByName(targetName);
        if (target == null) return refuse(giver, "Unknown player: " + targetName);
        if (target.getKey().equals(giverId)) return refuse(giver, "You can't give a life to yourself.");
        if (!BOGEYMAN_CAN_GIVE && s.data.bogeymen.contains(giverId)) {
            return refuse(giver, "You can't give a life while you are a Bogeyman. Only you can see this.");
        }
        if (from.lives < MIN_LIVES) return refuse(giver, "You need at least " + MIN_LIVES + " lives to give one away.");
        long now = System.currentTimeMillis();
        long wait = from.lastGift + COOLDOWN_HOURS * 3_600_000 - now;
        if (wait > 0) {
            return refuse(giver, "You can give one life every " + COOLDOWN_HOURS + " hours. Time left: "
                    + Session.format(wait / 50) + "."); // 50 ms per tick
        }
        LifeStore.PlayerRec to = target.getValue();
        if (to.lives >= LifeManager.MAX_LIVES) {
            return refuse(giver, to.name + " already has " + LifeManager.MAX_LIVES + " lives, the maximum.");
        }

        ServerPlayer online = LifeManager.server.getPlayerList().getPlayer(UUID.fromString(target.getKey()));
        boolean eliminated = to.lives == 0;
        from.lastGift = now;
        if (online == null) to.giftsFrom.add(from.name); // told, and revived if needed, by LifeManager.onJoin
        // Both sides change before the first save, so a crash can't lose or duplicate the life.
        to.lives++;
        LifeManager.setLives(giverId, from.lives - 1);
        LifeManager.setLives(target.getKey(), to.lives);
        ExchangeLife.LOGGER.info("[Transfer] {} gave a life to {}", from.name, to.name);

        giver.sendSystemMessage(LifeManager.ok("You gave a life to " + to.name + ". You now have ").copy()
                .append(LifeManager.livesText(from.lives)).append(LifeManager.ok(".")));
        if (online != null) {
            // On the death screen, the normal respawn already returns them to survival.
            if (eliminated && online.isAlive()) LifeManager.revive(online);
            tellReceived(online, from.name);
        }
        return 1;
    }

    /** Tells a player who gave them lives while they were offline. */
    static void deliverNotices(ServerPlayer p) {
        LifeStore.PlayerRec r = LifeManager.ensure(p);
        if (r.giftsFrom.isEmpty()) return;
        for (String name : r.giftsFrom) tellReceived(p, name);
        r.giftsFrom.clear();
        LifeManager.store.save();
    }

    private static void tellReceived(ServerPlayer p, String giverName) {
        p.sendSystemMessage(LifeManager.ok(giverName + " gave you a life. You now have ").copy()
                .append(LifeManager.livesText(LifeManager.ensure(p).lives)).append(LifeManager.ok(".")));
    }

    private static int refuse(ServerPlayer giver, String why) {
        giver.sendSystemMessage(LifeManager.err(why));
        return 0;
    }
}
