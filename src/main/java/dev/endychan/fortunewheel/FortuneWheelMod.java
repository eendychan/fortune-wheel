package dev.endychan.fortunewheel;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.world.InteractionResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FortuneWheelMod implements ModInitializer {
    public static final String MOD_ID = "fortunewheel";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        FortuneConfig config = FortuneConfig.load();
        FortuneManager manager = new FortuneManager(config);

        ServerLifecycleEvents.SERVER_STARTED.register(manager::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> manager.onServerStopping());
        ServerTickEvents.END_SERVER_TICK.register(manager::onTick);

        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            manager.onUseBlock(player, hand, hitResult.getBlockPos());
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            manager.onUseItem(player, hand);
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            manager.onUseEntity(player, hand, entity);
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            manager.onAttackEntity(player, hand, entity);
            return InteractionResult.PASS;
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            manager.onBlockBreak(player, state);
            return true;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                FortuneCommands.register(dispatcher, manager));

        LOGGER.info("Fortune Wheel загружен (серверный мод).");
    }
}
