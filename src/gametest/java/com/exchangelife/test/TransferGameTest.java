package com.exchangelife.test;

import com.exchangelife.LifeManager;
import com.exchangelife.LifeStore;
import com.exchangelife.Session;
import com.exchangelife.Transfer;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class TransferGameTest {
    private static final long DAY = 24 * 3_600_000L;

    /** A real ServerPlayer (not the creative mock) that keeps the chat it was sent. */
    static final class Recorder extends ServerPlayer {
        final List<String> chat = new ArrayList<>();
        Recorder(GameTestHelper h, CommonListenerCookie c) {
            super(h.getLevel().getServer(), h.getLevel(), c.gameProfile(), c.clientInformation());
        }
        @Override public void sendSystemMessage(Component msg, boolean overlay) {
            chat.add(msg.getString());
            super.sendSystemMessage(msg, overlay);
        }
    }

    private static LifeStore.Data data() { return LifeManager.store.data; }

    private static void reset() {
        data().players.clear();
        data().listing = null;
        data().lastListed = System.currentTimeMillis(); // no new life falls due during a test
        data().claims.clear();
        data().session = false;
        data().bogeymen.clear();
    }

    private static Connection connection() {
        Connection c = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(c);
        return c;
    }

    static Recorder player(GameTestHelper h, String name, int lives) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        Recorder p = new Recorder(h, cookie);
        h.getLevel().getServer().getPlayerList().placeNewPlayer(connection(), p, cookie);
        p.level().getChunk(p.blockPosition()); // loaded, as it would be around a real player
        p.setGameMode(lives > 0 ? GameType.SURVIVAL : GameType.SPECTATOR);
        LifeManager.setLives(LifeManager.uuid(p), lives);
        p.chat.clear();
        return p;
    }

    static void quit(ServerPlayer p) { p.level().getServer().getPlayerList().remove(p); }

    /** Joins the way the vanilla login does: load the saved player file, load the chunks, spawn. */
    static ServerPlayer join(ServerPlayer old) {
        MinecraftServer server = LifeManager.server;
        PrepareSpawnTask task = new PrepareSpawnTask(server, new NameAndId(old.getGameProfile()));
        task.start(packet -> {});
        server.managedBlock(task::tick);
        return task.spawnPlayer(connection(), CommonListenerCookie.createInitial(old.getGameProfile(), false));
    }

    static LifeStore.PlayerRec rec(ServerPlayer p) { return data().players.get(LifeManager.uuid(p)); }

    private static void give(ServerPlayer from, ServerPlayer to) {
        LifeManager.server.getCommands().performPrefixedCommand(from.createCommandSourceStack(),
                Transfer.COMMAND + " " + to.getGameProfile().name());
    }

    static void fly(ServerPlayer p) { p.teleportTo(p.getX(), p.level().getMaxY() - 5, p.getZ()); }

    static double ground(ServerPlayer p) {
        return p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getBlockX(), p.getBlockZ());
    }

    private static void assertRefused(GameTestHelper h, Recorder from, ServerPlayer to, String reason) {
        int fromLives = rec(from).lives, toLives = rec(to).lives;
        long last = rec(from).lastGift;
        from.chat.clear();
        give(from, to);
        h.assertValueEqual(rec(from).lives, fromLives, reason + ": giver's lives");
        h.assertValueEqual(rec(to).lives, toLives, reason + ": target's lives");
        h.assertValueEqual(rec(from).lastGift, last, reason + ": day not used up");
        h.assertTrue(from.chat.size() == 1 && from.chat.get(0).contains(reason), "expected '" + reason + "', got " + from.chat);
    }

    @GameTest
    public void giveMovesOneLifeAndTellsOnlyBoth(GameTestHelper h) {
        reset();
        Recorder a = player(h, "GiveA", 3), b = player(h, "GiveB", 3), other = player(h, "GiveOther", 3);
        for (Recorder p : List.of(a, b, other)) p.chat.clear(); // join messages of the later players
        h.assertTrue(!data().session, "works without a session");
        give(a, b);
        h.assertValueEqual(rec(a).lives, 2, "giver pays one");
        h.assertValueEqual(rec(b).lives, 4, "target gains one");
        h.assertValueEqual(a.chat, List.of("You gave a life to GiveB. You now have 2 lives."), "giver's message");
        h.assertValueEqual(b.chat, List.of("GiveA gave you a life. You now have 4 lives."), "target's message");
        h.assertTrue(other.chat.isEmpty(), "nobody else is told");
        data().session = true;
        give(b, a);
        h.assertValueEqual(rec(a).lives, 3, "works during a session");
        data().session = false;
        h.succeed();
    }

    @GameTest
    public void refusalsChangeNothing(GameTestHelper h) {
        reset();
        Recorder a = player(h, "RefA", 3), red = player(h, "RefRed", 1), out = player(h, "RefOut", 0);
        Recorder capped = player(h, "RefCap", 6), b = player(h, "RefB", 5);
        assertRefused(h, red, a, "at least 2 lives");
        assertRefused(h, out, a, "at least 2 lives");
        assertRefused(h, a, a, "yourself");
        assertRefused(h, a, capped, "the maximum");
        a.chat.clear();
        LifeManager.server.getCommands().performPrefixedCommand(a.createCommandSourceStack(), Transfer.COMMAND + " Nobody");
        h.assertTrue(a.chat.toString().contains("Unknown player") && rec(a).lives == 3, "unknown player refused");

        give(a, b);
        h.assertValueEqual(rec(b).lives, 6, "refusals did not use up the day; giving up to the cap works");
        h.succeed();
    }

    @GameTest
    public void bogeymanIsRefusedPrivatelyUntilTheHuntEnds(GameTestHelper h) {
        reset();
        Recorder bogey = player(h, "BogA", 5), b = player(h, "BogB", 3);
        data().session = true;
        data().bogeymen.add(LifeManager.uuid(bogey));
        b.chat.clear();
        assertRefused(h, bogey, b, "Bogeyman");
        h.assertTrue(b.chat.isEmpty(), "nobody else learns who the Bogeyman is");
        give(b, bogey);
        h.assertValueEqual(rec(bogey).lives, 6, "giving to a Bogeyman works, so it reveals nothing");
        h.assertTrue(!b.chat.toString().contains("Bogeyman"), "giver learns nothing");
        LifeManager.setLives(LifeManager.uuid(b), 3);
        Session.onKill(b, bogey);
        give(bogey, b);
        h.assertValueEqual(rec(b).lives, 4, "a cured Bogeyman can give");

        LifeManager.setLives(LifeManager.uuid(bogey), 5);
        rec(bogey).lastGift = 0;
        data().bogeymen.add(LifeManager.uuid(bogey));
        Session.end();
        LifeManager.setLives(LifeManager.uuid(bogey), 5);
        give(bogey, b);
        h.assertValueEqual(rec(b).lives, 5, "can give after the session ends");
        h.succeed();
    }

    @GameTest
    public void cooldownIsRealTimeAndSurvivesARestart(GameTestHelper h) throws Exception {
        reset();
        Recorder a = player(h, "CoolA", 6), b = player(h, "CoolB", 1), c = player(h, "CoolC", 1);
        long before = System.currentTimeMillis();
        give(a, b);
        h.assertTrue(rec(a).lastGift >= before && rec(a).lastGift <= System.currentTimeMillis(), "real timestamp");
        assertRefused(h, a, c, "every 24 hours");

        // Restart: only what is in the file is left.
        MinecraftServer server = LifeManager.server;
        LifeManager.store = LifeStore.load(server);
        h.assertValueEqual(rec(a).lives, 5, "giver's life saved");
        h.assertValueEqual(rec(b).lives, 2, "target's life saved");
        assertRefused(h, a, c, "every 24 hours");
        give(b, c);
        h.assertValueEqual(rec(c).lives, 2, "receiving does not start a cooldown");

        rec(a).lastGift = System.currentTimeMillis() - DAY + 60_000;
        assertRefused(h, a, c, "every 24 hours");
        rec(a).lastGift = System.currentTimeMillis() - DAY;
        give(a, c);
        h.assertValueEqual(rec(c).lives, 3, "allowed again after 24 hours");

        // A 1.0.1 file has no transfer fields.
        Path file = server.getWorldPath(LevelResource.ROOT).resolve("exchangelife.json");
        Files.writeString(file, "{\"players\":{\"" + LifeManager.uuid(a) + "\":{\"name\":\"CoolA\",\"lives\":3},\""
                + LifeManager.uuid(b) + "\":{\"name\":\"CoolB\",\"lives\":3}}}");
        LifeManager.store = LifeStore.load(server);
        quit(b);
        give(a, b);
        h.assertValueEqual(rec(b).lives, 4, "1.0.1 data file works");
        h.succeed();
    }

    @GameTest
    public void onlineReviveHappensOnce(GameTestHelper h) {
        reset();
        Recorder a = player(h, "OnA", 3), a2 = player(h, "OnA2", 3), out = player(h, "OnOut", 0);
        fly(out);
        give(a, out);
        h.assertValueEqual(rec(out).lives, 1, "back with 1 life");
        h.assertValueEqual(out.getTeam().getName(), "el_1", "back red");
        h.assertValueEqual(out.gameMode(), GameType.SURVIVAL, "back in survival");
        h.assertValueEqual(out.getY(), ground(out), "back on the ground");
        fly(out); // a second revive would bring them down again
        double y = out.getY();
        give(a2, out);
        h.assertValueEqual(rec(out).lives, 2, "second gift counts");
        h.assertValueEqual(out.getY(), y, "second gift does not revive again");
        quit(out);
        ServerPlayer back = join(out);
        h.assertValueEqual(back.getY(), y, "rejoining does not revive again");
        h.assertValueEqual(rec(out).lives, 2, "rejoining adds nothing");
        h.succeed();
    }

    @GameTest
    public void offlineReviveOnNextJoinHappensOnce(GameTestHelper h) {
        reset();
        Recorder a = player(h, "OffA", 3), a2 = player(h, "OffA2", 3), a3 = player(h, "OffA3", 3), out = player(h, "OffOut", 0);
        fly(out);
        double y = out.getY();
        quit(out);
        ServerPlayer still = join(out);
        h.assertValueEqual(still.gameMode(), GameType.SPECTATOR, "no gift yet: still a spectator");
        h.assertValueEqual(still.getY(), y, "saved position is loaded");
        quit(still);

        give(a, out);
        give(a2, out);
        h.assertValueEqual(rec(out).lives, 2, "both offline gifts count");
        LifeManager.store = LifeStore.load(LifeManager.server); // the server restarts before they join
        h.assertValueEqual(rec(out).giftsFrom, List.of("OffA", "OffA2"), "givers remembered");

        // The transfer above and one right after the join, all in the same tick.
        ServerPlayer back = join(out);
        h.assertValueEqual(back.gameMode(), GameType.SURVIVAL, "revived on join");
        h.assertValueEqual(back.getY(), ground(back), "revived on the ground");
        h.assertTrue(rec(out).giftsFrom.isEmpty(), "told once");
        fly(back);
        give(a3, out);
        h.assertValueEqual(rec(out).lives, 3, "gift right after the join counts once");
        h.assertValueEqual(back.getY(), y, "and does not revive again");

        // The message itself, on a player whose chat we can read.
        rec(a).giftsFrom.add("Someone");
        LifeManager.onJoin(a);
        h.assertTrue(a.chat.contains("Someone gave you a life. You now have 2 lives."), "offline gift notice, got " + a.chat);
        h.succeed();
    }

    /** Joining and then getting the life, in one tick: the transfer revives, the join didn't. */
    @GameTest
    public void joinThenGiftRevivesOnce(GameTestHelper h) {
        reset();
        Recorder a = player(h, "JoinA", 3), out = player(h, "JoinOut", 0);
        fly(out);
        quit(out);
        ServerPlayer back = join(out);
        h.assertValueEqual(back.gameMode(), GameType.SPECTATOR, "joined eliminated");
        give(a, out);
        h.assertValueEqual(rec(out).lives, 1, "one life");
        h.assertValueEqual(back.gameMode(), GameType.SURVIVAL, "revived by the transfer");
        h.assertValueEqual(back.getY(), ground(back), "on the ground");
        h.succeed();
    }

    /** Eliminated over the End void: no ground there, so the revive has to change dimension during the join. */
    @GameTest
    public void offlineReviveFromTheVoid(GameTestHelper h) {
        reset();
        Recorder a = player(h, "VoidA", 3), out = player(h, "VoidOut", 0);
        MinecraftServer server = LifeManager.server;
        for (int y = 0; y < 10; y++) { // the test world's End is flat ground: dig through it
            server.getLevel(Level.END).setBlockAndUpdate(new BlockPos(500, y, 500), Blocks.AIR.defaultBlockState());
        }
        out.teleportTo(server.getLevel(Level.END), 500.5, 80, 500.5, java.util.Set.of(), 0, 0, true);
        quit(out);
        give(a, out);
        ServerPlayer back = join(out);
        h.assertValueEqual(back.gameMode(), GameType.SURVIVAL, "revived");
        h.assertValueEqual(back.level().dimension(), Level.OVERWORLD, "at world spawn");
        h.assertTrue(server.overworld().players().contains(back), "in the overworld");
        h.assertTrue(!server.getLevel(Level.END).players().contains(back), "not left behind in the End as well");
        h.succeed();
    }

    @GameTest
    public void deathScreenGiftStillWorks(GameTestHelper h) {
        reset();
        Recorder a = player(h, "DeadA", 3), dead = player(h, "DeadB", 0);
        dead.setGameMode(GameType.SURVIVAL);
        dead.setHealth(0);
        give(a, dead);
        h.assertTrue(!dead.isAlive() && rec(dead).lives == 1, "gift on the death screen counts, no early revive");
        LifeManager.onRespawn(dead);
        h.assertValueEqual(dead.gameMode(), GameType.SURVIVAL, "respawns in survival");
        h.succeed();
    }
}
