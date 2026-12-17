package dev.kizuna.meridian.piglinsword;

import static dev.kizuna.meridian.piglinsword.PiglinSwordTwistBench.*;

import dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope;
import dev.kizuna.meridian.technique.fabric.world.TechniqueStatusBenefits;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWeaponHeat;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Hand;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HeldItems;
import dev.kizuna.meridian.technique.server.TechniqueEffectEvent;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/**
 * 第③批（TWIST-WIRING）：流金剑五式写了却没生效的式效果，逐式各一条。
 * 目录里那一下原样交给世界执行器打，核落点、截击、拉开、接续、加重真的发生；
 * 数据由 handoff/twist-wiring/apply_batch3.py 写进目录。主线目录上跑，这几条全红。
 */
public final class PiglinSwordTwistGameTest {
    private static final int TIMEOUT = 120;
    /** 对手出的式：缠绕起手 350 毫秒、收招到 1000 毫秒。 */
    private static final String OPPONENT_FORM = "wind_around";
    /** 对手起式后隔这么多刻打：3 刻（150 毫秒）在起手里，12 刻（600 毫秒）在收招里。 */
    private static final int IN_WINDUP = 3;
    private static final int IN_RECOVERY = 12;
    /** 拉开：打完看这么多刻，施放者退停了再量。 */
    private static final int SLIDE_TICKS = 20;
    private static final double MOVED = 0.2;
    /** 臂伤：报给接续的臂能力，远低于完好的 1。 */
    private static final double HURT_ARM = 0.3;
    private static final Set<UUID> HURT_ARMS = ConcurrentHashMap.newKeySet();
    /** 流金：剑身烧软了才泼得出去。 */
    private static final String MOLTEN = PREFIX + "molten";
    private static final String CAKED = PREFIX + "gold_caked";
    private static boolean listeningArms;

    @GameTest(maxTicks = TIMEOUT)
    public void windAroundLandsOnTheWeaponArm(GameTestHelper test) {
        // 落点：剑尖绕过盾面，平视这一下落在手臂。
        listenLandings();
        floor(test);
        Mob actor = actor(test, 0);
        Mob target = target(test, 0);
        level(actor, target);
        float before = target.getHealth();
        strike(actor, target, "wind_around", "wind_around");
        test.assertTrue(target.getHealth() < before, "这一下没打中，测不出落点");
        test.assertTrue("arms".equals(landed(target)), "落点：平视这一下落在 " + landed(target) + "，目录写的是 arms");
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void quiverInterceptsAWindUp(GameTestHelper test) {
        // 截击：对手正在起手时抖剑点中，它那一式当场断掉、响截击声。
        floor(test);
        Mob actor = actor(test, 0);
        Opponent opponent = new Opponent(test, 0, APART, FACING_SOUTH);
        opponent.cast(test, OPPONENT_FORM);
        test.runAfterDelay(IN_WINDUP, () -> {
            try (opponent) {
                test.assertTrue("WINDUP".equals(opponent.window()), "对手此刻不在起手里：" + opponent.window());
                var heard = heard(opponent.player, () -> strike(actor, opponent.player, "quiver", "quiver_1"));
                test.assertTrue(heard.contains("intercept"), "截击：起手里点中，没响截击声 " + heard);
                test.assertTrue(opponent.window().isEmpty(), "截击：对手那一式没断 " + opponent.window());
                test.succeed();
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void springBackCarriesTheCasterBack(GameTestHelper test) {
        // 拉开：剑刃弹回时施放者自己往后退开。
        floor(test);
        Mob actor = actor(test, 0);
        actor.setNoAi(false /* noAi */);
        Mob target = target(test, 0);
        Vec3 start = actor.position();
        float before = target.getHealth();
        var heard = heard(actor, () -> strike(actor, target, "spring_back", "spring_back"));
        test.assertTrue(target.getHealth() < before, "这一下没打中，测不出拉开");
        test.assertTrue(heard.contains("retreat"), "拉开：没响退步声 " + heard);
        test.startSequence().thenIdle(SLIDE_TICKS).thenExecute(() -> {
            double was = flat(start, target.position());
            double now = flat(actor.position(), target.position());
            test.assertTrue(now > was + MOVED, "拉开：施放者没退开 " + was + " → " + now);
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void coilStaggersAnOpponentWithAHurtArm(GameTestHelper test) {
        // 接续：同一个对手先后两下。手臂完好时缠剑这一下接续不成立；报了臂伤以后再来一下，接续成立、写了硬直。
        // 缠上那一段不在这里测（见 strike 的 unbound），只测抽回这一下的接续。
        listenArms();
        floor(test);
        Mob actor = actor(test, 0);
        Opponent opponent = new Opponent(test, 0, APART, FACING_NORTH);
        var held = new ConcurrentHashMap<UUID, Long>();
        try (opponent; var ignored = TechniqueExploitScope.listen(
                (entity, exploit) -> held.put(entity.getUUID(), (long) exploit.getStaggerMillis()))) {
            var player = opponent.player;
            float before = player.getHealth();
            strike(actor, player, "coil", "coil", true /* unbound */);
            test.assertTrue(player.getHealth() < before, "缠剑这一下没打中，测不出接续");
            test.assertTrue(!held.containsKey(player.getUUID()), "接续：手臂完好也成立了");
            HURT_ARMS.add(player.getUUID());
            player.invulnerableTime = 0;
            strike(actor, player, "coil", "coil", true /* unbound */);
            test.assertTrue(held.containsKey(player.getUUID()), "接续：对手手臂已伤，缠剑的接续没成立");
            test.assertTrue(held.get(player.getUUID()) > 0, "接续：成立了但没写硬直");
            test.succeed();
        } finally {
            HURT_ARMS.remove(opponent.player.getUUID());
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void goldSplashPunishesARecovery(GameTestHelper test) {
        // 加重：对手出完那一下正在收招，金水泼中响一声闷重的。
        floor(test);
        Mob actor = actor(test, 0);
        Opponent opponent = new Opponent(test, 0, APART, FACING_SOUTH);
        opponent.cast(test, OPPONENT_FORM);
        test.runAfterDelay(IN_RECOVERY, () -> {
            try (opponent) {
                test.assertTrue("RECOVERY".equals(opponent.window()), "对手此刻不在收招里：" + opponent.window());
                // 金泼要先运气烧软手里这把剑：走流金那一下的正式入口，把流金绑到主手的金剑上
                // （只给人挂流金状态不算，泼金认的是绑在那把剑上的热度）。
                EffectIntent heat = EffectIntent.newBuilder().setSelectedHand(Hand.MAIN_HAND)
                        .setStatusBenefit(TechniqueStatusBenefits.get(MOLTEN).benefit()).build();
                test.assertTrue(TechniqueWeaponHeat.apply(test.getLevel().getServer(), new TechniqueEffectEvent(
                        actor.getUUID(), heat, HeldItems.getDefaultInstance())).accepted(), "金剑没烧软");
                // 对手出式可能带步子：出手前按它此刻站的地方，重新摆到它身后。
                var player = opponent.player;
                actor.snapTo(player.getX(), player.getY(), player.getZ() - APART, FACING_SOUTH, 0);
                actor.setYHeadRot(FACING_SOUTH);
                player.invulnerableTime = 0;
                // 泼金直接扣身体、不走原版受伤，血量这一刻看不出；照主线金泼用例看挂没挂金、记没记到伤。
                var hits = PiglinSwordGameTest.watchDamage(player);
                var heard = heard(player, () -> strike(actor, player, "gold_splash", "gold_splash"));
                boolean caked = player.hasEffect(TechniqueStatusBenefits.get(CAKED).effect());
                test.assertTrue(caked, "金泼没泼中对手（剑" + (actor.getMainHandItem().isEmpty() ? "已泼出" : "还在手上，没出手")
                        + "，记到伤 " + hits.size() + " 记）");
                test.assertTrue(heard.contains("punish"), "加重：收招里泼中，没响加重声 " + heard);
                test.succeed();
            }
        });
    }

    private static void listenArms() {
        // 名单里的人报臂伤，别人不报；只登记一次。
        if (!listeningArms) {
            listeningArms = true;
            TechniqueExploitScope.ARM_CAPABILITY.register(entity ->
                    HURT_ARMS.contains(entity.getUUID()) ? OptionalDouble.of(HURT_ARM) : OptionalDouble.empty());
        }
    }
}
