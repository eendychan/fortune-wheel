package dev.endychan.fortunewheel;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Вся логика: таймер, розыгрыш модификации, проверка нарушений. */
public final class FortuneManager {

    /** Что именно убивает игроков. */
    enum Mod {
        // основные (70%)
        GRASS("Трава", true),
        DIRT("Земля", true),
        WATER("Вода", true),
        WOOD_ALL("Все виды дерева", true),
        WOOD_ONE("Дерево", true),
        JUMP("Прыжок", true),
        STONE("Камень", true),
        ORE("Все виды руды", true),
        SUN("Солнце", true),
        MOON("Луна", true),
        ZOMBIE("Зомби", true),
        // особые (30%)
        BUILD("Строительство", false),
        HIT("Удар от игрока", false),
        CHOP("Рубка любых деревьев", false),
        SHADOW("Тень", false),
        LAND("Суша", false),
        ARMOR("Броня", false),
        LEGS("Прямые ноги", false);

        final String title;
        final boolean common;

        Mod(String title, boolean common) {
            this.title = title;
            this.common = common;
        }
    }

    enum Scope { ALL, SOME, CHAIN }

    /** Виды дерева: английское название в id блока -> русское название. */
    private static final Map<String, String> WOOD_TYPES = new LinkedHashMap<>();

    static {
        WOOD_TYPES.put("oak", "Дуб");
        WOOD_TYPES.put("spruce", "Ель");
        WOOD_TYPES.put("birch", "Берёза");
        WOOD_TYPES.put("jungle", "Тропическое дерево");
        WOOD_TYPES.put("acacia", "Акация");
        WOOD_TYPES.put("dark_oak", "Тёмный дуб");
        WOOD_TYPES.put("mangrove", "Мангровое дерево");
        WOOD_TYPES.put("cherry", "Вишня");
        WOOD_TYPES.put("pale_oak", "Бледный дуб");
        WOOD_TYPES.put("crimson", "Багровое дерево");
        WOOD_TYPES.put("warped", "Искажённое дерево");
    }

    record Rule(long serial, Mod mod, String woodType, String title, Scope scope,
                Set<UUID> targets, List<String> targetNames) {
    }

    private static final class PlayerState {
        long serial = -1;
        int cooldown;
        int airTicks;
    }

    /** Проверка "а правда ли блок поставился" - выполняется в конце тика. */
    private record Pending(UUID player, BlockPos a, Block beforeA, BlockPos b, Block beforeB) {
    }

    private final FortuneConfig config;
    private final Map<UUID, PlayerState> states = new HashMap<>();
    private final List<Pending> pending = new ArrayList<>();
    private Set<Block> stoneBlocks = Set.of();

    private MinecraftServer server;
    private Rule current;
    private long serialCounter;
    private int ticksLeft;
    private ServerBossEvent bar;

    public FortuneManager(FortuneConfig config) {
        this.config = config;
    }

    static String modNames() {
        List<String> names = new ArrayList<>();
        for (Mod m : Mod.values()) {
            names.add(m.name());
        }
        return String.join(", ", names);
    }

    // ------------------------------------------------------------------ жизненный цикл

    void onServerStarted(MinecraftServer server) {
        this.server = server;
        stoneBlocks = Set.of(Blocks.STONE, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.DEEPSLATE,
                Blocks.COBBLED_DEEPSLATE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.TUFF);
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
        pending.clear();
    }

    void onTick(MinecraftServer s) {
        if (server == null || !config.enabled) {
            return;
        }
        List<ServerPlayer> players = new ArrayList<>(s.getPlayerList().getPlayers());
        if (players.isEmpty()) {
            pending.clear();
            return; // пока никого нет, таймер стоит
        }
        if (current == null) {
            roll(null);
            return;
        }

        processPending();

        ticksLeft--;
        if (ticksLeft <= 0) {
            roll(null);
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
        for (ServerPlayer p : players) {
            if (current != rule) {
                break; // модификация сменилась посреди цикла
            }
            if (isTarget(rule, p)) {
                checkContinuous(rule, p);
            }
        }
    }

    // ------------------------------------------------------------------ розыгрыш

    /** Выбрать новую модификацию: случайно (name == null) или конкретную (для тестов). */
    boolean forceRoll(String name) {
        if (server == null) {
            return false;
        }
        Mod forced = null;
        if (name != null) {
            try {
                forced = Mod.valueOf(name.toUpperCase());
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        roll(forced);
        return true;
    }

    String statusText() {
        if (current == null) {
            return "Модификация ещё не выпадала.";
        }
        int sec = ticksLeft / 20;
        return "Сейчас: " + current.title() + " (до следующей " + (sec / 60) + ":"
                + String.format("%02d", sec % 60) + ")";
    }

    private void roll(Mod forced) {
        List<ServerPlayer> candidates = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (affectable(p)) {
                candidates.add(p);
            }
        }
        Rule rule = createRule(candidates, forced);
        current = rule;
        ticksLeft = config.intervalMinutes * 60 * 20;
        states.clear();
        pending.clear();

        if (bar != null) {
            bar.removeAllPlayers();
        }
        bar = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        bar.setVisible(true);
        updateBar();

        broadcast(Component.literal("Модификация: " + rule.title() + " убивает Вас!")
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

    private Rule createRule(List<ServerPlayer> candidates, Mod forced) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        // 1. что именно убивает
        Mod mod = forced;
        if (mod == null) {
            Mod previous = current == null ? null : current.mod();
            for (int attempt = 0; attempt < 4; attempt++) {
                boolean common = rnd.nextInt(config.weightCommon + config.weightSpecial) < config.weightCommon;
                List<Mod> group = new ArrayList<>();
                for (Mod m : Mod.values()) {
                    if (m.common == common) {
                        group.add(m);
                    }
                }
                mod = group.get(rnd.nextInt(group.size()));
                if (mod != previous) {
                    break; // одну и ту же модификацию два раза подряд стараемся не давать
                }
            }
        }

        String woodType = null;
        String title = mod.title;
        if (mod == Mod.WOOD_ONE) {
            List<String> types = new ArrayList<>(WOOD_TYPES.keySet());
            woodType = types.get(rnd.nextInt(types.size()));
            title = "Дерево (" + WOOD_TYPES.get(woodType) + ")";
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

        return new Rule(++serialCounter, mod, woodType, title, scope, targets, names);
    }

    // ------------------------------------------------------------------ полоса сверху экрана

    /** Полоса сверху: что убивает и сколько осталось до смены. Уменьшается как таймер. */
    private void updateBar() {
        Rule r = current;
        if (bar == null || r == null || server == null) {
            return;
        }
        int sec = (ticksLeft + 19) / 20;
        bar.setName(Component.literal("Убивает: " + r.title()
                + " — до смены " + (sec / 60) + ":" + String.format("%02d", sec % 60)));
        bar.setProgress(Math.max(0f, Math.min(1f, ticksLeft / (float) (config.intervalMinutes * 1200))));

        Set<ServerPlayer> wanted = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (inScope(r, p)) {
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

    // ------------------------------------------------------------------ определение блоков

    private static String path(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).getPath();
    }

    /** Вид дерева у бревна/древесины/стебля (в том числе "обтёсанных"), иначе null. */
    private static String woodType(String path) {
        String base = path.startsWith("stripped_") ? path.substring("stripped_".length()) : path;
        for (String suffix : new String[]{"_log", "_wood", "_stem", "_hyphae"}) {
            if (base.endsWith(suffix)) {
                String type = base.substring(0, base.length() - suffix.length());
                if (WOOD_TYPES.containsKey(type)) {
                    return type;
                }
            }
        }
        return null;
    }

    private boolean matches(Rule r, Block b) {
        return switch (r.mod()) {
            case GRASS -> b == Blocks.GRASS_BLOCK;
            case DIRT -> b == Blocks.DIRT || b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT
                    || b == Blocks.PODZOL;
            case STONE -> stoneBlocks.contains(b);
            case ORE -> {
                String p = path(b);
                yield p.endsWith("_ore") || p.equals("ancient_debris");
            }
            case WOOD_ALL, CHOP -> woodType(path(b)) != null;
            case WOOD_ONE -> r.woodType().equals(woodType(path(b)));
            default -> false;
        };
    }

    // ------------------------------------------------------------------ события игроков

    void onUseBlock(Player player, InteractionHand hand, BlockPos pos, Direction face) {
        Rule r = current;
        if (r == null) {
            return;
        }
        boolean placeMatters = r.mod() == Mod.BUILD || r.mod() == Mod.ORE
                || r.mod() == Mod.WOOD_ALL || r.mod() == Mod.WOOD_ONE;
        if (!placeMatters || !(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        if (!(sp.getItemInHand(hand).getItem() instanceof BlockItem)) {
            return;
        }
        BlockPos adjacent = pos.relative(face);
        pending.add(new Pending(sp.getUUID(),
                pos, sp.level().getBlockState(pos).getBlock(),
                adjacent, sp.level().getBlockState(adjacent).getBlock()));
    }

    void onAttackEntity(Player player) {
        Rule r = current;
        if (r == null || r.mod() != Mod.HIT) {
            return;
        }
        if (player instanceof ServerPlayer sp && isTarget(r, sp)) {
            violate(sp, r);
        }
    }

    void onBlockBreak(Player player, BlockState state) {
        Rule r = current;
        if (r == null) {
            return;
        }
        boolean breakMatters = r.mod() == Mod.ORE || r.mod() == Mod.WOOD_ALL
                || r.mod() == Mod.WOOD_ONE || r.mod() == Mod.CHOP;
        if (!breakMatters || !(player instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        if (matches(r, state.getBlock())) {
            violate(sp, r);
        }
    }

    /** Любой удар по игроку: если бьёт зомби - смерть. */
    void onDamage(Entity entity, DamageSource source) {
        Rule r = current;
        if (r == null || r.mod() != Mod.ZOMBIE) {
            return;
        }
        if (!(entity instanceof ServerPlayer sp) || !isTarget(r, sp)) {
            return;
        }
        Entity attacker = source.getEntity();
        if (attacker == null) {
            return;
        }
        EntityType<?> type = attacker.getType();
        if (type == EntityType.ZOMBIE || type == EntityType.HUSK
                || type == EntityType.DROWNED || type == EntityType.ZOMBIE_VILLAGER) {
            violate(sp, r);
        }
    }

    private void processPending() {
        if (pending.isEmpty()) {
            return;
        }
        List<Pending> list = new ArrayList<>(pending);
        pending.clear();
        Rule r = current;
        for (Pending pe : list) {
            ServerPlayer sp = server.getPlayerList().getPlayer(pe.player());
            if (sp == null || r == null || !isTarget(r, sp)) {
                continue;
            }
            Block nowA = sp.level().getBlockState(pe.a()).getBlock();
            Block nowB = sp.level().getBlockState(pe.b()).getBlock();
            boolean placed = (nowA != pe.beforeA() && placedMatches(r, nowA))
                    || (nowB != pe.beforeB() && placedMatches(r, nowB));
            if (placed) {
                violate(sp, r);
            }
        }
    }

    private boolean placedMatches(Rule r, Block placed) {
        return r.mod() == Mod.BUILD || matches(r, placed);
    }

    // ------------------------------------------------------------------ проверка каждый тик

    private void checkContinuous(Rule r, ServerPlayer p) {
        PlayerState st = state(p, r);
        if (st.cooldown > 0) {
            st.cooldown--;
        }
        switch (r.mod()) {
            // смерть при наступлении на блок
            case GRASS, DIRT, STONE, ORE, WOOD_ALL, WOOD_ONE -> {
                if (p.onGround() && matches(r, p.level().getBlockState(p.getOnPos()).getBlock())) {
                    violate(p, r);
                }
            }
            // смерть, если не стоишь на земле
            case JUMP -> {
                boolean air = !p.onGround() && !p.isPassenger() && !p.onClimbable()
                        && !p.isSleeping() && !p.isInWater();
                st.airTicks = air ? st.airTicks + 1 : 0;
                if (st.airTicks >= config.airGraceTicks) {
                    violate(p, r);
                }
            }
            // периодический урон
            case WATER -> damageIf(p, st, p.isInWater());
            case LAND -> damageIf(p, st, !p.isInWater());
            case LEGS -> damageIf(p, st, !p.isShiftKeyDown());
            case SUN -> damageIf(p, st,
                    p.level().isBrightOutside() && p.level().canSeeSky(p.blockPosition()));
            case MOON -> damageIf(p, st,
                    !p.level().isBrightOutside() && p.level().canSeeSky(p.blockPosition()));
            case SHADOW -> damageIf(p, st,
                    p.level().getMaxLocalRawBrightness(p.blockPosition()) < config.shadowMinLight);
            case ARMOR -> damageIf(p, st, wearsArmor(p));
            default -> {
            }
        }
    }

    private static boolean wearsArmor(ServerPlayer p) {
        return !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                || !p.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                || !p.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private void damageIf(ServerPlayer p, PlayerState st, boolean condition) {
        if (!condition || st.cooldown > 0) {
            return;
        }
        st.cooldown = config.periodicIntervalSeconds * 20;
        if (p.level() instanceof ServerLevel level) {
            p.hurtServer(level, level.damageSources().magic(), config.periodicDamage);
        }
    }

    private PlayerState state(ServerPlayer p, Rule r) {
        PlayerState st = states.computeIfAbsent(p.getUUID(), k -> new PlayerState());
        if (st.serial != r.serial()) {
            st.serial = r.serial();
            st.cooldown = config.periodicIntervalSeconds * 20; // секунды на реакцию
            st.airTicks = 0;
        }
        return st;
    }

    // ------------------------------------------------------------------ смерть

    private boolean affectable(ServerPlayer p) {
        return config.affectCreative || !(p.isCreative() || p.isSpectator());
    }

    private boolean inScope(Rule r, ServerPlayer p) {
        return r.scope() == Scope.ALL || r.targets().contains(p.getUUID());
    }

    private boolean isTarget(Rule r, ServerPlayer p) {
        return p.isAlive() && affectable(p) && inScope(r, p);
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
