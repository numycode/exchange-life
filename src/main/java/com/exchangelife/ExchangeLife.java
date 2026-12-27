package com.exchangelife;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;

public class ExchangeLife implements ModInitializer {
    public static final String MOD_ID = "exchangelife";
    public static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            LifeManager.server = server;
            LifeManager.store = LifeStore.load(server);
            LifeManager.setupTeams();
            Shop.start();
            for (ServerPlayer p : server.getPlayerList().getPlayers()) LifeManager.onJoin(p);
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (LifeManager.store != null) LifeManager.store.save();
        });

        // Not ServerPlayConnectionEvents.JOIN: that fires before the player is in the world, and a revive that
        // changes dimension there leaves them in both.
        ServerPlayerEvents.JOIN.register(player -> {
            if (LifeManager.store == null) return;
            LifeManager.onJoin(player);
            Shop.check(System.currentTimeMillis()); // a paused server may have slept past the drop
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (LifeManager.store != null && entity instanceof ServerPlayer p) {
                Session.onKill(p, source.getEntity() instanceof ServerPlayer killer ? killer : null);
                LifeManager.onDeath(p);
            }
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (LifeManager.store != null) LifeManager.onRespawn(newPlayer);
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            LifeManager.tick();
            if (LifeManager.store == null) return;
            Session.tick();
            if (server.getTickCount() % 20 == 0) Shop.check(System.currentTimeMillis());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, environment) ->
                ModCommands.register(dispatcher));
    }
}
