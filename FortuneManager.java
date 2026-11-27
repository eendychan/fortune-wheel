package dev.endychan.fortunewheel;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Вся логика: таймер, розыгрыш модификации, проверка нарушений. */
public final class FortuneManager {

    enum Kind { BLOCK, ITEM, MOVEMENT }

    enum Scope { ALL, SOME, CHAIN }

    enum Movement { HIT, PICKUP, JUMP, STILL, SNEAK, REVISIT }

    record Rule(long serial, Kind kind, Item item, Movement movement, Scope scope,
                Set<UUID> targets, List<String> targetNames, Component title) {
    }

    private static final class PlayerState {
        long serial = -1;
        // стояние на месте
        Vec3 anchor;
        int stillTicks;
        // прыжки
        int lastJumps;
        // подбор предметов
        int lastInv;
        int pickedBaseline;
        // повторное наступление
        boolean hasGround;
        BlockPos groundPos;
        final Set<Long> visited = new HashSet<>();
    }

    private final FortuneConfig config;
    private final WheelPool pool = new WheelPool();
    private final Map<UUID, PlayerState> states = new HashMap<>();

    private MinecraftServer server;
    private Rule current;
    private long serialCounter;
    private int ticksLeft;
    private ServerBossEvent bar;

    public FortuneManager(FortuneConfig config) {
        this.config = config;
    }

    // ------------------------------------------------------------------ жизненный цикл

    void onServerStarted(MinecraftServer server) {
        this.server = server;
        pool.build();
        current = null;
        ticksLeft = config.intervalMinutes * 60 * 20;
    }

    void onServerStopping() {
        if (bar != null) {
            bar.removeAllPlayers();
            bar = null;
        }
        server = null;
        current = null;
        states.clear();
    }

    void onTick(MinecraftServer s) {
        if (server == null || !config.enabled) {
            return;
        }
        List<ServerPlayer> players = new ArrayList<>(s.getPlayerList().getPlayers());
        if (players.isEmpty()) {
            return; // пока никого нет, таймер стоит
        }
        if (current == null) {
            roll();
            return;
        }

        ticksLeft--;
        if (ticksLeft <= 0) {
            roll();
            return;
        }
        if (ticksLeft % 20 == 0) {
            updateBar();
        }
        if (ticksLeft % 1200 == 0) {
            int minutes = ticksLeft / 1200;
            if (minutes >= 1 && minutes <= config.warnMinutes) {
                broadcast(Component.literal("До следующей модификации: " + minutesText(minutes))
                        .withStyle(ChatFormatting.AQUA));
            }
        }

        Rule rule = current;
        if (rule.kind() == Kind.MOVEMENT && rule.movement() != Movement.HIT) {
            for (ServerPlayer p : players) {
                if (isTarget(rule, p) && current == rule) {
                    checkMovement(rule, p);
                }
            }
        }
    }

    // ------------------------------------------------------------------ розыгрыш

    void forceRoll() {
        if (server != null) {
            roll();
        }
    }

    String statusText() {
        if (current == null) {
            return "Модификация ещё не выпадала.";
        }
        int sec = ticksLeft / 20;
        return "Сейчас: " + current.title().getString() + " (до следующей " + (sec / 60) + ":"
                + String.format("%02d", sec % 60) + ")";
    }

    private void roll() {
        List<ServerPlayer> candidates = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (affectable(p)) {
                candidates.add(p);
            }
        }
        Rule rule = createRule(candidates);
        current = rule;
        ticksLeft = config.intervalMinutes * 60 * 20;
        states.clear();

        if (bar != null) {
            bar.removeAllPlayers();
        }
        bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        updateBar();

        broadcast(Component.literal("Модификация: ")
                .append(rule.title())
                .append(Component.literal(" убивает Вас!"))
                .withStyle(ChatFormatting.GREEN));

        String scopeText = switch (rule.scope()) {
            case ALL -> "Действует на: Всех!";
            case SOME -> "Действует на: " + joinNames(rule.targetNames()) + "!";
            case CHAIN -> "Действует на: " + rule.targetNames().get(0)
                    + ", но из-за него умирают сразу все!";
        };
        broadcast(Component.literal(scopeText).withStyle(ChatFormatting.RED));

        broadcast(Component.literal("Следующая модификация через " + minutesText(config.intervalMinutes) + "...")
                .withStyle(ChatFormatting.AQUA));
    }

    /** Полоса сверху экрана: что убивает и сколько осталось до смены. Полоска уменьшается как таймер. */
    private void updateBar() {
        Rule r = current;
        if (bar == null || r == null || server == null) {
            return;
        }
        int sec = (ticksLeft + 19) / 20;
        bar.setName(Component.literal("Убивает: ")
                .append(r.title())
                .append(Component.literal(" — до смены " + (sec / 60) + ":" + String.format("%02d", sec % 60))));
        bar.setProgress(Math.max(0f, Math.min(1f, ticksLeft / (float) (config.intervalMinutes * 1200))));

        Set<ServerPlayer> wanted = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (isTarget(r, p)) {
                wanted.add(p);
            }
        }
        for (ServerPlayer p : new ArrayList<>(bar.getPlayers())) {
            if (!wanted.contains(p)) {
                bar.removePlayer(p);
            }
        }
        for (ServerPlayer p : wanted) {
            bar.addPlayer(p);
        }
    }

    private Rule createRule(List<ServerPlayer> candidates) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        // 1. что именно убивает
        int total = config.weightMedium + config.weightCommon + config.weightMovement + config.weightRare;
        int r = rnd.nextInt(total);
        Item item = null;
        if (r < config.weightMedium) {
            item = pool.random(WheelPool.Tier.MEDIUM);
        } else if ((r -= config.weightMedium) < config.weightCommon) {
            item = pool.random(WheelPool.Tier.COMMON);
        } else if ((r -= config.weightCommon) < config.weightMovement) {
            item = null; // движение
        } else {
            item = pool.random(WheelPool.Tier.RARE);
        }

        Kind kind;
        Movement movement = null;
        Component title;
        if (item == null) {
            kind = Kind.MOVEMENT;
            Movement[] all = Movement.values();
            movement = all[rnd.nextInt(all.length)];
            title = Component.literal(movementTitle(movement));
        } else {
            kind = item instanceof BlockItem ? Kind.BLOCK : Kind.ITEM;
            title = new ItemStack(item).getHoverName();
        }

        // 2. на кого действует
        int sr = rnd.nextInt(config.scopeAll + config.scopeSome + config.scopeChain);
        Scope scope;
        if (sr < config.scopeAll) {
            scope = Scope.ALL;
        } else if (sr < config.scopeAll + config.scopeSome) {
            scope = Scope.SOME;
        } else {
            scope = Scope.CHAIN;
        }

        List<ServerPlayer> shuffled = new ArrayList<>(candidates);
        Collections.shuffle(shuffled, rnd);
        if (shuffled.isEmpty()) {
            scope = Scope.ALL;
        }

        Set<UUID> targets = new LinkedHashSet<>();
        List<String> names = new ArrayList<>();
        if (scope == Scope.SOME) {
            int max = Math.max(1, shuffled.size() - 1);
            int count = 1 + rnd.nextInt(max);
            for (int i = 0; i < count && i < shuffled.size(); i++) {
                targets.add(shuffled.get(i).getUUID());
                names.add(shuffled.get(i).getName().getString());
            }
        } else if (scope == Scope.CHAIN) {
            targets.add(shuffled.get(0).getUUID());
            names.add(shuffled.get(0).getName().getString());
        }

        return new Rule(++serialCounter, kind, item, movement, scope, targets, names, title);
    }

    private String movementTitle(Movement m) {
        return switch (m) {
            case HIT -> "Удар по кому-либо";
            case PICKUP -> "Подбор любых предметов";
            case JUMP -> "Прыжок";
            case STILL -> "Стояние на месте " + config.stillSeconds + " секунд";
            case SNEAK -> "Использование Shift";
            case REVISIT -> "Повторное наступление на ту же координату";
        };
    }

    // ------------------------------------------------------------------ события игроков

    void onUseBlock(Player player, InteractionHand hand, BlockPos pos) {
        Rule r = current;
        if (r == null || r.kind() == Kind.MOVEMENT) {
            return;
        }
        if (!(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        Item held = sp.getItemInHand(hand).getItem();
        boolean hit = held == r.item(); // поставил блок / использовал предмет на блоке
        if (!hit && r.kind() == Kind.BLOCK) {
            Item clicked = sp.level().getBlockState(pos).getBlock().asItem();
            hit = clicked == r.item(); // нажал ПКМ по самому блоку
        }
        if (hit) {
            violate(sp, r);
        }
    }

    void onUseItem(Player player, InteractionHand hand) {
        Rule r = current;
        if (r == null || r.kind() != Kind.ITEM) {
            return;
        }
        if (player instanceof ServerPlayer sp && isTarget(r, sp)
                && sp.getItemInHand(hand).getItem() == r.item()) {
            violate(sp, r);
        }
    }

    void onUseEntity(Player player, InteractionHand hand, Entity entity) {
        Rule r = current;
        if (r == null || r.kind() == Kind.MOVEMENT) {
            return;
        }
        if (!(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        if (sp.getItemInHand(hand).getItem() != r.item()) {
            return;
        }
        // предмет: любое использование на сущности; блок: только вставка в рамку
        if (r.kind() == Kind.ITEM || entity instanceof ItemFrame) {
            violate(sp, r);
        }
    }

    void onAttackEntity(Player player, InteractionHand hand, Entity entity) {
        Rule r = current;
        if (r == null) {
            return;
        }
        if (!(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        if (r.kind() == Kind.MOVEMENT && r.movement() == Movement.HIT) {
            violate(sp, r);
        } else if (r.kind() == Kind.ITEM && sp.getItemInHand(hand).getItem() == r.item()) {
            violate(sp, r);
        }
    }

    void onBlockBreak(Player player, BlockState state) {
        Rule r = current;
        if (r == null || r.kind() == Kind.MOVEMENT) {
            return;
        }
        if (!(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        if (r.kind() == Kind.BLOCK) {
            if (state.getBlock().asItem() == r.item()) {
                violate(sp, r);
            }
        } else if (sp.getMainHandItem().getItem() == r.item()) {
            violate(sp, r);
        }
    }

    // ------------------------------------------------------------------ проверка движений (каждый тик)

    private void checkMovement(Rule r, ServerPlayer p) {
        PlayerState st = state(p, r);
        switch (r.movement()) {
            case SNEAK -> {
                if (p.isShiftKeyDown()) {
                    violate(p, r);
                }
            }
            case JUMP -> {
                int jumps = jumps(p);
                boolean jumped = jumps > st.lastJumps;
                st.lastJumps = jumps;
                if (jumped) {
                    violate(p, r);
                }
            }
            case PICKUP -> {
                int inv = countItems(p);
                boolean grew = inv > st.lastInv;
                st.lastInv = inv;
                if (grew) {
                    // инвентарь вырос: проверяем по статистике, что это именно подбор с земли
                    int total = pickedUpTotal(p);
                    boolean picked = total > st.pickedBaseline;
                    st.pickedBaseline = total;
                    if (picked) {
                        violate(p, r);
                    }
                }
            }
            case STILL -> checkStill(r, p, st);
            case REVISIT -> {
                if (p.onGround() && !p.isSleeping()) {
                    BlockPos pos = p.blockPosition();
                    if (!st.hasGround) {
                        st.hasGround = true;
                        st.groundPos = pos;
                        st.visited.add(pos.asLong());
                    } else if (!pos.equals(st.groundPos)) {
                        long key = pos.asLong();
                        if (st.visited.contains(key)) {
                            violate(p, r);
                        } else {
                            st.visited.add(key);
                            st.groundPos = pos;
                        }
                    }
                }
            }
            default -> {
            }
        }
    }

    private void checkStill(Rule r, ServerPlayer p, PlayerState st) {
        Vec3 pos = p.position();
        if (p.isSleeping() || st.anchor == null || pos.distanceToSqr(st.anchor) > 0.0009) {
            st.anchor = pos;
            st.stillTicks = 0;
            return;
        }
        st.stillTicks++;
        int limit = config.stillSeconds * 20;
        if (st.stillTicks >= limit) {
            violate(p, r);
            return;
        }
        if (st.stillTicks >= 20 && st.stillTicks % 5 == 0) {
            int left = (limit - st.stillTicks + 19) / 20;
            ChatFormatting color = left > 10 ? ChatFormatting.YELLOW : ChatFormatting.RED;
            p.connection.send(new ClientboundSetActionBarTextPacket(
                    Component.literal("Не стой на месте! Смерть через " + left + " с").withStyle(color)));
        }
    }

    private PlayerState state(ServerPlayer p, Rule r) {
        PlayerState st = states.computeIfAbsent(p.getUUID(), k -> new PlayerState());
        if (st.serial != r.serial()) {
            st.serial = r.serial();
            st.anchor = p.position();
            st.stillTicks = 0;
            st.lastJumps = jumps(p);
            st.lastInv = countItems(p);
            st.pickedBaseline = r.movement() == Movement.PICKUP ? pickedUpTotal(p) : 0;
            st.hasGround = false;
            st.groundPos = null;
            st.visited.clear();
        }
        return st;
    }

    private static int jumps(ServerPlayer p) {
        return p.getStats().getValue(Stats.CUSTOM.get(Stats.JUMP));
    }

    private static int countItems(ServerPlayer p) {
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            n += inv.getItem(i).getCount();
        }
        return n;
    }

    private int pickedUpTotal(ServerPlayer p) {
        var stats = p.getStats();
        int total = 0;
        for (Item item : pool.allItems()) {
            total += stats.getValue(Stats.ITEM_PICKED_UP.get(item));
        }
        return total;
    }

    // ------------------------------------------------------------------ смерть

    private boolean affectable(ServerPlayer p) {
        return config.affectCreative || !(p.isCreative() || p.isSpectator());
    }

    private boolean isTarget(Rule r, ServerPlayer p) {
        if (!p.isAlive() || !affectable(p)) {
            return false;
        }
        return r.scope() == Scope.ALL || r.targets().contains(p.getUUID());
    }

    private void violate(ServerPlayer trigger, Rule r) {
        if (!trigger.isAlive()) {
            return;
        }
        List<ServerPlayer> victims = new ArrayList<>();
        if (r.scope() == Scope.CHAIN) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.isAlive() && affectable(p)) {
                    victims.add(p);
                }
            }
        } else {
            victims.add(trigger);
        }

        if (config.announceDeaths) {
            String name = trigger.getName().getString();
            String text = r.scope() == Scope.CHAIN
                    ? name + " нарушил условие, и из-за него погибли все!"
                    : name + " нарушил условие модификации!";
            broadcast(Component.literal(text).withStyle(ChatFormatting.RED));
        }

        for (ServerPlayer p : victims) {
            states.remove(p.getUUID());
            if (p.level() instanceof ServerLevel level) {
                p.kill(level);
            }
        }
    }

    // ------------------------------------------------------------------ утилиты

    private void broadcast(Component message) {
        server.getPlayerList().broadcastSystemMessage(message, false);
    }

    private static String joinNames(List<String> names) {
        if (names.size() == 1) {
            return names.get(0);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " и " + names.get(names.size() - 1);
    }

    private static String minutesText(int n) {
        int m100 = n % 100;
        int m10 = n % 10;
        if (m100 >= 11 && m100 <= 14) {
            return n + " минут";
        }
        if (m10 == 1) {
            return n + " минута";
        }
        if (m10 >= 2 && m10 <= 4) {
            return n + " минуты";
        }
        return n + " минут";
    }
}
