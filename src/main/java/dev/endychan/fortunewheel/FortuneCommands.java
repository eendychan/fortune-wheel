package dev.endychan.fortunewheel;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** Команды только из консоли сервера: /fortune roll, /fortune status */
final class FortuneCommands {
    private FortuneCommands() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, FortuneManager manager) {
        dispatcher.register(Commands.literal("fortune")
                .requires(source -> source.getEntity() == null)
                .then(Commands.literal("roll").executes(ctx -> {
                    manager.forceRoll();
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    String text = manager.statusText();
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(text), false);
                    return 1;
                })));
    }
}
