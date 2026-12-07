package dev.kizuna.meridian.piglinsword;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueCatalog;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueDefinition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueEffect;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.WeaponStrike;
import dev.kizuna.meridian.technique.server.TechniqueCatalogManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

/** 目录里每个伤害类型与正式包伤害类型标签的一致性（云端审查 C2 M1、M2、L1）。 */
public final class PiglinSwordDamageTagTest {
    private static final String NAMESPACE = "meridian_piglin_sword";
    private static final String CATALOG_ENTRY = "data/meridian_piglin_sword/technique_catalog.txtpb";
    private static final String OFF_HAND_TAG = "data/meridian/tags/damage_type/off_hand.json";
    private static final String BYPASSES_COOLDOWN_TAG = "data/minecraft/tags/damage_type/bypasses_cooldown.json";
    private static final String DAMAGE_TYPE_DIR = "data/" + NAMESPACE + "/damage_type/";
    /** 原版受击间隔 10 刻，即 500 毫秒；间隔更短的连击会被吞掉。 */
    private static final long VANILLA_INVULNERABILITY_MILLIS = 500L;

    @Test
    public void everyOffHandDamageTypeIsInTheOffHandTagAndNoMainHandIs() throws Exception {
        // 副手伤害类型（含冷剑、热剑）必须全部进副手标签，伤势与做功才按副手结算。
        Set<String> offHandTag = tagValues(OFF_HAND_TAG);
        List<String> missing = new ArrayList<>();
        List<String> wrong = new ArrayList<>();
        for (WeaponStrike strike : allStrikes(catalog())) {
            for (String id : List.of(strike.getOffHandDamageTypeId(), strike.getHeatedOffHandDamageTypeId())) {
                if (!id.isEmpty() && !offHandTag.contains(id)) {
                    missing.add(id);
                }
            }
            for (String id : List.of(strike.getMainHandDamageTypeId(), strike.getHeatedMainHandDamageTypeId())) {
                if (offHandTag.contains(id)) {
                    wrong.add(id);
                }
            }
        }
        assertTrue("副手伤害类型不在副手标签里：" + missing, missing.isEmpty());
        assertTrue("主手伤害类型误入副手标签：" + wrong, wrong.isEmpty());
    }

    @Test
    public void rapidFollowUpStrikesBypassVanillaHurtCooldown() throws Exception {
        // 同一式里相隔不到原版受击间隔的连击，冷剑与热剑伤害类型都得绕过受击间隔。
        Set<String> bypass = tagValues(BYPASSES_COOLDOWN_TAG);
        List<String> missing = new ArrayList<>();
        for (TechniqueDefinition definition : catalog().getDefinitionsList()) {
            long previousAt = Long.MIN_VALUE / 2;
            for (TechniqueEffect effect : definition.getEffectsList()) {
                if (!effect.hasWeaponStrike()) {
                    continue;
                }
                if (effect.getAtMillis() - previousAt < VANILLA_INVULNERABILITY_MILLIS) {
                    WeaponStrike strike = effect.getWeaponStrike();
                    for (String id : List.of(strike.getMainHandDamageTypeId(), strike.getOffHandDamageTypeId(),
                            strike.getHeatedMainHandDamageTypeId(), strike.getHeatedOffHandDamageTypeId())) {
                        if (!id.isEmpty() && !bypass.contains(id)) {
                            missing.add(definition.getId() + "@" + effect.getAtMillis() + "→" + id);
                        }
                    }
                }
                previousAt = effect.getAtMillis();
            }
        }
        assertTrue("连击伤害类型会被原版受击间隔吞掉：" + missing, missing.isEmpty());
    }

    @Test
    public void everyShippedDamageTypeIsUsedByTheCatalog() throws Exception {
        // 正式包里每个伤害类型都必须有目录引用，不留无人使用的数据。
        String catalogText = resourceText(CATALOG_ENTRY);
        List<String> unused = new ArrayList<>();
        try (JarFile jar = new JarFile(System.getProperty("piglinSword.fabricJar"))) {
            jar.stream()
                    .map(entry -> entry.getName())
                    .filter(name -> name.startsWith(DAMAGE_TYPE_DIR) && name.endsWith(".json"))
                    .map(name -> NAMESPACE + ":" + name.substring(DAMAGE_TYPE_DIR.length(), name.length() - 5))
                    .filter(id -> !catalogText.contains("\"" + id + "\""))
                    .forEach(unused::add);
        }
        assertTrue("无人使用的伤害类型：" + unused, unused.isEmpty());
    }

    private static Set<String> tagValues(String entry) throws IOException {
        try (JarFile jar = new JarFile(System.getProperty("piglinSword.fabricJar"))) {
            var tag = jar.getJarEntry(entry);
            if (tag == null) {
                throw new IOException("正式包缺少标签：" + entry);
            }
            String text = new String(jar.getInputStream(tag).readAllBytes(), StandardCharsets.UTF_8);
            JsonArray values = JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("values");
            Set<String> result = new HashSet<>();
            values.forEach(value -> result.add(value.getAsString()));
            return result;
        }
    }

    private static List<WeaponStrike> allStrikes(TechniqueCatalog catalog) {
        return catalog.getDefinitionsList().stream()
                .flatMap(definition -> definition.getEffectsList().stream())
                .filter(TechniqueEffect::hasWeaponStrike)
                .map(TechniqueEffect::getWeaponStrike)
                .toList();
    }

    private static TechniqueCatalog catalog() throws IOException {
        return TechniqueCatalogManifest.parseText(NAMESPACE + ":" + CATALOG_ENTRY, resourceText(CATALOG_ENTRY));
    }

    private static String resourceText(String entry) throws IOException {
        try (var stream = PiglinSwordDamageTagTest.class.getResourceAsStream("/" + entry)) {
            if (stream == null) {
                throw new IOException("找不到资源：" + entry);
            }
            return new String(stream.readNBytes(TechniqueCatalogManifest.MAX_BYTES + 1), StandardCharsets.UTF_8);
        }
    }
}
