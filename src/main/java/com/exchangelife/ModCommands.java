package com.exchangelife;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.function.IntBinaryOperator;

// 26.4: the command tree is serialized, so Brigadier argument types and lambdas in
// .requires/.suggests crash at world load. Only vanilla wrappers are used here.
public final class ModCommands {

    public static void register(CommandDispatcher<CommandSourceStack> d) {

        d.register(Commands.literal("lives").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            p.sendSystemMessage(LifeManager.info("You have ").copy()
                    .append(LifeManager.livesText(LifeManager.ensure(p).lives))
                    .append(LifeManager.info(" (max " + LifeManager.MAX_LIVES + ").")));
            return 1;
        }));

        d.register(Commands.literal("market").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            LifeStore.PlayerRec r = LifeManager.ensure(p);
            if (r.lives <= 0) {
                p.sendSystemMessage(LifeManager.err("Eliminated players cannot use the market."));
                return 0;
            }
            if (r.lives >= LifeManager.MAX_LIVES) {
                p.sendSystemMessage(LifeManager.err("You already have " + LifeManager.MAX_LIVES + " lives, the maximum."));
                return 0;
            }
            MarketMenu.open(p);
            return 1;
        }));

        d.register(Commands.literal(Transfer.COMMAND).then(playerArgument().executes(c ->
                Transfer.give(c.getSource().getPlayerOrException(), StringArgument.getString(c, "player")))));

        d.register(Commands.literal("claim").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            int left = Market.deliverClaims(p);
            p.sendSystemMessage(left > 0
                    ? LifeManager.info("Some items still do not fit: " + left + " items waiting. Free space and retry.")
                    : LifeManager.ok("Nothing left to claim."));
            return 1;
        }));

        d.register(Commands.literal("session").executes(c -> {
            c.getSource().sendSystemMessage(Session.status());
            return 1;
        }));

        d.register(Commands.literal("bogeyman").then(Commands.literal("fail").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            p.sendSystemMessage(Session.selfFail(p));
            return 1;
        })));

        d.register(Commands.literal("exchangelife")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(livesCommand("setlives", (lives, amount) -> amount))
                .then(livesCommand("addlives", (lives, amount) -> lives + amount))
                .then(livesCommand("removelives", (lives, amount) -> lives - amount))
                .then(Commands.literal("lives").executes(c -> {
                    MutableComponent list = LifeManager.info("Lives of every player:").copy();
                    LifeManager.store.data.players.values().stream()
                            .sorted((a, b) -> b.lives != a.lives ? b.lives - a.lives : a.name.compareToIgnoreCase(b.name))
                            .forEach(r -> list.append("\n" + r.name + ": ").append(LifeManager.livesText(r.lives)));
                    c.getSource().sendSuccess(() -> list, false);
                    return 1;
                }))
                .then(Commands.literal("randomizelives").executes(c -> {
                    int n = LifeManager.randomizeAll();
                    c.getSource().sendSuccess(() -> LifeManager.ok("Rolled 2-6 lives for " + n + " players."), true);
                    return 1;
                }))
                .then(Commands.literal("bogeymen")
                        .then(Commands.argument("count", IntegerArgument.integer(1))
                                .executes(c -> {
                                    int n = IntegerArgument.getInteger(c, "count");
                                    LifeManager.store.data.bogeymanCount = n;
                                    LifeManager.store.save();
                                    c.getSource().sendSuccess(() -> LifeManager.ok("From the next session on, up to " + n
                                            + (n == 1 ? " Bogeyman is" : " Bogeymen are") + " picked."), true);
                                    return 1;
                                })))
                .then(Commands.literal("session")
                        .then(Commands.literal("start")
                                .executes(c -> reply(c, Session.start(0)))
                                .then(Commands.argument("minutes", IntegerArgument.integer(1))
                                        .executes(c -> reply(c, Session.start(IntegerArgument.getInteger(c, "minutes"))))))
                        .then(Commands.literal("pause").executes(c -> reply(c, Session.togglePause())))
                        .then(Commands.literal("end").executes(c -> reply(c, Session.end()))))
                .then(Commands.literal("clearmarket").executes(c -> reply(c, Market.adminClear()))));
    }

    private static int reply(CommandContext<CommandSourceStack> c, Component msg) {
        c.getSource().sendSuccess(() -> msg, true);
        return 1;
    }

    /** A known player's name, online or offline. */
    private static RequiredArgumentBuilder<CommandSourceStack, String> playerArgument() {
        return Commands.argument("player", StringArgument.word())
                .suggests(SuggestionProviders.serverOnly((server, ctx, b) -> SuggestionContext.suggest(
                        LifeManager.store.data.players.values().stream().map(r -> r.name), b)));
    }

    /** /exchangelife <name> <player> <amount>: new lives = change(current, amount), clamped to 0..MAX_LIVES. */
    private static LiteralArgumentBuilder<CommandSourceStack> livesCommand(String name, IntBinaryOperator change) {
        return Commands.literal(name)
                .then(playerArgument()
                        .then(Commands.argument("amount", IntegerArgument.integer())
                                .executes(c -> {
                                    String player = StringArgument.getString(c, "player");
                                    Map.Entry<String, LifeStore.PlayerRec> e = LifeManager.store.findByName(player);
                                    if (e == null) {
                                        c.getSource().sendFailure(Component.literal("Unknown player: " + player));
                                        return 0;
                                    }
                                    int amt = Math.max(0, Math.min(LifeManager.MAX_LIVES,
                                            change.applyAsInt(e.getValue().lives, IntegerArgument.getInteger(c, "amount"))));
                                    LifeManager.adminSet(e.getKey(), amt);
                                    c.getSource().sendSuccess(() ->
                                            Component.literal("Set " + e.getValue().name + " to " + amt + " lives."), true);
                                    return 1;
                                })));
    }
}
