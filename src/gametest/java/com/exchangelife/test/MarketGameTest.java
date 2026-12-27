package com.exchangelife.test;

import com.exchangelife.ItemLookup;
import com.exchangelife.LifeManager;
import com.exchangelife.LifeStore;
import com.exchangelife.Market;
import com.exchangelife.MarketMenu;
import com.exchangelife.Shop;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Tests run one after another on the server thread and all share LifeManager.store,
 * so each test starts with reset().
 */
public class MarketGameTest {
    private static final int BUY_SLOT = 13; // MarketMenu.BUY_SLOT

    private static void reset() {
        LifeManager.store.data.listing = null;
        LifeManager.store.data.lastListed = System.currentTimeMillis(); // no new life falls due during a test
        LifeManager.store.data.players.clear();
        LifeManager.store.data.claims.clear();
        LifeManager.store.data.session = false;
        LifeManager.store.data.ticksLeft = -1;
        LifeManager.store.data.bogeymen.clear();
        LifeManager.store.data.bogeymanCount = 1;
    }

    private static ServerPlayer player(GameTestHelper h, int lives) {
        ServerPlayer p = h.makeMockServerPlayerInLevel();
        p.getInventory().clearContent();
        p.setGameMode(GameType.SURVIVAL);
        LifeManager.ensure(p);
        LifeManager.setLives(LifeManager.uuid(p), lives);
        return p;
    }

    // Mock players override gameMode() to CREATIVE (so isSpectator() is always false); read the real mode.
    private static GameType mode(ServerPlayer p) { return p.gameMode.getGameModeForPlayer(); }

    private static int lives(ServerPlayer p) { return LifeManager.ensure(p).lives; }

    private static String team(ServerPlayer p) {
        return p.level().getServer().getScoreboard().getPlayersTeam(p.getGameProfile().name()).getName();
    }

    static Path dataFile() { return LifeManager.server.getWorldPath(LevelResource.ROOT).resolve("exchangelife.json"); }

    private static void op(MinecraftServer server, String cmd) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), cmd);
    }

    private static void run(ServerPlayer p, String cmd) {
        p.level().getServer().getCommands().performPrefixedCommand(p.createCommandSourceStack(), cmd);
    }

    /** The server puts up a life at this price. */
    static LifeStore.Listing list(Item item, int amount) {
        LifeStore.Listing l = new LifeStore.Listing();
        l.itemId = ItemLookup.idOf(item);
        l.amount = amount;
        l.seller = Shop.SELLER;
        LifeManager.store.data.listing = l;
        return l;
    }

    @GameTest
    public void buyMovesLivesAndOnlyPlainItems(GameTestHelper h) {
        reset();
        ServerPlayer other = player(h, 3);
        ServerPlayer buyer = player(h, 3);

        ItemStack named = new ItemStack(Items.DIAMOND, 5);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Heirloom"));
        buyer.getInventory().setItem(0, named);
        buyer.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 7));

        list(Items.DIAMOND, 5);

        Market.buy(buyer);

        h.assertTrue(LifeManager.store.data.listing == null, "listing cleared");
        h.assertValueEqual(lives(buyer), 4, "buyer lives");
        h.assertValueEqual(lives(other), 3, "nobody else loses a life");
        h.assertValueEqual(buyer.getInventory().getItem(0).getCount(), 5, "named diamonds untouched");
        h.assertValueEqual(buyer.getInventory().getItem(1).getCount(), 2, "plain diamonds paid");
        h.assertValueEqual(other.getInventory().countItem(Items.DIAMOND), 0, "nobody is paid");
        h.assertTrue(LifeManager.store.data.claims.isEmpty(), "payment is destroyed, not stashed");
        h.succeed();
    }

    @GameTest
    public void refusedBuyersLoseNothing(GameTestHelper h) {
        reset();
        ServerPlayer out = player(h, 0), shortOne = player(h, 3), capped = player(h, 6);
        list(Items.DIAMOND, 3);
        for (ServerPlayer p : new ServerPlayer[]{out, shortOne, capped}) {
            int lives = lives(p), items = p == shortOne ? 2 : 64;
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, items));
            Market.buy(p);
            h.assertValueEqual(lives(p), lives, "refused buyer's lives");
            h.assertValueEqual(p.getInventory().countItem(Items.DIAMOND), items, "refused buyer's items");
            h.assertTrue(LifeManager.store.data.listing != null, "life still for sale");
        }
        run(out, "market");
        h.assertTrue(!(out.containerMenu instanceof MarketMenu), "/market refuses players at 0 lives");
        run(capped, "market");
        h.assertTrue(!(capped.containerMenu instanceof MarketMenu), "/market refuses players at the cap");
        h.succeed();
    }

    @GameTest
    public void twoBuyersAtOnceOnlyOnePays(GameTestHelper h) {
        reset();
        ServerPlayer a = player(h, 3), b = player(h, 3);
        list(Items.DIAMOND, 5);
        for (ServerPlayer p : new ServerPlayer[]{a, b}) {
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 5));
            MarketMenu.open(p);
        }
        a.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.PICKUP, a);
        b.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.PICKUP, b);
        Market.buy(b); // and without the menu's own check
        h.assertValueEqual(lives(a), 4, "first buyer gets the life");
        h.assertValueEqual(a.getInventory().countItem(Items.DIAMOND), 0, "first buyer pays");
        h.assertValueEqual(lives(b), 3, "second buyer gets nothing");
        h.assertValueEqual(b.getInventory().countItem(Items.DIAMOND), 5, "second buyer pays nothing");
        h.succeed();
    }

    @GameTest
    public void paymentIsTakenAcrossSlots(GameTestHelper h) {
        reset();
        ServerPlayer p = player(h, 2);
        for (int i = 3; i < 8; i++) p.getInventory().setItem(i, new ItemStack(Items.SPYGLASS));
        list(Items.SPYGLASS, 4);
        Market.buy(p);
        h.assertValueEqual(lives(p), 3, "paid with single spyglasses");
        h.assertValueEqual(p.getInventory().countItem(Items.SPYGLASS), 1, "four of five spyglasses taken");

        p.getInventory().setItem(10, new ItemStack(Items.ENDER_PEARL, 16));
        p.getInventory().setItem(35, new ItemStack(Items.ENDER_PEARL, 8));
        list(Items.ENDER_PEARL, 20);
        Market.buy(p);
        h.assertValueEqual(lives(p), 4, "paid with two stacks of pearls");
        h.assertValueEqual(p.getInventory().countItem(Items.ENDER_PEARL), 4, "20 of 24 pearls taken");
        h.succeed();
    }

    @GameTest
    public void guiBuysOnlyTheListingItShowed(GameTestHelper h) {
        reset();
        ServerPlayer buyer = player(h, 3);
        buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 64));

        // Empty market: clicking the barrier does nothing.
        MarketMenu.open(buyer);
        buyer.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.PICKUP, buyer);
        h.assertValueEqual(lives(buyer), 3, "empty market click is harmless");

        // The next day's life replaces this one while the buyer's GUI is open.
        list(Items.DIAMOND, 5);
        MarketMenu.open(buyer);
        list(Items.DIAMOND, 60);
        buyer.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.PICKUP, buyer);
        h.assertValueEqual(lives(buyer), 3, "stale GUI does not buy");
        h.assertValueEqual(buyer.getInventory().countItem(Items.DIAMOND), 64, "stale GUI takes nothing");

        // Other slots and click types never move items.
        MarketMenu.open(buyer);
        buyer.containerMenu.clicked(11, 0, ContainerInput.PICKUP, buyer);
        buyer.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.QUICK_MOVE, buyer);
        h.assertTrue(buyer.containerMenu.getCarried().isEmpty(), "nothing picked up");
        h.assertValueEqual(lives(buyer), 3, "shift-click does not buy");

        // A fresh GUI buys at the shown price.
        buyer.containerMenu.clicked(BUY_SLOT, 0, ContainerInput.PICKUP, buyer);
        h.assertValueEqual(lives(buyer), 4, "fresh GUI buys");
        h.assertValueEqual(buyer.getInventory().countItem(Items.DIAMOND), 4, "paid the shown price");
        h.succeed();
    }

    @GameTest
    public void deathsColoursAndElimination(GameTestHelper h) {
        reset();
        ServerPlayer p = player(h, 5);
        h.assertValueEqual(team(p), "el_4plus", "5 lives is dark green");
        LifeManager.onDeath(p);
        h.assertValueEqual(lives(p), 4, "death costs one life");
        LifeManager.onDeath(p);
        h.assertValueEqual(team(p), "el_3", "3 lives team");
        LifeManager.onDeath(p);
        h.assertValueEqual(team(p), "el_2", "2 lives team");
        LifeManager.onDeath(p);
        h.assertValueEqual(team(p), "el_1", "1 life is red");
        LifeManager.onDeath(p);
        h.assertValueEqual(lives(p), 0, "eliminated");
        h.assertValueEqual(team(p), "el_0", "0 lives is gray");
        LifeManager.onDeath(p);
        h.assertValueEqual(lives(p), 0, "never below zero");
        LifeManager.onRespawn(p);
        h.assertValueEqual(mode(p), GameType.SPECTATOR, "respawns as spectator");
        h.succeed();
    }

    @GameTest
    public void adminAndOfflineRevive(GameTestHelper h) {
        reset();
        ServerPlayer p = player(h, 0);
        p.setGameMode(GameType.SPECTATOR);
        p.level().getChunk(p.blockPosition()); // in a fresh test world it isn't loaded yet, and revive would use world spawn
        p.teleportTo(p.getX(), p.level().getMaxY() - 5, p.getZ()); // a spectator flying high, as in the Dec 19 test
        p.fallDistance = 50;
        LifeManager.adminSet(LifeManager.uuid(p), 9);
        h.assertValueEqual(lives(p), 6, "admin set is clamped to the cap");
        h.assertValueEqual(mode(p), GameType.SURVIVAL, "online revive returns to survival");
        h.assertValueEqual(p.getY(), (double) p.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                p.getBlockX(), p.getBlockZ()), "revive puts a floating spectator on the ground");
        h.assertTrue(p.fallDistance == 0, "revive clears fall distance");
        LifeManager.adminSet(LifeManager.uuid(p), 0);
        h.assertValueEqual(mode(p), GameType.SPECTATOR, "admin elimination makes spectator");

        // Not testable here: "rejoins as spectator with lives left -> survival" (onJoin), because
        // isSpectator() is always false on mock players. Joining with 0 lives still is:
        LifeStore.PlayerRec r = LifeManager.ensure(p);
        r.lives = 0;
        p.setGameMode(GameType.SURVIVAL);
        LifeManager.onJoin(p);
        h.assertValueEqual(mode(p), GameType.SPECTATOR, "join with 0 lives is spectator");
        h.succeed();
    }

    /** Payment owed to a seller by a save from before 1.2.0. */
    @GameTest
    public void oldPaymentCanStillBeCollected(GameTestHelper h) throws Exception {
        reset();
        ServerPlayer seller = player(h, 3);
        Files.writeString(dataFile(), "{\"players\":{\"" + LifeManager.uuid(seller) + "\":{\"name\":\""
                + seller.getGameProfile().name() + "\",\"lives\":3}},\"claims\":{\"" + LifeManager.uuid(seller)
                + "\":[{\"itemId\":\"minecraft:diamond\",\"count\":10}]}}");
        LifeManager.store = LifeStore.load(LifeManager.server);
        Shop.start();
        for (int i = 0; i < 36; i++) seller.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        LifeManager.onJoin(seller);
        h.assertValueEqual(seller.getInventory().countItem(Items.DIAMOND), 0, "full inventory gets nothing yet");

        seller.getInventory().setItem(0, ItemStack.EMPTY);
        run(seller, "claim");
        h.assertValueEqual(seller.getInventory().countItem(Items.DIAMOND), 10, "/claim delivers the payment");
        run(seller, "claim");
        h.assertValueEqual(seller.getInventory().countItem(Items.DIAMOND), 10, "only once");
        h.assertTrue(LifeManager.store.data.claims.isEmpty(), "claim removed");
        h.succeed();
    }

    @GameTest
    public void commandsParseAndRun(GameTestHelper h) {
        reset();
        ServerPlayer p = player(h, 3);
        MinecraftServer server = p.level().getServer();
        run(p, "lives");
        run(p, "selllife minecraft:diamond 5");
        h.assertTrue(LifeManager.store.data.listing == null && lives(p) == 3, "/selllife is gone");
        list(Items.DIAMOND, 5);
        run(p, "market");
        h.assertTrue(p.containerMenu instanceof MarketMenu, "/market opens the GUI");
        run(p, "claim");

        run(p, "exchangelife setlives " + p.getGameProfile().name() + " 4");
        h.assertValueEqual(lives(p), 3, "non-op cannot use admin command");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "exchangelife setlives " + p.getGameProfile().name() + " 4");
        h.assertValueEqual(lives(p), 4, "op can set lives by name");
        op(server, "exchangelife clearmarket");
        h.assertTrue(LifeManager.store.data.listing == null, "op clearmarket");
        h.assertValueEqual(lives(p), 4, "clearmarket refunds nobody");

        String name = p.getGameProfile().name();
        op(server, "exchangelife removelives " + name + " 2");
        h.assertValueEqual(lives(p), 2, "removelives");
        op(server, "exchangelife addlives " + name + " 9");
        h.assertValueEqual(lives(p), 6, "addlives clamps to the cap");
        op(server, "exchangelife lives");
        op(server, "exchangelife bogeymen 3");
        h.assertValueEqual(LifeManager.store.data.bogeymanCount, 3, "bogeymen count set");
        op(server, "exchangelife session start 45");
        h.assertValueEqual(LifeManager.store.data.ticksLeft, 45 * 1200L, "session start with minutes");
        op(server, "exchangelife session pause");
        h.assertTrue(LifeManager.store.data.paused, "session pause");
        run(p, "session");
        run(p, "bogeyman fail");
        h.assertValueEqual(lives(p), 6, "non-Bogeyman /bogeyman fail changes nothing");
        run(p, "exchangelife session end");
        h.assertTrue(LifeManager.store.data.session, "non-op cannot end the session");
        op(server, "exchangelife session end");
        h.assertTrue(!LifeManager.store.data.session, "op ends the session");
        h.succeed();
    }

    @GameTest
    public void unreadableDataFileStopsInsteadOfWiping(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        Path file = dataFile();
        LifeManager.store.save();
        Files.writeString(file, "{ not json");
        boolean refused = false;
        try {
            LifeStore.load(server);
        } catch (RuntimeException expected) {
            refused = true;
        }
        String after = Files.readString(file);
        LifeManager.store.save(); // put the real data back for later tests
        h.assertTrue(refused, "load refuses a broken file");
        h.assertValueEqual(after, "{ not json", "broken file left untouched");
        h.succeed();
    }
}
