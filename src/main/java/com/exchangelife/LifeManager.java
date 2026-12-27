package com.exchangelife;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public final class LifeManager {
    public static final int MAX_LIVES = 6;
    public static final int START_LIVES = 3; // until an op runs /exchangelife randomizelives
    public static final int MIN_ROLL = 2;    // randomizelives rolls MIN_ROLL..MAX_LIVES

    // index = lives (0..3), index 4 = 4-6 lives
    private static final String[] TEAMS = {"el_0", "el_1", "el_2", "el_3", "el_4plus"};
    private static final TeamColor[] COLORS = {
            TeamColor.GRAY,        // 0   -> §7
            TeamColor.RED,         // 1   -> §c
            TeamColor.YELLOW,      // 2   -> §e
            TeamColor.GREEN,       // 3   -> §a
            TeamColor.DARK_GREEN   // 4-6 -> §2
    };

    public static MinecraftServer server;
    public static LifeStore store;

    // ---------- message helpers ----------
    public static Component err(String s) { return Component.literal(s).withStyle(ChatFormatting.RED); }
    public static Component ok(String s) { return Component.literal(s).withStyle(ChatFormatting.GREEN); }
    public static Component info(String s) { return Component.literal(s).withStyle(ChatFormatting.GOLD); }

    /** "3 lives" in the same colour as the player's name. */
    public static Component livesText(int lives) {
        TeamColor c = COLORS[Math.max(0, Math.min(4, lives))];
        return Component.literal(lives + (lives == 1 ? " life" : " lives")).withStyle(st -> st.withColor(c.textColor()).withBold(true));
    }

    // ---------- delayed tasks (titles that play over time) ----------
    private record Task(long at, Runnable run) {}
    private static final List<Task> tasks = new ArrayList<>();
    private static long ticks;

    /** Runs r on the server thread after the given number of ticks (20 per second). Not kept over restarts. */
    public static void later(int delay, Runnable r) { tasks.add(new Task(ticks + delay, r)); }

    public static void tick() {
        ticks++;
        if (tasks.isEmpty()) return;
        List<Task> due = new ArrayList<>();
        tasks.removeIf(t -> t.at() <= ticks && due.add(t));
        due.forEach(t -> t.run().run()); // run after removal: a task may schedule more tasks
    }

    // ---------- data ----------
    public static String uuid(ServerPlayer p) { return p.getUUID().toString(); }

    public static LifeStore.PlayerRec ensure(ServerPlayer p) {
        LifeStore.PlayerRec r = store.data.players.get(uuid(p));
        if (r == null) {
            r = new LifeStore.PlayerRec();
            r.lives = START_LIVES;
            store.data.players.put(uuid(p), r);
        }
        r.name = p.getGameProfile().name();
        return r;
    }

    /** Sets lives (clamped 0..6), updates team color, saves. */
    public static void setLives(String uuid, int lives) {
        LifeStore.PlayerRec r = store.data.players.get(uuid);
        if (r == null) return;
        r.lives = Math.max(0, Math.min(MAX_LIVES, lives));
        applyTeam(r.name, r.lives);
        store.save();
    }

    // ---------- teams ----------
    public static void setupTeams() {
        Scoreboard sb = server.getScoreboard();
        for (int i = 0; i < TEAMS.length; i++) {
            PlayerTeam t = sb.getPlayerTeam(TEAMS[i]);
            if (t == null) t = sb.addPlayerTeam(TEAMS[i]);
            t.setColor(Optional.of(COLORS[i]));
        }
        for (LifeStore.PlayerRec r : store.data.players.values()) applyTeam(r.name, r.lives);
    }

    public static void applyTeam(String playerName, int lives) {
        Scoreboard sb = server.getScoreboard();
        PlayerTeam t = sb.getPlayerTeam(TEAMS[Math.max(0, Math.min(4, lives))]);
        if (t != null) sb.addPlayerToTeam(playerName, t); // removes from previous team automatically
    }

    // ---------- events ----------
    public static void onJoin(ServerPlayer p) {
        boolean first = !store.data.players.containsKey(uuid(p));
        LifeStore.PlayerRec r = ensure(p);
        if (uuid(p).equals(store.data.owedLife)) Shop.returnOwedLife();
        applyTeam(r.name, r.lives);
        store.save();
        if (r.lives <= 0) {
            p.setGameMode(GameType.SPECTATOR);
            p.sendSystemMessage(err("You are eliminated. You are in Spectator Mode."));
        } else if (p.isSpectator()) {
            // Got a life while offline (an admin or /givelife). shortcut: an op who logs out spectating also returns to survival.
            revive(p);
        } else if (first) {
            p.sendSystemMessage(info("Welcome to Exchange Life! You have ").copy().append(livesText(r.lives))
                    .append(info(" (max " + MAX_LIVES + "). Check them with /lives, and buy one on /market.")));
        }
        Transfer.deliverNotices(p);
        if (store.data.bogeymen.contains(uuid(p))) {
            p.sendSystemMessage(err("Reminder: you are still a Bogeyman. Kill a non-red player before the session ends, "
                    + "or run /bogeyman fail if you have to leave."));
        }
        // Claims only come from sales before 1.2.0: payment that arrived offline, or didn't fit last time.
        if (!store.data.claims.containsKey(uuid(p))) return;
        int left = Market.deliverClaims(p);
        p.sendSystemMessage(ok("Payment from the Exchange for your life has arrived in your inventory."));
        if (left > 0) p.sendSystemMessage(info("Not all of it fit. Free inventory space and run /claim for the rest."));
    }

    public static void onRespawn(ServerPlayer p) {
        LifeStore.PlayerRec r = store.data.players.get(uuid(p));
        if (r != null && r.lives <= 0) {
            p.setGameMode(GameType.SPECTATOR);
            p.sendSystemMessage(err("You are out of lives. You can keep watching in Spectator Mode."));
        }
    }

    public static void onDeath(ServerPlayer p) {
        LifeStore.PlayerRec r = ensure(p);
        if (r.lives <= 0) return;
        setLives(uuid(p), r.lives - 1);
        if (r.lives == 0) {
            eliminate(p);
        } else if (r.lives == 1) {
            announce(p, "is on their last life", ChatFormatting.RED, SoundEvents.ELDER_GUARDIAN_CURSE);
            server.getPlayerList().broadcastSystemMessage(p.getDisplayName().copy()
                    .append(Component.literal(" is now RED and may attack anyone.").withStyle(ChatFormatting.RED)), false);
        } else {
            announce(p, "lost a life", ChatFormatting.GOLD, SoundEvents.ELDER_GUARDIAN_CURSE);
            p.sendSystemMessage(info("You lost a life. Lives left: " + r.lives + "/" + MAX_LIVES));
        }
    }

    /** Title over everyone's screen with the player's team-coloured name, plus a sound for everyone. */
    private static void announce(ServerPlayer p, String subtitle, ChatFormatting color, SoundEvent sound) {
        Component sub = Component.literal(subtitle).withStyle(color);
        for (ServerPlayer other : server.getPlayerList().getPlayers()) showTitle(other, p.getDisplayName(), sub, sound);
    }

    /**
     * Op command for the start of the season: every known player gets 2..6 lives. Eliminated players come back.
     * The market listing is dropped, and so is an unsold life still owed to a player, because lives were just re-rolled.
     */
    public static int randomizeAll() {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) ensure(p);
        store.data.listing = null;
        store.data.owedLife = null;
        for (java.util.Map.Entry<String, LifeStore.PlayerRec> e : store.data.players.entrySet()) {
            LifeStore.PlayerRec r = e.getValue();
            int prev = r.lives;
            r.lives = ThreadLocalRandom.current().nextInt(MIN_ROLL, MAX_LIVES + 1);
            applyTeam(r.name, r.lives);
            ServerPlayer online = server.getPlayerList().getPlayer(java.util.UUID.fromString(e.getKey()));
            if (online == null) continue; // offline players see their new lives with /lives
            if (prev == 0 && online.isAlive()) revive(online);
            rollLives(online, r.lives);
        }
        store.save();
        return store.data.players.size();
    }

    /** Numbers flicker on screen like a slot machine, then land on the rolled lives. */
    private static void rollLives(ServerPlayer p, int lives) {
        int spins = 14;
        for (int i = 0; i <= spins; i++) {
            boolean last = i == spins;
            int shown = last ? lives : ThreadLocalRandom.current().nextInt(MIN_ROLL, MAX_LIVES + 1);
            // Spins slow down towards the end.
            later(i * 3 + i * i / 4, () -> {
                if (p.hasDisconnected()) return;
                showTitle(p, 0, livesText(shown), last ? info("Good luck.") : Component.empty(),
                        last ? SoundEvents.PLAYER_LEVELUP : SoundEvents.EXPERIENCE_ORB_PICKUP);
                if (last) p.sendSystemMessage(info("You rolled ").copy().append(livesText(lives))
                        .append(info(" (max " + MAX_LIVES + ").")));
            });
        }
    }

    /** On-screen title and a sound for one player. */
    public static void showTitle(ServerPlayer to, Component title, Component subtitle, SoundEvent sound) {
        showTitle(to, 10, title, subtitle, sound);
    }

    /** fadeIn 0 is for titles that change quickly (countdowns), so they don't flicker. */
    public static void showTitle(ServerPlayer to, int fadeIn, Component title, Component subtitle, SoundEvent sound) {
        to.connection.send(new ClientboundSetTitlesAnimationPacket(fadeIn, 60, 20));
        // Subtitle first: the title packet is what makes the client show both.
        to.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        to.connection.send(new ClientboundSetTitleTextPacket(title));
        // ServerPlayer#playNotifySound was removed in 26.4; this is the packet it used to send.
        to.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                SoundSource.MASTER, to.getX(), to.getY(), to.getZ(), 1.0f, 1.0f, to.getRandom().nextLong()));
    }

    private static void eliminate(ServerPlayer p) {
        if (p.level() instanceof ServerLevel level) {
            LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
            if (bolt != null) {
                bolt.setPos(p.getX(), p.getY(), p.getZ());
                bolt.setVisualOnly(true);
                level.addFreshEntity(bolt);
            }
        }
        announce(p, "has been eliminated", ChatFormatting.DARK_RED, SoundEvents.LIGHTNING_BOLT_THUNDER);
        server.getPlayerList().broadcastSystemMessage(
                Component.literal("\u2620 ").append(p.getName())
                        .append(" has run out of lives and is permanently ELIMINATED!")
                        .withStyle(ChatFormatting.RED, ChatFormatting.BOLD), false);
        // Spectator mode is applied on respawn (onRespawn) because the player is dead right now.
    }

    /** Admin set: online players get their game mode fixed immediately. */
    public static void adminSet(String uuid, int lives) {
        LifeStore.PlayerRec r = store.data.players.get(uuid);
        if (r == null) return;
        int prev = r.lives;
        setLives(uuid, lives);
        ServerPlayer online = server.getPlayerList().getPlayer(java.util.UUID.fromString(uuid));
        if (online == null) return;
        online.sendSystemMessage(info("An admin set your lives to ").copy().append(livesText(r.lives)).append(info(".")));
        if (online.isAlive()) {
            if (r.lives == 0) online.setGameMode(GameType.SPECTATOR);
            else if (prev == 0) revive(online);
        }
    }

    /**
     * Back to survival on solid ground. A spectator can be flying or inside blocks, and switching them in place
     * makes them fall (Dec 19 group test). Highest solid block at their x/z inside the border, else world spawn.
     */
    public static void revive(ServerPlayer p) {
        ServerLevel level = p.level();
        BlockPos at = level.getWorldBorder().clampToBounds(p.getX(), p.getY(), p.getZ());
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ());
        if (y > level.getMinY()) {
            p.teleportTo(level, at.getX() + 0.5, y, at.getZ() + 0.5, Relative.ROTATION, 0, 0, true);
        } else {
            LevelData.RespawnData spawn = level.getWorldBorderAdjustedRespawnData(server.overworld().getRespawnData());
            ServerLevel to = server.getLevel(spawn.dimension());
            if (to == null) to = server.overworld();
            BlockPos sp = spawn.pos();
            p.teleportTo(to, sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5, Set.of(), spawn.yaw(), spawn.pitch(), true);
        }
        p.resetFallDistance();
        p.setGameMode(GameType.SURVIVAL);
    }
}
