package dev.endychan.fortunewheel;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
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
            manager.onUseBlock(player, hand, hitResult.getBlockPos(), hitResult.getDirection());
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            manager.onAttackEntity(player);
            return InteractionResult.PASS;
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            manager.onBlockBreak(player, state);
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            manager.onDamage(entity, source);
            return true;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                FortuneCommands.register(dispatcher, manager));

        LOGGER.info("Fortune Wheel загружен (серверный мод).");
    }
}
