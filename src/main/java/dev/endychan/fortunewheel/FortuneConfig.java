package dev.endychan.fortunewheel;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;

/** Настройки лежат в config/fortunewheel.json (создаётся при первом запуске). */
public final class FortuneConfig {
    public boolean enabled = true;
    /** Как часто выпадает новая модификация. */
    public int intervalMinutes = 20;
    /** За сколько минут до новой модификации писать напоминания. */
    public int warnMinutes = 3;
    /** Действует ли мод на игроков в творческом режиме и наблюдателей (для тестов поставь true). */
    public boolean affectCreative = false;
    /** Писать в чат, кто нарушил условие. */
    public boolean announceDeaths = true;

    /** Шансы групп: "основные" (трава, земля, вода...) и "особые" (строительство, тень...). */
    public int weightCommon = 70;
    public int weightSpecial = 30;

    /** Шансы модификаторов "на кого действует". */
    public int scopeAll = 50;
    public int scopeSome = 30;
    public int scopeChain = 20;

    /** Периодический урон (вода, солнце, луна, тень, суша, броня, прямые ноги). */
    public float periodicDamage = 2.0f;
    public int periodicIntervalSeconds = 2;

    /** Прыжок: сколько тиков в воздухе допускается до смерти (20 тиков = 1 секунда). */
    public int airGraceTicks = 4;

    /** Тень: если уровень света ниже этого значения, игрок получает урон. Факел редстоуна даёт 7. */
    public int shadowMinLight = 5;

    private void sanitize() {
        intervalMinutes = Math.max(1, intervalMinutes);
        warnMinutes = Math.max(0, warnMinutes);
        weightCommon = Math.max(0, weightCommon);
        weightSpecial = Math.max(0, weightSpecial);
        if (weightCommon + weightSpecial <= 0) {
            weightCommon = 1;
        }
        scopeAll = Math.max(0, scopeAll);
        scopeSome = Math.max(0, scopeSome);
        scopeChain = Math.max(0, scopeChain);
        if (scopeAll + scopeSome + scopeChain <= 0) {
            scopeAll = 1;
        }
        periodicDamage = Math.max(0.5f, periodicDamage);
        periodicIntervalSeconds = Math.max(1, periodicIntervalSeconds);
        airGraceTicks = Math.max(1, airGraceTicks);
        shadowMinLight = Math.max(1, Math.min(15, shadowMinLight));
    }

    public static FortuneConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("fortunewheel.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        FortuneConfig cfg = new FortuneConfig();
        try {
            if (Files.exists(path)) {
                try (Reader reader = Files.newBufferedReader(path)) {
                    FortuneConfig loaded = gson.fromJson(reader, FortuneConfig.class);
                    if (loaded != null) {
                        cfg = loaded;
                    }
                }
            }
            cfg.sanitize();
            Files.writeString(path, gson.toJson(cfg));
        } catch (Exception e) {
            FortuneWheelMod.LOGGER.error("Не удалось прочитать конфиг, использую значения по умолчанию", e);
            cfg = new FortuneConfig();
        }
        return cfg;
    }
}
