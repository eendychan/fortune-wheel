package dev.endychan.fortunewheel;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * Команды только из консоли сервера:
 * /fortune roll, /fortune status, /fortune force НАЗВАНИЕ (например /fortune force GRASS)
 */
final class FortuneCommands {
    private FortuneCommands() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, FortuneManager manager) {
        dispatcher.register(Commands.literal("fortune")
                .requires(source -> source.getEntity() == null)
                .then(Commands.literal("roll").executes(ctx -> {
                    manager.forceRoll(null);
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    String text = manager.statusText();
                    ctx.getSource().sendSuccess(() -> Component.literal(text), false);
                    return 1;
                }))
                .then(Commands.literal("force")
                        .then(Commands.argument("mod", StringArgumentType.word()).executes(ctx -> {
                            String name = StringArgumentType.getString(ctx, "mod");
                            boolean ok = manager.forceRoll(name);
                            String text = ok ? "Готово." : "Не знаю такую. Доступны: " + FortuneManager.modNames();
                            ctx.getSource().sendSuccess(() -> Component.literal(text), false);
                            return ok ? 1 : 0;
                        }))));
    }
}
