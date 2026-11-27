package ru.endychan.wheel;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

import java.util.*;

public final class WheelOfMisfortune implements ModInitializer {
    public static final String MOD_ID = "wheel_of_misfortune";

    private static final long ROUND_TICKS = 20L * 60L * 20L;
    private static final long WARNING_TICKS = 3L * 60L * 20L;
    private static final long IDLE_LIMIT = 30L * 20L;

    private final Random random = new Random();
    private final Map<UUID, PlayerState> playerStates = new HashMap<>();

    private Hazard activeHazard;
    private long roundTicksLeft = ROUND_TICKS;
    private long tickCounter = 0;
    private boolean warningSent = false;

    @Override
    public void onInitialize() {
        UseBlockCallback.EVENT.register(this::onUseBlock);
        UseItemCallback.EVENT.register(this::onUseItem);
        UseEntityCallback.EVENT.register(this::onUseEntity);
        AttackEntityCallback.EVENT.register(this::onAttackEntity);
        ServerTickEvents.END_SERVER_TICK.register(this::onServerTick);
    }

    private InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator()) {
            return InteractionResult.PASS;
        }

        ItemStack stack = player.getItemInHand(hand);
        // A block hazard is triggered by attempting to place/use that block, not by merely carrying it.
        if (activeHazard != null && activeHazard.kind == HazardKind.BLOCK_OR_ITEM
                && activeHazard.matchesItem(stack) && stack.getItem() instanceof BlockItem) {
            trigger(serverPlayer, "попытался использовать опасный блок");
        }

        // Interacting with the selected block itself is also dangerous.
        if (activeHazard != null && activeHazard.kind == HazardKind.BLOCK_OR_ITEM
                && activeHazard.matchesBlock(level, hit.getBlockPos())) {
            trigger(serverPlayer, "взаимодействовал с опасным блоком");
        }
        return InteractionResult.PASS;
    }

    private InteractionResult onUseItem(Player player, Level level, InteractionHand hand) {
        if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (activeHazard != null && activeHazard.kind == HazardKind.BLOCK_OR_ITEM
                && activeHazard.matchesItem(stack) && !(stack.getItem() instanceof BlockItem)) {
            trigger(serverPlayer, "использовал опасный предмет");
        }
        return InteractionResult.PASS;
    }

    private InteractionResult onUseEntity(Player player, Level level, InteractionHand hand,
                                           net.minecraft.world.entity.Entity entity) {
        if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (activeHazard != null && activeHazard.kind == HazardKind.BLOCK_OR_ITEM
                && activeHazard.matchesItem(stack)) {
            trigger(serverPlayer, "использовал опасный предмет на сущности");
        }
        return InteractionResult.PASS;
    }

    private InteractionResult onAttackEntity(Player player, Level level, InteractionHand hand,
                                               net.minecraft.world.entity.Entity target) {
        if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        if (activeHazard != null && activeHazard.kind == HazardKind.ATTACK) {
            trigger(serverPlayer, "ударил сущность");
        }
        return InteractionResult.PASS;
    }

    private void onServerTick(MinecraftServer server) {
        tickCounter++;

        if (activeHazard == null) {
            startRound(server);
        }

        roundTicksLeft--;
        if (!warningSent && roundTicksLeft <= WARNING_TICKS) {
            warningSent = true;
            broadcast(server, "До следующей модификации: 3 минуты", 0x45C7F0);
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) continue;
            PlayerState state = playerStates.computeIfAbsent(player.getUUID(), ignored -> new PlayerState());
            updatePlayer(server, player, state);
        }

        if (roundTicksLeft <= 0) {
            startRound(server);
        }
    }

    private void updatePlayer(MinecraftServer server, ServerPlayer player, PlayerState state) {
        BlockPos current = player.blockPosition();
        boolean moved = state.lastPos == null || !state.lastPos.equals(current);

        if (activeHazard != null && activeHazard.kind == HazardKind.JUMP
                && state.wasOnGround && !player.onGround() && player.getDeltaMovement().y > 0.0) {
            trigger(player, "прыгнул");
        }

        if (activeHazard != null && activeHazard.kind == HazardKind.SHIFT
                && player.isShiftKeyDown() && !state.wasSneaking) {
            trigger(player, "нажал Shift");
        }

        if (activeHazard != null && activeHazard.kind == HazardKind.STILL) {
            if (moved) state.stillTicks = 0;
            else state.stillTicks++;
            int secondsLeft = Math.max(0, (int) ((IDLE_LIMIT - state.stillTicks) / 20));
            player.displayClientMessage(Component.literal("§cНе двигайтесь: " + secondsLeft + " сек."), true);
            if (state.stillTicks >= IDLE_LIMIT) {
                trigger(player, "стоял на месте 30 секунд");
                state.stillTicks = 0;
            }
        } else {
            state.stillTicks = 0;
        }

        if (activeHazard != null && activeHazard.kind == HazardKind.REVISIT && moved) {
            String coordinate = player.serverLevel().dimension().location() + ":"
                    + current.getX() + "," + current.getY() + "," + current.getZ();
            if (!state.visited.add(coordinate)) {
                trigger(player, "повторно наступил на координату");
            }
        }

        if (activeHazard != null && activeHazard.kind == HazardKind.PICKUP) {
            int[] now = inventoryCounts(player);
            if (state.previousCounts != null) {
                for (int i = 0; i < now.length; i++) {
                    if (now[i] > state.previousCounts[i]) {
                        trigger(player, "получил предмет");
                        break;
                    }
                }
            }
            state.previousCounts = now;
        } else {
            state.previousCounts = inventoryCounts(player);
        }

        state.lastPos = current.immutable();
        state.wasOnGround = player.onGround();
        state.wasSneaking = player.isShiftKeyDown();
    }

    private int[] inventoryCounts(ServerPlayer player) {
        int size = BuiltInRegistries.ITEM.size();
        int[] counts = new int[size];
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) {
                int id = BuiltInRegistries.ITEM.getId(stack.getItem());
                if (id >= 0 && id < counts.length) counts[id] += stack.getCount();
            }
        }
        return counts;
    }

    private void startRound(MinecraftServer server) {
        activeHazard = chooseHazard();
        warningSent = false;
        roundTicksLeft = ROUND_TICKS;
        playerStates.clear();

        Set<UUID> eligible = new LinkedHashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isSpectator()) eligible.add(player.getUUID());
        }

        List<UUID> affected = new ArrayList<>();
        boolean global = random.nextDouble() < 0.48 || eligible.size() <= 1;
        if (global) {
            affected.addAll(eligible);
        } else {
            List<UUID> shuffled = new ArrayList<>(eligible);
            Collections.shuffle(shuffled, random);
            int count = Math.min(shuffled.size(), 1 + random.nextInt(Math.min(3, shuffled.size())));
            affected.addAll(shuffled.subList(0, count));
        }

        boolean everyoneDies = random.nextDouble() < 0.12;
        activeHazard.affected = new HashSet<>(affected);
        activeHazard.globalDeath = everyoneDies;

        broadcast(server, "Модификация: " + activeHazard.displayName + " убивает Вас!", 0x42C96B);
        broadcast(server, affectedLine(server, affected, global, everyoneDies), 0xF05252);
        broadcast(server, "Следующая модификация через 20 минут...", 0x45C7F0);
    }

    private String affectedLine(MinecraftServer server, List<UUID> affected, boolean global, boolean everyoneDies) {
        if (everyoneDies) return "Действует на: " + names(server, affected) + " — но из-за него умирают все!";
        if (global) return "Действует на: Всех!";
        return "Действует на: " + names(server, affected);
    }

    private String names(MinecraftServer server, List<UUID> ids) {
        List<String> names = new ArrayList<>();
        for (UUID id : ids) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) names.add(p.getGameProfile().getName());
        }
        if (names.isEmpty()) return "никого";
        if (names.size() == 1) return names.getFirst();
        if (names.size() == 2) return names.get(0) + " и " + names.get(1);
        return String.join(", ", names.subList(0, names.size() - 1)) + " и " + names.getLast();
    }

    private Hazard chooseHazard() {
        List<Hazard> objectPool = new ArrayList<>();
        List<Hazard> actionPool = new ArrayList<>();

        // Dynamically include registered blocks and items, including content from other mods.
        for (var block : BuiltInRegistries.BLOCK) {
            String id = BuiltInRegistries.BLOCK.getKey(block).toString();
            if (id.endsWith(":air") || id.endsWith(":cave_air") || id.endsWith(":void_air")) continue;
            objectPool.add(new Hazard(HazardKind.BLOCK_OR_ITEM, id, pretty(id), rarityWeight(id, true), true));
        }
        for (Item item : BuiltInRegistries.ITEM) {
            String id = BuiltInRegistries.ITEM.getKey(item).toString();
            if (id.endsWith(":air")) continue;
            objectPool.add(new Hazard(HazardKind.BLOCK_OR_ITEM, id, pretty(id), rarityWeight(id, false), false));
        }

        // Actions are selected as a category, so thousands of registry entries do not drown them out.
        actionPool.add(new Hazard(HazardKind.ATTACK, "action:attack", "Удар по кому-либо", 75, false));
        actionPool.add(new Hazard(HazardKind.PICKUP, "action:pickup", "Подбор любого предмета", 85, false));
        actionPool.add(new Hazard(HazardKind.JUMP, "action:jump", "Прыжок", 70, false));
        actionPool.add(new Hazard(HazardKind.STILL, "action:still", "Неподвижность 30 секунд", 65, false));
        actionPool.add(new Hazard(HazardKind.SHIFT, "action:shift", "Использование Shift", 55, false));
        actionPool.add(new Hazard(HazardKind.REVISIT, "action:revisit", "Повторное наступление на координату", 60, false));

        return weightedPick(random.nextDouble() < 0.18 ? actionPool : objectPool);
    }

    private Hazard weightedPick(List<Hazard> pool) {
        long total = pool.stream().mapToLong(h -> h.weight).sum();
        long pick = (long) (random.nextDouble() * total);
        for (Hazard hazard : pool) {
            pick -= hazard.weight;
            if (pick < 0) return hazard;
        }
        return pool.getLast();
    }

    private int rarityWeight(String id, boolean block) {
        String path = id.substring(id.indexOf(':') + 1).toLowerCase(Locale.ROOT);
        Set<String> veryCommon = Set.of("stone", "dirt", "grass_block", "cobblestone", "deepslate",
                "oak_leaves", "spruce_leaves", "birch_leaves", "sand", "gravel", "water", "lava",
                "oak_log", "oak_planks", "short_grass", "tall_grass", "bedrock", "air");
        Set<String> commonItems = Set.of("wheat_seeds", "beetroot_seeds", "melon_seeds", "pumpkin_seeds",
                "bread", "apple", "carrot", "potato", "torch", "stick", "wheat", "coal");
        if (veryCommon.contains(path)) return block ? 2 : 5;
        if (commonItems.contains(path)) return 4;
        if (path.contains("spawn_egg") || path.contains("command") || path.contains("barrier")
                || path.contains("structure_block") || path.contains("debug")) return 1;
        if (path.contains("ore") || path.contains("obsidian") || path.contains("netherrack")
                || path.contains("ice") || path.contains("wool") || path.contains("terracotta")
                || path.contains("copper") || path.contains("amethyst")) return 12;
        return block ? 16 : 13;
    }

    private String pretty(String id) {
        String path = id.substring(id.indexOf(':') + 1).replace('_', ' ');
        return path.substring(0, 1).toUpperCase(Locale.ROOT) + path.substring(1);
    }

    private void trigger(ServerPlayer player, String reason) {
        if (activeHazard == null) return;
        boolean selected = activeHazard.affected.contains(player.getUUID());
        if (!selected) return;

        MinecraftServer server = player.getServer();
        if (server == null) return;

        if (activeHazard.globalDeath) {
            for (ServerPlayer target : server.getPlayerList().getPlayers()) {
                if (!target.isSpectator()) target.kill();
            }
            broadcast(server, "Модификация сработала: " + reason + ". Погибли все!", 0xF05252);
        } else {
            player.kill();
            player.sendSystemMessage(Component.literal("Колесо фортуны выбрало Вас: " + reason + ".")
                    .withStyle(Style.EMPTY.withColor(0xF05252)));
        }
    }

    private void broadcast(MinecraftServer server, String message, int color) {
        MutableComponent component = Component.literal(message).withStyle(Style.EMPTY.withColor(color));
        server.getPlayerList().broadcastSystemMessage(component, false);
    }

    private enum HazardKind { BLOCK_OR_ITEM, ATTACK, PICKUP, JUMP, STILL, SHIFT, REVISIT }

    private static final class Hazard {
        final HazardKind kind;
        final String id;
        final String displayName;
        final int weight;
        final boolean block;
        Set<UUID> affected = new HashSet<>();
        boolean globalDeath;

        Hazard(HazardKind kind, String id, String displayName, int weight, boolean block) {
            this.kind = kind;
            this.id = id;
            this.displayName = displayName;
            this.weight = weight;
            this.block = block;
        }

        boolean matchesItem(ItemStack stack) {
            return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id);
        }

        boolean matchesBlock(Level level, BlockPos pos) {
            return block && BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString().equals(id);
        }
    }

    private static final class PlayerState {
        BlockPos lastPos;
        boolean wasOnGround;
        boolean wasSneaking;
        long stillTicks;
        int[] previousCounts;
        final Set<String> visited = new HashSet<>();
    }
}
