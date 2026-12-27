package com.exchangelife.test;

import com.exchangelife.LifeManager;
import com.exchangelife.LifeStore;
import com.exchangelife.Session;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.util.UUID;

public class SessionGameTest {
    private static LifeStore.Data data() { return LifeManager.store.data; }

    private static void reset() {
        data().players.clear();
        data().session = false;
        data().paused = false;
        data().ticksLeft = -1;
        data().revealed = false;
        data().bogeymen.clear();
        data().bogeymanCount = 1;
    }

    private static ServerPlayer player(GameTestHelper h, int lives) {
        ServerPlayer p = h.makeMockServerPlayerInLevel();
        LifeManager.ensure(p);
        LifeManager.setLives(LifeManager.uuid(p), lives);
        return p;
    }

    private static int lives(ServerPlayer p) { return LifeManager.ensure(p).lives; }

    private static ServerPlayer onlinePlayer(ServerPlayer any, String uuid) {
        return any.level().getServer().getPlayerList().getPlayer(UUID.fromString(uuid));
    }

    /** Starts a session and picks the Bogeymen at once, without waiting for the countdown. */
    private static void startAndReveal(int minutes) {
        Session.start(minutes);
        Session.reveal();
    }

    @GameTest
    public void randomizeRollsEveryoneTwoToSix(GameTestHelper h) {
        reset();
        ServerPlayer fresh = h.makeMockServerPlayerInLevel();
        h.assertValueEqual(LifeManager.ensure(fresh).lives, 3, "new players start with 3");
        ServerPlayer out = player(h, 0);
        out.setGameMode(GameType.SPECTATOR);
        for (int i = 0; i < 9; i++) player(h, 6);
        LifeManager.store.data.listing = new LifeStore.Listing();

        int n = LifeManager.randomizeAll();
        h.assertTrue(n >= 11, "every player rolled");
        for (LifeStore.PlayerRec r : data().players.values()) {
            h.assertTrue(r.lives >= 2 && r.lives <= 6, "rolled " + r.lives + ", expected 2..6");
        }
        h.assertValueEqual(out.gameMode.getGameModeForPlayer(), GameType.SURVIVAL, "eliminated player is back in survival");
        h.assertTrue(data().listing == null, "listing cleared");
        h.succeed();
    }

    @GameTest
    public void bogeymanIsCuredByAKillOrDropsToRed(GameTestHelper h) {
        reset();
        ServerPlayer a = player(h, 3);
        ServerPlayer b = player(h, 3);
        ServerPlayer red = player(h, 1);

        Session.end();
        h.assertTrue(!data().session, "end without a session does nothing");
        Session.reveal();
        h.assertTrue(data().bogeymen.isEmpty(), "no Bogeyman outside a session");

        // Session 1: the Bogeyman kills a non-red player and is cured.
        Session.start(0);
        Session.start(0);
        h.assertTrue(data().session, "session running");
        Session.reveal();
        h.assertValueEqual(data().bogeymen.size(), 1, "one Bogeyman by default");
        String chosen = data().bogeymen.get(0);
        h.assertTrue(!chosen.equals(LifeManager.uuid(red)), "red players are never chosen");
        ServerPlayer bogey = onlinePlayer(a, chosen);
        h.assertTrue(lives(bogey) >= 2, "Bogeyman has 2+ lives");
        Session.reveal();
        h.assertTrue(data().bogeymen.size() == 1 && data().bogeymen.get(0).equals(chosen), "a second reveal does not re-pick");

        ServerPlayer other = bogey == a ? b : a;
        Session.onKill(bogey, bogey);
        Session.onKill(bogey, other);
        h.assertTrue(data().bogeymen.contains(chosen), "self-kill or being killed does not cure");
        Session.onKill(red, bogey);
        h.assertTrue(data().bogeymen.contains(chosen), "killing a red player does not cure");
        Session.onKill(other, bogey);
        h.assertTrue(data().bogeymen.isEmpty(), "a non-red kill cures the Bogeyman");
        Session.reveal();
        h.assertTrue(data().bogeymen.isEmpty(), "no re-pick after everyone is cured");
        int before = lives(bogey);
        Session.end();
        h.assertTrue(!data().session, "session ended");
        h.assertValueEqual(lives(bogey), before, "cured Bogeyman keeps their lives");

        // Session 2: no kill, so the Bogeyman drops to 1 life.
        startAndReveal(0);
        bogey = onlinePlayer(a, data().bogeymen.get(0));
        LifeManager.setLives(LifeManager.uuid(bogey), 5);
        Session.end();
        h.assertValueEqual(lives(bogey), 1, "failed Bogeyman drops to red");
        h.assertTrue(data().bogeymen.isEmpty(), "Bogeymen cleared after the session");

        // Ending before the countdown finishes means nobody is picked.
        Session.start(0);
        Session.end();
        Session.reveal();
        h.assertTrue(data().bogeymen.isEmpty(), "no Bogeyman after an early end");
        h.succeed();
    }

    @GameTest
    public void severalBogeymenAndSelfFail(GameTestHelper h) {
        reset();
        ServerPlayer a = player(h, 4);
        player(h, 4);
        player(h, 4);
        data().bogeymanCount = 2;
        startAndReveal(0);
        h.assertValueEqual(data().bogeymen.size(), 2, "two Bogeymen picked");
        h.assertTrue(!data().bogeymen.get(0).equals(data().bogeymen.get(1)), "two different players");

        ServerPlayer quitter = onlinePlayer(a, data().bogeymen.get(0));
        Session.selfFail(quitter);
        h.assertValueEqual(lives(quitter), 1, "self-fail drops to red at once");
        h.assertValueEqual(data().bogeymen.size(), 1, "self-failed Bogeyman removed");
        Session.selfFail(quitter);
        h.assertValueEqual(lives(quitter), 1, "a second self-fail changes nothing");

        // Asking for more Bogeymen than eligible players picks everyone eligible.
        Session.end();
        data().bogeymanCount = 99;
        startAndReveal(0);
        for (String uuid : data().bogeymen) {
            h.assertTrue(data().players.get(uuid) == null || data().players.get(uuid).lives >= 2, "only 2+ lives picked");
        }
        h.assertTrue(!data().bogeymen.contains(LifeManager.uuid(quitter)), "red player not picked");
        Session.end();
        h.succeed();
    }

    @GameTest
    public void timerWarnsPausesAndEndsTheSession(GameTestHelper h) {
        reset();
        player(h, 4);
        player(h, 4);
        h.assertValueEqual(Session.format(20 * 3725), "1h 2m", "format hours");
        h.assertValueEqual(Session.format(20 * 250), "4m 10s", "format minutes");
        h.assertValueEqual(Session.format(180), "9s", "format seconds");

        startAndReveal(30);
        h.assertValueEqual(data().ticksLeft, 30 * 1200L, "30 minutes on the clock");
        h.assertTrue(Session.status().getString().contains("30m 0s left"), "status shows time left");

        Session.togglePause();
        Session.tick();
        h.assertValueEqual(data().ticksLeft, 30 * 1200L, "paused timer does not run");
        h.assertTrue(Session.status().getString().contains("paused"), "status says paused");
        Session.togglePause();
        Session.tick();
        h.assertValueEqual(data().ticksLeft, 30 * 1200L - 1, "resumed timer runs");

        String bogey = data().bogeymen.get(0);
        data().ticksLeft = 3;
        Session.tick();
        Session.tick();
        h.assertTrue(data().session, "still running with 1 tick left");
        Session.tick();
        h.assertTrue(!data().session, "session ends when the timer hits zero");
        h.assertValueEqual(data().players.get(bogey).lives, 1, "uncured Bogeyman punished on timeout");
        h.assertTrue(Session.status().getString().contains("No session"), "status after the end");
        h.succeed();
    }

    // Starts late so the other tests (which reset shared data on their first tick) are done.
    @GameTest(maxTicks = 340)
    public void countdownRevealsTheBogeymanAfterTenSeconds(GameTestHelper h) {
        ServerPlayer a = h.makeMockServerPlayerInLevel();
        ServerPlayer b = h.makeMockServerPlayerInLevel();
        h.runAfterDelay(5, () -> {
            reset();
            LifeManager.ensure(a);
            LifeManager.ensure(b);
            LifeManager.setLives(LifeManager.uuid(a), 3);
            LifeManager.setLives(LifeManager.uuid(b), 3);
            Session.start(0);
        });
        // Restart 2 s in: the first countdown must not reveal at 10 s into the old session.
        h.runAfterDelay(45, () -> { Session.end(); Session.start(0); });
        h.runAfterDelay(5 + 210, () -> h.assertTrue(data().bogeymen.isEmpty(), "old countdown did not fire"));
        h.runAfterDelay(45 + 190, () -> h.assertTrue(data().bogeymen.isEmpty(), "not picked before 10 s"));
        h.runAfterDelay(45 + 210, () -> {
            h.assertTrue(!data().bogeymen.isEmpty(), "picked after the countdown");
            Session.end();
            h.succeed();
        });
    }
}
