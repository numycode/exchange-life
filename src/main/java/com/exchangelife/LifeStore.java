package com.exchangelife;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** JSON persistence stored at <world>/exchangelife.json. Survives restarts. */
public final class LifeStore {
    public static final class PlayerRec {
        public String name = "";
        public int lives;
        public long lastGift;                             // epoch ms of their last /givelife; 0 = never
        public List<String> giftsFrom = new ArrayList<>(); // givers to name when this player next joins
    }
    public static final class Listing { public String itemId; public int amount; public String seller; } // seller: Shop.SELLER, or a player in saves from before 1.2.0
    public static final class Claim { public String itemId; public int count; }
    public static final class Data {
        public Map<String, PlayerRec> players = new LinkedHashMap<>();
        public Listing listing = null;
        public long lastListed;                          // epoch ms when the shop last put up a life; 0 = never
        public String lastItem;                          // its price item, not used twice in a row
        public boolean announced;                        // chat was told about the current listing
        public String owedLife;                          // uuid of a pre-1.2.0 seller whose life waits because they're at the cap
        public Map<String, List<Claim>> claims = new LinkedHashMap<>();
        public boolean session = false;
        public boolean paused = false;
        public long ticksLeft = -1;                      // session timer; -1 = no time limit
        public boolean revealed = false;                 // Bogeymen already picked this session
        public List<String> bogeymen = new ArrayList<>(); // uuids of this session's Bogeymen not yet cured
        public int bogeymanCount = 1;                    // how many to pick each session (op setting)
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public Data data = new Data();
    private Path file;

    public static LifeStore load(MinecraftServer server) {
        LifeStore s = new LifeStore();
        s.file = server.getWorldPath(LevelResource.ROOT).resolve("exchangelife.json");
        if (Files.exists(s.file)) {
            try (Reader r = Files.newBufferedReader(s.file, StandardCharsets.UTF_8)) {
                Data d = GSON.fromJson(r, Data.class);
                if (d != null) {
                    s.data = d;
                    if (d.players == null) d.players = new LinkedHashMap<>();
                    if (d.claims == null) d.claims = new LinkedHashMap<>();
                    if (d.bogeymen == null) d.bogeymen = new ArrayList<>();
                }
            } catch (Exception e) {
                // Continuing with empty data would overwrite the real file on the next save.
                throw new RuntimeException("[ExchangeLife] Cannot read " + s.file + "; fix or remove it", e);
            }
        }
        return s;
    }

    public synchronized void save() {
        try {
            Path tmp = file.resolveSibling("exchangelife.json.tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(data, w);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[ExchangeLife] Failed to save data file: " + e);
        }
    }

    public Map.Entry<String, PlayerRec> findByName(String name) {
        for (Map.Entry<String, PlayerRec> e : data.players.entrySet()) {
            if (e.getValue().name.equalsIgnoreCase(name)) return e;
        }
        return null;
    }
}
