package com.exchangelife;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Buying the life that Shop put up. Buyers stay anonymous in chat. */
public final class Market {

    /** Admin: remove today's life. The next one comes with the next drop. */
    public static Component adminClear() {
        LifeStore s = LifeManager.store;
        if (s.data.listing == null) return LifeManager.info("The market is already empty.");
        s.data.listing = null;
        s.save();
        return LifeManager.ok("Listing cleared. The next life goes up at " + Shop.DROP_TIME + " " + Shop.ZONE + ".");
    }

    public static void buy(ServerPlayer buyer) {
        LifeStore s = LifeManager.store;
        LifeStore.Listing l = s.data.listing;
        if (l == null) {
            buyer.sendSystemMessage(LifeManager.err("That life is no longer available."));
            return;
        }
        LifeStore.PlayerRec br = LifeManager.ensure(buyer);
        if (br.lives <= 0) {
            buyer.sendSystemMessage(LifeManager.err("Eliminated players cannot buy lives."));
            return;
        }
        if (br.lives >= LifeManager.MAX_LIVES) {
            buyer.sendSystemMessage(LifeManager.err("You already have the maximum of " + LifeManager.MAX_LIVES + " lives."));
            return;
        }
        Item item = ItemLookup.find(l.itemId);
        if (item == null) {
            buyer.sendSystemMessage(LifeManager.err("The listed payment item no longer exists. Ask an admin to /exchangelife clearmarket."));
            return;
        }
        Inventory inv = buyer.getInventory();
        int have = countPlain(inv, item);
        if (have < l.amount) {
            buyer.sendSystemMessage(LifeManager.err("You need ").copy()
                    .append(ItemLookup.priceText(item, l.amount))
                    .append(Component.literal(" in your inventory (you have " + have + " undamaged, unenchanted).").withStyle(ChatFormatting.RED)));
            return;
        }
        int remaining = l.amount;
        for (int i = 0; i < 36 && remaining > 0; i++) {
            ItemStack st = inv.getItem(i);
            if (isPlain(st, item)) {
                int take = Math.min(remaining, st.getCount());
                st.shrink(take);
                remaining -= take;
            }
        }
        inv.setChanged();
        buyer.containerMenu.broadcastChanges();

        s.data.listing = null;
        LifeManager.setLives(LifeManager.uuid(buyer), br.lives + 1);

        // Console only: chat stays anonymous.
        ExchangeLife.LOGGER.info("[Exchange] {} bought a life for {} x{}", br.name, l.itemId, l.amount);
        LifeManager.server.getPlayerList().broadcastSystemMessage(
                Component.literal("\u2726 Someone bought a life on the Exchange! \u2726")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
        // Lives are already saved; save inventories too so a crash can't roll back only one side.
        LifeManager.server.getPlayerList().saveAll();
        buyer.sendSystemMessage(LifeManager.ok("Purchase complete. Lives: " + br.lives + "/" + LifeManager.MAX_LIVES));
        LifeManager.showTitle(buyer, Component.literal("+1 Life").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                Component.literal("You now have ").withStyle(ChatFormatting.GRAY).append(LifeManager.livesText(br.lives)),
                SoundEvents.TOTEM_USE);
    }

    /** How many plain stacks of this item the main inventory holds (what a purchase can take). */
    static int countPlain(Inventory inv, Item item) {
        int have = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (isPlain(st, item)) have += st.getCount();
        }
        return have;
    }

    /** Payment must be unmodified (no damage, enchantments, names). */
    static boolean isPlain(ItemStack st, Item item) {
        return st.is(item) && st.getComponentsPatch().isEmpty();
    }

    // ---------- claim stash: payment still owed to sellers from before 1.2.0 ----------
    /** Moves as many stashed items as fit into the inventory. Returns number of items still stashed. */
    public static int deliverClaims(ServerPlayer p) {
        List<LifeStore.Claim> list = LifeManager.store.data.claims.get(LifeManager.uuid(p));
        if (list == null || list.isEmpty()) return 0;
        for (LifeStore.Claim c : list) {
            Item item = ItemLookup.find(c.itemId);
            if (item == null) { c.count = 0; continue; }
            while (c.count > 0) {
                int n = Math.min(c.count, item.getDefaultMaxStackSize());
                ItemStack st = new ItemStack(item, n);
                p.getInventory().add(st);
                int given = n - st.getCount();
                c.count -= given;
                if (st.getCount() > 0) break; // inventory full
            }
        }
        list.removeIf(c -> c.count <= 0);
        int left = 0;
        for (LifeStore.Claim c : list) left += c.count;
        if (list.isEmpty()) LifeManager.store.data.claims.remove(LifeManager.uuid(p));
        LifeManager.store.save();
        return left;
    }
}
