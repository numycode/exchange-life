package com.exchangelife.test;

import com.exchangelife.ItemLookup;
import com.exchangelife.LifeManager;
import com.exchangelife.LifeStore;
import com.exchangelife.Shop;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class ShopGameTest {
    private static LifeStore.Data data() { return LifeManager.store.data; }

    private static void reset() {
        data().players.clear();
        data().claims.clear();
        data().listing = null;
        data().lastItem = null;
        data().owedLife = null;
        data().lastListed = System.currentTimeMillis();
        Shop.pool = Shop.parse(Shop.DEFAULT_POOL);
    }

    private static long at(String utc) { return Instant.parse(utc).toEpochMilli(); }

    private static void restart() {
        LifeManager.store = LifeStore.load(LifeManager.server);
        Shop.start();
    }

    /** True if this check put up a new life. */
    private static boolean dropsAt(String utc) {
        LifeStore.Listing before = data().listing;
        Shop.check(at(utc));
        return data().listing != before;
    }

    /** A save as 1.1.0 wrote it, with this player's own life listed for 5 diamonds. */
    private static void write110Save(String id, String name, int lives) throws Exception {
        Files.writeString(MarketGameTest.dataFile(), "{\"players\":{\"" + id + "\":{\"name\":\"" + name + "\",\"lives\":" + lives
                + ",\"lastGift\":0,\"giftsFrom\":[]}},\"listing\":{\"itemId\":\"minecraft:diamond\",\"amount\":5,\"seller\":\"" + id
                + "\"},\"claims\":{},\"session\":false,\"paused\":false,\"ticksLeft\":-1,\"revealed\":false,\"bogeymen\":[],\"bogeymanCount\":1}");
    }

    @GameTest
    public void everyRowRollsInsideItsRangeAndNeverRepeats(GameTestHelper h) {
        Map<String, Shop.Range> pool = Shop.parse(Shop.DEFAULT_POOL);
        h.assertValueEqual(pool.size(), 12, "all default items exist");
        Map<String, Set<Integer>> seen = new HashMap<>();
        String last = null;
        for (int i = 0; i < 30_000; i++) {
            LifeStore.Listing l = Shop.roll(pool, last);
            h.assertTrue(!l.itemId.equals(last), "same item twice in a row: " + last);
            seen.computeIfAbsent(l.itemId, k -> new HashSet<>()).add(l.amount);
            last = l.itemId;
        }
        pool.forEach((id, range) -> {
            Set<Integer> amounts = seen.get(id);
            h.assertTrue(amounts.stream().allMatch(n -> n >= range.min() && n <= range.max()), id + " stays inside its range");
            h.assertValueEqual(amounts.size(), range.max() - range.min() + 1, id + " reaches every amount, both ends included");
        });
        Map<String, Shop.Range> one = Map.of("minecraft:clock", new Shop.Range(4, 8));
        h.assertValueEqual(Shop.roll(one, "minecraft:clock").itemId, "minecraft:clock", "a pool of one still sells");
        h.succeed();
    }

    @GameTest
    public void oneLifeADayAndNoBacklog(GameTestHelper h) {
        reset();
        data().lastListed = 0;
        h.assertTrue(dropsAt("2027-01-05T15:00:00Z"), "first start puts one up at any time of day"); // 9:00 CST
        String first = data().listing.itemId;
        h.assertTrue(!dropsAt("2027-01-05T17:59:59Z"), "not before noon");
        h.assertTrue(dropsAt("2027-01-05T18:00:00Z"), "at noon the unsold life is replaced");
        h.assertTrue(!data().listing.itemId.equals(first), "by another item");
        data().listing = null; // bought
        h.assertTrue(!dropsAt("2027-01-06T17:59:59Z"), "a sold life is not replaced early");
        h.assertTrue(dropsAt("2027-01-06T18:00:01Z"), "next day");
        h.assertTrue(dropsAt("2027-01-11T03:00:00Z"), "four missed days put up a life");
        h.assertTrue(!dropsAt("2027-01-11T03:00:01Z"), "but only one");
        h.assertTrue(!dropsAt("2027-01-11T17:59:59Z"), "and none before the next noon");
        h.assertTrue(dropsAt("2027-01-11T18:00:00Z"), "then the normal schedule");
        reset();
        h.succeed();
    }

    @GameTest
    public void noonStaysNoonOverDaylightSaving(GameTestHelper h) {
        reset();
        // Spring forward, 2027-03-14: noon moves from 18:00 to 17:00 UTC.
        data().lastListed = at("2027-03-13T18:00:00Z");
        h.assertTrue(!dropsAt("2027-03-14T16:59:59Z"), "spring: not before noon");
        h.assertTrue(dropsAt("2027-03-14T17:00:00Z"), "spring: at noon, 23 hours later");
        h.assertTrue(!dropsAt("2027-03-15T16:59:59Z"), "spring: next day not before noon");
        h.assertTrue(dropsAt("2027-03-15T17:00:00Z"), "spring: next day at noon");
        // Fall back, 2027-11-07: noon moves from 17:00 to 18:00 UTC.
        data().lastListed = at("2027-11-06T17:00:00Z");
        h.assertTrue(!dropsAt("2027-11-07T17:59:59Z"), "fall: not before noon");
        h.assertTrue(dropsAt("2027-11-07T18:00:00Z"), "fall: at noon, 25 hours later");
        h.assertTrue(!dropsAt("2027-11-08T17:59:59Z"), "fall: next day not before noon");
        h.assertTrue(dropsAt("2027-11-08T18:00:00Z"), "fall: next day at noon");
        reset();
        h.succeed();
    }

    @GameTest
    public void restartMidDayKeepsTheListing(GameTestHelper h) {
        reset();
        data().lastListed = 0;
        Shop.check(System.currentTimeMillis());
        LifeStore.Listing before = data().listing;
        long listed = data().lastListed;
        restart();
        h.assertTrue(data().listing != before && data().listing.itemId.equals(before.itemId)
                && data().listing.amount == before.amount, "same life at the same price after a restart");
        data().listing = null; // bought
        LifeManager.store.save();
        restart();
        h.assertTrue(data().listing == null, "a restart does not put up a second life that day");
        h.assertValueEqual(data().lastListed, listed, "timestamp kept");
        h.assertValueEqual(data().lastItem, before.itemId, "last item kept, so it can't repeat tomorrow");
        reset();
        h.succeed();
    }

    @GameTest
    public void overdueLifeGoesUpOnJoinAndChatSaysSoOnce(GameTestHelper h) {
        reset();
        TransferGameTest.Recorder a = TransferGameTest.player(h, "ShopA", 3);
        ServerPlayer b = TransferGameTest.player(h, "ShopB", 3);
        TransferGameTest.quit(b);
        a.chat.clear();
        data().lastListed = 1; // the server slept for a long time
        TransferGameTest.join(b);
        LifeStore.Listing l = data().listing;
        h.assertTrue(l != null, "joining puts up the overdue life");
        String price = ItemLookup.priceText(ItemLookup.find(l.itemId), l.amount).getString();
        h.assertTrue(a.chat.stream().filter(s -> s.contains("new life is up") && s.contains(price)).count() == 1,
                "chat names the price once, got " + a.chat);

        // Put up while nobody was online: the next check with players online announces it.
        a.chat.clear();
        data().announced = false;
        Shop.check(System.currentTimeMillis());
        Shop.check(System.currentTimeMillis());
        h.assertValueEqual(a.chat.size(), 1, "announced late, once");
        h.assertTrue(data().listing == l, "without a new life");
        reset();
        h.succeed();
    }

    @GameTest
    public void configMistakesFallBackOrAreSkipped(GameTestHelper h) throws Exception {
        reset();
        Map<String, Shop.Range> defaults = Shop.parse(Shop.DEFAULT_POOL);
        for (String broken : new String[]{"", "{ not json", "[1]", "null"}) {
            h.assertValueEqual(Shop.parse(broken), defaults, "broken file uses the defaults: " + broken);
        }
        Map<String, Shop.Range> pool = Shop.parse("""
                {"minecraft:stone": "1-2", "minecraft:nope": "1-2", "Not An Id": "1-2", "minecraft:air": "1-2",
                 "minecraft:clock": "8-4", "minecraft:cookie": null, "minecraft:cobweb": "0-5", "minecraft:jukebox": 7,
                 "minecraft:honeycomb": {}, "minecraft:spyglass": "3-37", "minecraft:dirt": "lots"}""");
        h.assertValueEqual(pool.get("minecraft:stone"), new Shop.Range(1, 2), "a good custom row works");
        for (String id : List.of("clock", "cookie", "cobweb", "jukebox", "honeycomb", "spyglass")) {
            h.assertValueEqual(pool.get("minecraft:" + id), defaults.get("minecraft:" + id), "default for the broken " + id);
        }
        h.assertValueEqual(pool.size(), 7, "unknown items, air and broken rows without a default are skipped");

        // Empty pool: nothing for sale, and yesterday's life goes when its day is over.
        Shop.pool = Shop.parse("{}");
        MarketGameTest.list(Items.DIAMOND, 1);
        data().lastListed = 1;
        Shop.check(System.currentTimeMillis());
        h.assertTrue(data().listing == null, "empty pool means no listing");

        // The real file: created when missing, read when present, never overwritten.
        Path file = FabricLoader.getInstance().getConfigDir().resolve("exchangelife-shop.json");
        Files.deleteIfExists(file);
        Shop.start();
        h.assertValueEqual(Files.readString(file), Shop.DEFAULT_POOL, "default file created");
        h.assertValueEqual(Shop.pool, defaults, "and used");
        Files.writeString(file, "{\"minecraft:stone\": \"5-5\"}");
        Shop.start();
        h.assertValueEqual(Shop.pool, Map.of("minecraft:stone", new Shop.Range(5, 5)), "edited file used");
        Files.writeString(file, "{ oops");
        Shop.start();
        h.assertValueEqual(Shop.pool, defaults, "broken file uses the defaults");
        h.assertValueEqual(Files.readString(file), "{ oops", "and is left alone");
        Files.delete(file);
        reset();
        h.succeed();
    }

    @GameTest
    public void listedPlayerLifeComesBackOnce(GameTestHelper h) throws Exception {
        reset();
        TransferGameTest.Recorder out = TransferGameTest.player(h, "SellerOut", 0);
        TransferGameTest.fly(out);
        TransferGameTest.quit(out);
        String id = LifeManager.uuid(out);
        write110Save(id, "SellerOut", 0);
        restart();
        h.assertValueEqual(TransferGameTest.rec(out).lives, 1, "offline seller at 0 gets the life back");
        h.assertValueEqual(data().listing.seller, Shop.SELLER, "and the server's first life is up");
        restart();
        h.assertValueEqual(TransferGameTest.rec(out).lives, 1, "a second restart returns nothing more");
        ServerPlayer back = TransferGameTest.join(out);
        h.assertValueEqual(back.gameMode(), GameType.SURVIVAL, "revived on join");
        h.assertValueEqual(back.getY(), TransferGameTest.ground(back), "on the ground");
        h.assertValueEqual(TransferGameTest.rec(out).lives, 1, "joining adds nothing");

        // A crash before the first save starts over from the old file: still once.
        write110Save(id, "SellerOut", 3);
        LifeManager.store = LifeStore.load(LifeManager.server);
        restart();
        h.assertValueEqual(TransferGameTest.rec(out).lives, 4, "seller with lives gets one back");

        // Unknown seller: nothing to return, no crash.
        write110Save(UUID.randomUUID().toString(), "Other", 3);
        data().owedLife = null;
        String json = Files.readString(MarketGameTest.dataFile()).replaceFirst("\"seller\":\"[^\"]*\"", "\"seller\":\"" + UUID.randomUUID() + "\"");
        Files.writeString(MarketGameTest.dataFile(), json);
        restart();
        h.assertTrue(data().owedLife == null && Shop.SELLER.equals(data().listing.seller), "unknown seller dropped");
        reset();
        h.succeed();
    }

    @GameTest
    public void listedPlayerLifeWaitsAtTheCap(GameTestHelper h) throws Exception {
        reset();
        TransferGameTest.Recorder p = TransferGameTest.player(h, "SellerCap", 6);
        write110Save(LifeManager.uuid(p), "SellerCap", 6);
        restart();
        h.assertValueEqual(TransferGameTest.rec(p).lives, 6, "never above the cap");
        LifeManager.onJoin(p);
        h.assertValueEqual(TransferGameTest.rec(p).lives, 6, "still waiting");
        LifeManager.onDeath(p);
        LifeManager.store.save();
        restart();
        p.chat.clear();
        LifeManager.onJoin(p);
        LifeManager.onJoin(p);
        h.assertValueEqual(TransferGameTest.rec(p).lives, 6, "returned once there is room, once");
        h.assertValueEqual(p.chat, List.of("The Exchange (your unsold life) gave you a life. You now have 6 lives."), "told once");
        LifeManager.onDeath(p);
        LifeManager.onJoin(p);
        h.assertValueEqual(TransferGameTest.rec(p).lives, 5, "not a second time");
        reset();
        h.succeed();
    }
}
