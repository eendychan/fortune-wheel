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
    /** Сколько секунд можно стоять на месте, когда выпало "стояние". */
    public int stillSeconds = 30;
    /** Действует ли мод на игроков в творческом режиме и наблюдателей. */
    public boolean affectCreative = false;
    /** Писать в чат, кто нарушил условие. */
    public boolean announceDeaths = true;

    /** Шансы категорий (относительные веса). */
    public int weightMedium = 45;
    public int weightCommon = 25;
    public int weightMovement = 22;
    public int weightRare = 8;

    /** Шансы модификаторов "на кого действует". */
    public int scopeAll = 50;
    public int scopeSome = 30;
    public int scopeChain = 20;

    private void sanitize() {
        intervalMinutes = Math.max(1, intervalMinutes);
        warnMinutes = Math.max(0, warnMinutes);
        stillSeconds = Math.max(3, stillSeconds);
        weightMedium = Math.max(0, weightMedium);
        weightCommon = Math.max(0, weightCommon);
        weightMovement = Math.max(0, weightMovement);
        weightRare = Math.max(0, weightRare);
        if (weightMedium + weightCommon + weightMovement + weightRare <= 0) {
            weightMedium = 1;
        }
        scopeAll = Math.max(0, scopeAll);
        scopeSome = Math.max(0, scopeSome);
        scopeChain = Math.max(0, scopeChain);
        if (scopeAll + scopeSome + scopeChain <= 0) {
            scopeAll = 1;
        }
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
