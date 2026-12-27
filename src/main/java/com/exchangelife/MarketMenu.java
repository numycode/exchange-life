package com.exchangelife;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/** Server-side chest GUI (vanilla 3-row chest menu). Clients need no mod. */
public final class MarketMenu extends ChestMenu {
    private static final int PRICE_SLOT = 11;
    private static final int BUY_SLOT = 13;
    private static final int INFO_SLOT = 15;

    private final LifeStore.Listing shown;

    private MarketMenu(int id, Inventory inv, Container c, LifeStore.Listing shown) {
        super(MenuType.GENERIC_9x3, id, inv, c, 3);
        this.shown = shown;
    }

    public static void open(ServerPlayer p) {
        SimpleContainer c = build(p);
        LifeStore.Listing shown = LifeManager.store.data.listing;
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new MarketMenu(id, inv, c, shown),
                Component.literal("The Exchange").withStyle(ChatFormatting.GOLD)));
    }

    private static Component styled(String s, ChatFormatting f) {
        return Component.literal(s).withStyle(st -> st.withItalic(false).withColor(f));
    }

    private static ItemStack icon(Item item, int count, Component name, List<Component> lore) {
        ItemStack st = new ItemStack(item, count);
        st.set(DataComponents.CUSTOM_NAME, name);
        if (!lore.isEmpty()) st.set(DataComponents.LORE, new ItemLore(lore));
        return st;
    }

    private static SimpleContainer build(ServerPlayer p) {
        SimpleContainer c = new SimpleContainer(27);
        for (int i = 0; i < 27; i++) {
            c.setItem(i, icon(Items.STAINED_GLASS_PANE.gray(), 1, Component.literal(" "), List.of()));
        }
        LifeStore.Listing l = LifeManager.store.data.listing;
        LifeStore.PlayerRec r = LifeManager.ensure(p);
        Item item = l == null ? null : ItemLookup.find(l.itemId);

        if (l == null || item == null) {
            c.setItem(BUY_SLOT, icon(Items.BARRIER, 1, styled("No life listed", ChatFormatting.RED),
                    List.of(styled("The Exchange has nothing right now.", ChatFormatting.GRAY))));
        } else {
            int have = Market.countPlain(p.getInventory(), item);
            c.setItem(PRICE_SLOT, icon(item, Math.min(l.amount, item.getDefaultMaxStackSize()),
                    styled("Price: " + l.amount + "x " + new ItemStack(item).getHoverName().getString(), ChatFormatting.AQUA),
                    List.of(styled("Paid from your inventory. Damaged or enchanted items don't count.", ChatFormatting.GRAY),
                            have >= l.amount ? styled("You have " + have + ". You can afford it.", ChatFormatting.GREEN)
                                    : styled("You have " + have + ". You need " + (l.amount - have) + " more.", ChatFormatting.RED))));
            c.setItem(BUY_SLOT, icon(Items.TOTEM_OF_UNDYING, 1, styled("+1 Life", ChatFormatting.GOLD),
                    List.of(styled("Click to buy (+1 life).", ChatFormatting.GREEN))));
        }
        c.setItem(INFO_SLOT, icon(Items.PAPER, 1, styled("Your lives: " + r.lives + "/" + LifeManager.MAX_LIVES, ChatFormatting.WHITE),
                List.of()));
        return c;
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput type, Player player) {
        // shown == null: the slot holds the "No life listed" barrier, so there is nothing to buy.
        if (slotId == BUY_SLOT && shown != null && type == ContainerInput.PICKUP && player instanceof ServerPlayer sp) {
            sp.closeContainer();
            // Every new listing is a new object, so identity means "still the price this GUI showed".
            if (LifeManager.store.data.listing != shown) {
                sp.sendSystemMessage(LifeManager.err("The listing changed. Open /market again to see the current price."));
                return;
            }
            Market.buy(sp);
            return;
        }
        // Cancel every other interaction, then resync the client.
        this.sendAllDataToRemote();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }
}
