package dev.kizuna.meridian.piglinsword;

import dev.kizuna.meridian.fabric.MeridianChannels;
import dev.kizuna.meridian.human.fabric.HumanDebugHost;
import dev.kizuna.meridian.human.fabric.HumanGameTestAccess;
import dev.kizuna.meridian.human.server.HumanCultivationNumbers;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQi;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQiMode;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.FailureCode;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.testing.RecordingConnection;
import dev.kizuna.meridian.technique.fabric.testing.TestPlayers;
import dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope;
import dev.kizuna.meridian.technique.fabric.world.TechniqueSettleFeel;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWorldEffects;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Hand;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueEffect;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.WeaponStrike;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.WeaponStrikeIntent;
import dev.kizuna.meridian.vanilla.fabric.VanillaStrikeContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 第③批（TWIST-WIRING）逐式用例的台子：目录里这一式的那一下原样取出，交给功法库真实的世界执行器打；
 * 再给落点、结算音、对手出式各配一个记录器。施放者是持金剑的卫道士，对手按需是卫道士或登录的真人。
 */
final class PiglinSwordTwistBench {
    static final String PREFIX = "meridian_piglin_sword:";
    private static final String BOOK = PREFIX + "molten_sword";
    static final double ACTOR_X = 3.5;
    static final double ACTOR_Z = 1.5;
    static final int GROUND = 1;
    private static final int FLOOR = 9;
    static final float FACING_SOUTH = 0;
    static final float FACING_NORTH = 180;
    /** 目标站在身前这么远：每一下都够得着。 */
    static final double APART = 1.5;
    /** 卫道士靶子的血：比任何一下都多。 */
    private static final float TOUGH = 1000;
    /** 落在这么近的结算音算响在这个人身上。 */
    private static final double NEAR = 1;
    private static final Map<UUID, String> LANDINGS = new ConcurrentHashMap<>();
    private static boolean listening;

    private PiglinSwordTwistBench() {
        // 只放静态帮手。
    }

    static void strike(Mob actor, LivingEntity target, String form, String group) {
        // 从启动后的功法服务取这一式，按防重组挑出那一下，原样交给世界执行器；只许打这一个目标。
        strike(actor, target, form, group, false /* unbound */);
    }

    /**
     * unbound 时把抽回那一下当普通单打：抽回只打先缠住的人，测试里缠上要持兵前臂和臂力对比，夹具太重；
     * 接续在每个目标结算之前统一判，和走不走缠无关，这样测的是目录里写在这一下上的接续。
     */
    static void strike(Mob actor, LivingEntity target, String form, String group, boolean unbound) {
        // 同上，unbound 时去掉抽回标记。
        var registry = TechniqueFabric.service().registry();
        var definition = registry.findLatest(PREFIX + form).orElseThrow();
        WeaponStrike strike = definition.getEffectsList().stream()
                .filter(TechniqueEffect::hasWeaponStrike).map(TechniqueEffect::getWeaponStrike)
                .filter(candidate -> candidate.getDedupGroup().equals(group))
                .findFirst().orElseThrow(() -> new IllegalStateException(form + " 没有 " + group + " 这一下"));
        if (unbound) {
            strike = strike.toBuilder().clearReleaseBoundArm().build();
        }
        // 式自己写了持物规则（金泼要剑已烧软）就用式的，否则用书的；和调度器给的同一份。
        var rules = definition.hasHeldItemRules() ? definition.getHeldItemRules()
                : registry.books().stream().filter(book -> book.getId().equals(BOOK))
                        .findFirst().orElseThrow().getHeldItemRules();
        EffectIntent intent = EffectIntent.newBuilder()
                .setCastId(UUID.randomUUID().toString())
                .setEffectId(group)
                .setSelectedHand(Hand.MAIN_HAND)
                .setWeaponStrike(WeaponStrikeIntent.newBuilder().setStrike(strike).setHeldItemRules(rules))
                .build();
        Set<LivingEntity> only = Set.of(target);
        // 出手边界和正式宿主（Human、Humanoid）一样包在 VanillaStrikeContext 里：泼金直接扣身体，缺了它落不下。
        new TechniqueWorldEffects(actor, () -> TechniqueWorldEffects.Policy.MOB, only::contains,
                (striker, source, hit) -> {
                    try (var ignored = VanillaStrikeContext.attack(striker, source)) {
                        hit.run();
                    }
                }, "meridian_piglin_sword").strike(intent);
    }

    static void listenLandings() {
        // 受伤入口里落点还绑着，这时问得到组；只记，不拦伤害；只登记一次。
        if (listening) {
            return;
        }
        listening = true;
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            TechniquePlacementScope.aimedGroup(entity, source)
                    .ifPresent(landed -> LANDINGS.put(entity.getUUID(), landed));
            return true;
        });
    }

    static String landed(LivingEntity target) {
        // 这个人最近一下落在哪一组；没记到就是 null。
        return LANDINGS.get(target.getUUID());
    }

    static List<String> heard(LivingEntity near, Runnable strike) {
        // 只在这一下期间听结算音，只收响在这个人身上的。
        List<String> heard = new CopyOnWriteArrayList<>();
        try (var ignored = TechniqueSettleFeel.listen((name, at) -> {
            if (at.distanceTo(near.position()) < NEAR) {
                heard.add(name);
            }
        })) {
            strike.run();
        }
        return heard;
    }

    static void floor(GameTestHelper test) {
        // 结构底层铺石头；重复铺不影响。
        for (int x = 0; x < FLOOR; x++) {
            for (int z = 0; z < FLOOR; z++) {
                test.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
    }

    static Mob actor(GameTestHelper test, double east) {
        // 卫道士持金剑朝南站定、平视。
        Vindicator actor = test.spawnWithNoFreeWill(EntityTypes.VINDICATOR, BlockPos.containing(ACTOR_X, GROUND, 1));
        actor.setNoAi(true /* noAi */);
        actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLDEN_SWORD));
        actor.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH);
        actor.setHealth(TOUGH);
        place(test, actor, east, 0, FACING_SOUTH);
        return actor;
    }

    static Mob target(GameTestHelper test, double east) {
        // 另一个卫道士当靶子：站在施放者身前，血给足，不动。
        Vindicator target = test.spawnWithNoFreeWill(EntityTypes.VINDICATOR, BlockPos.containing(ACTOR_X, GROUND, 1));
        target.setNoAi(true /* noAi */);
        target.setNoGravity(true /* noGravity */);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH);
        target.setHealth(TOUGH);
        place(test, target, east, APART, FACING_SOUTH);
        return target;
    }

    static void level(Mob actor, LivingEntity target) {
        // 平视对方躯干（同 NPC 平视的那一点），朝向不动。
        float yaw = actor.getYRot();
        actor.lookAt(EntityAnchorArgument.Anchor.EYES,
                TechniquePlacementScope.gazePoint(actor, target, TechniquePlacementScope.Lean.LEVEL));
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
    }

    static void place(GameTestHelper test, LivingEntity entity, double east, double south, float yaw) {
        // 摆到结构里施放者那一排的相对位置上。
        Vec3 at = test.absoluteVec(new Vec3(ACTOR_X + east, GROUND, ACTOR_Z + south));
        entity.snapTo(at.x, at.y, at.z, yaw, 0);
        entity.setYHeadRot(yaw);
    }

    static double flat(Vec3 a, Vec3 b) {
        // 水平距离。
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    /** 登录的真人对手：Human 正式身体，开满经脉、进真炁、灌满真元，手里拿金剑。 */
    static final class Opponent implements AutoCloseable {
        final ServerPlayer player;
        private final RecordingConnection connection;

        Opponent(GameTestHelper test, double east, double south, float yaw) {
            // 走正式登录事件绑 Human 身体，再用公开调试入口准备经脉和真元。
            ServerPlayer detached = TestPlayers.detached(test.getLevel(), "twist_" + UUID.randomUUID());
            connection = new RecordingConnection(List.of(MeridianChannels.BODY_VIEW.type().id(),
                    Identifier.parse("meridian_human:control")));
            TestPlayers.logIn(detached, connection);
            player = detached;
            player.setGameMode(GameType.SURVIVAL);
            player.setNoGravity(true /* noGravity */);
            HumanGameTestAccess.openMeridians(player, "all");
            HumanGameTestAccess.enterTrueQi(player);
            DebugQi fill = DebugQi.newBuilder().setMode(DebugQiMode.FILL_LUMENS)
                    .setDensity(HumanCultivationNumbers.GAS_DENSITY).build();
            FailureCode failure = HumanDebugHost.debugQi(player, fill);
            if (failure != FailureCode.FAILURE_CODE_UNSPECIFIED) {
                throw new IllegalStateException("对手灌真元失败：" + failure);
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLDEN_SWORD));
            place(test, player, east, south, yaw);
            player.setOnGround(true /* onGround */);
        }

        void cast(GameTestHelper test, String form) {
            // 学会这一式再起式，必须进起手段。
            var service = TechniqueFabric.service();
            var definition = service.registry().findLatest(PREFIX + form).orElseThrow();
            service.learn(player.getUUID(), definition);
            CastRequest request = CastRequest.newBuilder()
                    .setBodyId(player.getStringUUID())
                    .setCastId(UUID.randomUUID().toString())
                    .setTechnique(TechniqueReference.newBuilder()
                            .setId(definition.getId()).setVersion(definition.getVersion()))
                    .build();
            var outcome = service.cast(player.getUUID(), request);
            test.assertTrue(outcome.getPhase() == CastPhase.WARMUP, "对手起式失败 " + form + "：" + outcome);
        }

        String window() {
            // 对手此刻在起手（WINDUP）、收招（RECOVERY）还是都不在（NONE）；没在出式是空串。
            return TechniqueFabric.service().castWindow(player.getUUID())
                    .map(window -> window.window().name()).orElse("");
        }

        @Override
        public void close() {
            // 真实断线：取消施放、释放身体认领。
            if (connection.isConnected()) {
                connection.disconnectFromClient();
            }
        }
    }
}
