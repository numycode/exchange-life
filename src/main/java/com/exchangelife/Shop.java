package com.exchangelife;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The server's shop: puts up one life a day at a random price. Market handles the buying. */
public final class Shop {
    // The rules most likely to change:
    public static final LocalTime DROP_TIME = LocalTime.of(12, 0);
    public static final ZoneId ZONE = ZoneId.of("America/Chicago");
    /** First contents of the config file, and the fallback for broken values in it. */
    public static final String DEFAULT_POOL = """
            {
              "minecraft:amethyst_shard": "32-64",
              "minecraft:spyglass": "3-6",
              "minecraft:clock": "4-8",
              "minecraft:glow_ink_sac": "12-24",
              "minecraft:honeycomb": "12-24",
              "minecraft:cookie": "64-128",
              "minecraft:cobweb": "8-16",
              "minecraft:breeze_rod": "4-8",
              "minecraft:ender_pearl": "4-8",
              "minecraft:golden_apple": "3-6",
              "minecraft:phantom_membrane": "3-6",
              "minecraft:jukebox": "4-8"
            }
            """;

    /** Listing.seller of the server's lives. A valid uuid that no player has, so 1.1.0 can still sell the life after a downgrade. */
    public static final String SELLER = "00000000-0000-0000-0000-000000000000";

    public record Range(int min, int max) {}
    private static final Pattern RANGE = Pattern.compile("\\s*(\\d{1,4})\\s*-\\s*(\\d{1,4})\\s*");
    public static Map<String, Range> pool = Map.of();

    /** Server start, before anyone can join. */
    public static void start() {
        loadPool();
        LifeStore.Data d = LifeManager.store.data;
        if (d.listing != null && !SELLER.equals(d.listing.seller)) { // a player's life, listed before 1.2.0
            d.owedLife = d.listing.seller;
            d.listing = null;
            returnOwedLife();
        }
        check(System.currentTimeMillis());
    }

    /** Gives a player's unsold life back, at 0 lives too. At the cap it waits until they join with room for it. */
    static void returnOwedLife() {
        LifeStore.Data d = LifeManager.store.data;
        String id = d.owedLife;
        LifeStore.PlayerRec r = d.players.get(id);
        if (r != null && r.lives >= LifeManager.MAX_LIVES) return;
        d.owedLife = null;
        if (r == null) {
            ExchangeLife.LOGGER.warn("[Exchange] Dropped the listed life of unknown player {}", id);
            return;
        }
        r.giftsFrom.add("The Exchange (your unsold life)"); // told, and revived if needed, by LifeManager.onJoin
        LifeManager.setLives(id, r.lives + 1); // one save for both sides, so a crash can't lose or duplicate the life
        ExchangeLife.LOGGER.info("[Exchange] Returned an unsold life to {}", r.name);
    }

    /** Puts up a new life if one is due. Real time, because an empty server doesn't tick. */
    public static void check(long now) {
        LifeStore.Data d = LifeManager.store.data;
        if (d.lastListed < lastDrop(now)) {
            if (!pool.isEmpty()) {
                d.listing = roll(pool, d.lastItem);
                d.lastItem = d.listing.itemId;
                d.lastListed = now;
                d.announced = false;
                LifeManager.store.save();
                ExchangeLife.LOGGER.info("[Exchange] New life for {} x{}", d.listing.itemId, d.listing.amount);
            } else if (d.listing != null) {
                d.listing = null;
                LifeManager.store.save();
            }
        }
        // A life put up while nobody was online is announced to the first player who joins.
        if (d.listing == null || d.announced || LifeManager.server.getPlayerList().getPlayers().isEmpty()) return;
        d.announced = true;
        LifeManager.store.save();
        Item item = ItemLookup.find(d.listing.itemId);
        if (item == null) return;
        LifeManager.server.getPlayerList().broadcastSystemMessage(
                Component.literal("\u2726 A new life is up on the Exchange for ").append(ItemLookup.priceText(item, d.listing.amount))
                        .append("! Buy it with /market. \u2726").withStyle(ChatFormatting.GOLD), false);
    }

    /** The latest DROP_TIME that is not after now. Built from the local date, so daylight saving changes don't shift it. */
    public static long lastDrop(long now) {
        ZonedDateTime t = Instant.ofEpochMilli(now).atZone(ZONE);
        ZonedDateTime drop = t.toLocalDate().atTime(DROP_TIME).atZone(ZONE);
        if (drop.isAfter(t)) drop = t.toLocalDate().minusDays(1).atTime(DROP_TIME).atZone(ZONE);
        return drop.toInstant().toEpochMilli();
    }

    /** A random row, then a random amount in its range. The last item only repeats if it is the only one. */
    public static LifeStore.Listing roll(Map<String, Range> pool, String lastItem) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<String> ids = new ArrayList<>(pool.keySet());
        if (ids.size() > 1) ids.remove(lastItem);
        LifeStore.Listing l = new LifeStore.Listing();
        l.itemId = ids.get(random.nextInt(ids.size()));
        Range range = pool.get(l.itemId);
        l.amount = random.nextInt(range.min(), range.max() + 1);
        l.seller = SELLER;
        return l;
    }

    // ---------- config ----------
    private static void loadPool() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("exchangelife-shop.json");
        String json = DEFAULT_POOL;
        try {
            if (Files.exists(file)) {
                json = Files.readString(file);
            } else {
                ExchangeLife.LOGGER.warn("[Exchange] No {}; creating it with the default prices", file);
                Files.writeString(file, DEFAULT_POOL);
            }
        } catch (IOException e) {
            ExchangeLife.LOGGER.warn("[Exchange] Cannot read or create {}; using the default prices", file, e);
        }
        pool = parse(json);
    }

    public static Map<String, Range> parse(String json) {
        JsonObject defaults = JsonParser.parseString(DEFAULT_POOL).getAsJsonObject();
        JsonObject rows;
        try {
            rows = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            ExchangeLife.LOGGER.warn("[Exchange] The shop config is not valid JSON; using the default prices: {}", e.getMessage());
            rows = defaults;
        }
        Map<String, Range> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> row : rows.entrySet()) {
            Item item = ItemLookup.find(row.getKey());
            if (item == null || item == Items.AIR) {
                ExchangeLife.LOGGER.warn("[Exchange] Skipped unknown item '{}' in the shop config", row.getKey());
                continue;
            }
            String id = ItemLookup.idOf(item);
            Range range = range(row.getValue(), item);
            if (range == null) {
                range = range(defaults.get(id), item);
                ExchangeLife.LOGGER.warn("[Exchange] Bad amount {} for {} in the shop config; {}", row.getValue(), id,
                        range == null ? "skipped, it has no default" : "using the default " + range.min() + "-" + range.max());
                if (range == null) continue;
            }
            result.put(id, range);
        }
        if (result.isEmpty()) ExchangeLife.LOGGER.warn("[Exchange] The shop config has no usable items; no lives will be sold");
        return result;
    }

    /** "min-max", or null if it isn't that, or is more than an inventory holds. */
    private static Range range(JsonElement value, Item item) {
        if (value == null || !value.isJsonPrimitive()) return null;
        Matcher m = RANGE.matcher(value.getAsString());
        if (!m.matches()) return null;
        Range r = new Range(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        return r.min() >= 1 && r.min() <= r.max() && r.max() <= item.getDefaultMaxStackSize() * 36 ? r : null;
    }
}
