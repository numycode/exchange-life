package com.exchangelife;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Ops start and end play sessions, optionally with a time limit. Each session up to bogeymanCount random players
 * with 2+ lives are secretly Bogeymen: each must kill a non-red player before the session ends, or drop to 1 life.
 */
public final class Session {
    private static final int REVEAL_TICKS = 200; // 10 s from session start to the reveal
    private static final long MINUTE = 1200;     // ticks
    private static final long[] WARN_MINUTES = {30, 10, 5, 1};
    // Bumped by start and end, so a countdown from an earlier session can't fire into a later one.
    private static int generation;

    private static MutableComponent text(String s, ChatFormatting... f) { return Component.literal(s).withStyle(f); }

    private static List<ServerPlayer> online() { return LifeManager.server.getPlayerList().getPlayers(); }

    private static LifeStore.Data data() { return LifeManager.store.data; }

    private static void broadcast(Component c) { LifeManager.server.getPlayerList().broadcastSystemMessage(c, false); }

    /** "1h 5m", "4m 10s" or "9s". */
    public static String format(long ticks) {
        long s = Math.max(0, ticks) / 20, h = s / 3600, m = s % 3600 / 60;
        return h > 0 ? h + "h " + m + "m" : m > 0 ? m + "m " + s % 60 + "s" : s % 60 + "s";
    }

    /** minutes <= 0: no time limit, an op ends the session. */
    public static Component start(int minutes) {
        LifeStore.Data d = data();
        if (d.session) return LifeManager.err("A session is already running. End it with /exchangelife session end.");
        d.session = true;
        d.paused = false;
        d.ticksLeft = minutes > 0 ? minutes * MINUTE : -1;
        d.revealed = false;
        d.bogeymen.clear();
        LifeManager.store.save();
        int gen = ++generation;
        for (ServerPlayer p : online()) {
            LifeManager.showTitle(p, text("Session started", ChatFormatting.GOLD, ChatFormatting.BOLD),
                    text("The Bogeyman is about to be chosen...", ChatFormatting.GRAY), SoundEvents.BELL_BLOCK);
        }
        String length = minutes > 0 ? "This session lasts " + format(d.ticksLeft) + "." : "This session has no time limit.";
        broadcast(LifeManager.info("A new session has started. " + length + " Check the time left with /session."));
        for (int n = 3; n >= 1; n--) {
            int shown = n;
            LifeManager.later(REVEAL_TICKS - 20 * n, () -> {
                if (gen != generation) return;
                for (ServerPlayer p : online()) {
                    LifeManager.showTitle(p, 0, text(String.valueOf(shown), ChatFormatting.YELLOW, ChatFormatting.BOLD),
                            Component.empty(), SoundEvents.EXPERIENCE_ORB_PICKUP);
                }
            });
        }
        LifeManager.later(REVEAL_TICKS, () -> { if (gen == generation) reveal(); });
        return LifeManager.ok("Session started. " + length + " The Bogeyman will be chosen in 10 seconds.");
    }

    /** Picks the Bogeymen among online players with 2+ lives and tells each eligible player privately. */
    public static void reveal() {
        LifeStore.Data d = data();
        if (!d.session || d.revealed) return; // ended, or already picked this session
        d.revealed = true;
        List<ServerPlayer> eligible = new ArrayList<>();
        for (ServerPlayer p : online()) if (LifeManager.ensure(p).lives >= 2) eligible.add(p);
        if (eligible.isEmpty()) {
            LifeManager.store.save();
            broadcast(LifeManager.info("Nobody could be the Bogeyman this session."));
            return;
        }
        Collections.shuffle(eligible);
        List<ServerPlayer> chosen = eligible.subList(0, Math.min(Math.max(1, d.bogeymanCount), eligible.size()));
        for (ServerPlayer p : chosen) d.bogeymen.add(LifeManager.uuid(p));
        LifeManager.store.save();
        String role = d.bogeymanCount > 1 ? "a Bogeyman" : "the Bogeyman";
        for (ServerPlayer p : eligible) {
            if (chosen.contains(p)) {
                LifeManager.showTitle(p, text("You are " + role + ".", ChatFormatting.RED, ChatFormatting.BOLD),
                        text("Kill a non-red player before the session ends.", ChatFormatting.GRAY), SoundEvents.WITHER_SPAWN);
                p.sendSystemMessage(LifeManager.err("You are " + role + ". Kill a non-red player before the session ends, "
                        + "or you drop to your last life. Keep it secret. Leaving early? Run /bogeyman fail."));
            } else {
                LifeManager.showTitle(p, text("You are NOT " + role + ".", ChatFormatting.GREEN, ChatFormatting.BOLD),
                        Component.empty(), SoundEvents.PLAYER_LEVELUP);
            }
        }
    }

    /** A Bogeyman killing a non-red player is cured. Called before the death is counted. */
    public static void onKill(ServerPlayer victim, ServerPlayer killer) {
        LifeStore.Data d = data();
        if (killer == null || killer == victim || !d.bogeymen.contains(LifeManager.uuid(killer))) return;
        if (LifeManager.ensure(victim).lives < 2) return; // red (or eliminated) victims don't count, as in Last Life
        d.bogeymen.remove(LifeManager.uuid(killer));
        LifeManager.store.save();
        LifeManager.showTitle(killer, text("You are cured!", ChatFormatting.GREEN, ChatFormatting.BOLD),
                text("You are no longer the Bogeyman.", ChatFormatting.GRAY), SoundEvents.PLAYER_LEVELUP);
    }

    /** /bogeyman fail: a Bogeyman leaving early takes the penalty now instead of at session end. */
    public static Component selfFail(ServerPlayer p) {
        if (!data().bogeymen.remove(LifeManager.uuid(p))) return LifeManager.err("You are not a Bogeyman.");
        LifeManager.store.save();
        fail(LifeManager.uuid(p));
        return LifeManager.info("You gave up as the Bogeyman.");
    }

    /** Drops a failed Bogeyman to 1 life and tells everyone. Returns them if online. */
    private static ServerPlayer fail(String uuid) {
        LifeStore.PlayerRec r = data().players.get(uuid);
        if (r == null || r.lives <= 0) return null;
        if (r.lives > 1) LifeManager.setLives(uuid, 1);
        ServerPlayer p = LifeManager.server.getPlayerList().getPlayer(UUID.fromString(uuid));
        if (p != null) {
            LifeManager.showTitle(p, text("You failed.", ChatFormatting.RED, ChatFormatting.BOLD),
                    text("You are now on your last life.", ChatFormatting.GRAY), SoundEvents.ELDER_GUARDIAN_CURSE);
        }
        broadcast(text(r.name, ChatFormatting.RED).append(text(" failed as the Bogeyman and is now RED.", ChatFormatting.RED)));
        return p;
    }

    public static Component end() {
        LifeStore.Data d = data();
        if (!d.session) return LifeManager.err("No session is running.");
        List<String> failed = new ArrayList<>(d.bogeymen);
        generation++;
        d.session = false;
        d.paused = false;
        d.ticksLeft = -1;
        d.revealed = false;
        d.bogeymen.clear();
        LifeManager.store.save();

        List<ServerPlayer> failedOnline = new ArrayList<>();
        for (String uuid : failed) {
            ServerPlayer p = fail(uuid);
            if (p != null) failedOnline.add(p);
        }
        for (ServerPlayer p : online()) {
            if (failedOnline.contains(p)) continue; // keep their "You failed." title on screen
            LifeManager.showTitle(p, text("Session ended", ChatFormatting.GOLD, ChatFormatting.BOLD),
                    Component.empty(), SoundEvents.BELL_BLOCK);
        }
        return LifeManager.ok(failed.isEmpty() ? "Session ended." : "Session ended. " + failed.size() + " Bogeyman failed.");
    }

    public static Component togglePause() {
        LifeStore.Data d = data();
        if (!d.session) return LifeManager.err("No session is running.");
        d.paused = !d.paused;
        LifeManager.store.save();
        for (ServerPlayer p : online()) {
            LifeManager.showTitle(p, text(d.paused ? "Session paused" : "Session resumed", ChatFormatting.GOLD, ChatFormatting.BOLD),
                    Component.empty(), SoundEvents.BELL_BLOCK);
        }
        return LifeManager.ok(d.paused ? "Session paused. Run it again to resume." : "Session resumed.");
    }

    /** What /session shows players. */
    public static Component status() {
        LifeStore.Data d = data();
        if (!d.session) return LifeManager.info("No session is running.");
        if (d.ticksLeft < 0) return LifeManager.info("A session is running with no time limit.");
        return LifeManager.info((d.paused ? "The session is paused. " : "") + format(d.ticksLeft) + " left in the session.");
    }

    /** Every server tick: run the timer, warn as it gets low, and end the session at zero. */
    public static void tick() {
        LifeStore.Data d = data();
        if (!d.session || d.paused || d.ticksLeft < 0) return;
        d.ticksLeft--;
        if (d.ticksLeft <= 0) {
            end();
            return;
        }
        if (d.ticksLeft % MINUTE == 0) {
            LifeManager.store.save(); // a crash loses at most a minute of the timer
            long m = d.ticksLeft / MINUTE;
            for (long w : WARN_MINUTES) {
                if (m == w) broadcast(LifeManager.info(m + (m == 1 ? " minute" : " minutes") + " left in the session."));
            }
        }
        if (d.ticksLeft <= 200 && d.ticksLeft % 20 == 0) {
            for (ServerPlayer p : online()) {
                LifeManager.showTitle(p, 0, text(String.valueOf(d.ticksLeft / 20), ChatFormatting.GOLD, ChatFormatting.BOLD),
                        text("until the session ends", ChatFormatting.GRAY), SoundEvents.EXPERIENCE_ORB_PICKUP);
            }
        }
    }
}
