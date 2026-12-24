package overridetest;

import com.mojang.serialization.MapCodec;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.TemptGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.ticks.LevelTicks;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 순정 NeoForge 로 컴파일하는 모드. 서버가 매개변수를 추가한 메서드를 원래 형태로 재정의하고, 서버가 그 메서드를 실행하는지 확인한다.
 * 원래 형태의 메서드와 생성자를 호출하는 시험도 있다.
 */
@Mod("overridetest")
public final class OverrideTest {

    private static final List<String> CALLS = new ArrayList<>();
    private static int passed, failed;

    public OverrideTest(final net.neoforged.bus.api.IEventBus modBus) {
        final var items = net.neoforged.neoforge.registries.DeferredRegister.createItems("overridetest");
        items.registerSimpleItem("thing");
        items.register(modBus);
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> event.getDispatcher().register(
            Commands.literal("apitest").then(Commands.argument("server", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(context -> {
                run(context.getSource().getServer().overworld());
                return 1;
            }))));
    }

    interface Body {
        void run() throws Throwable;
    }

    private static void test(final String name, final Body body) {
        CALLS.clear();
        try {
            body.run();
            ++passed;
            System.out.println("APITEST ok   " + name);
        } catch (final Throwable thr) {
            ++failed;
            System.out.println("APITEST FAIL " + name + ": " + thr);
            thr.printStackTrace();
        }
    }

    private static void same(final Object expected, final Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + " but was " + actual);
        }
    }

    private static void calls(final String... expected) {
        same(List.of(expected), CALLS);
    }

    /** 서버가 추가한 형태를 호출한다. 추가된 형태가 없는 순정 NeoForge 에서는 원래 메서드를 호출한다. */
    private static Object server(final Class<?> owner, final String name, final Object self, final Object[] arguments, final Object... additional) throws Throwable {
        final Object[] all = Stream.concat(Arrays.stream(arguments), Arrays.stream(additional)).toArray();
        for (final Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == all.length && fits(method.getParameterTypes(), all)) {
                method.setAccessible(true);
                try {
                    return method.invoke(self, all);
                } catch (final InvocationTargetException ex) {
                    throw ex.getCause();
                }
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + name + Arrays.toString(all));
    }

    private static boolean fits(final Class<?>[] types, final Object[] arguments) {
        for (int i = 0; i < types.length; ++i) {
            if (arguments[i] == null ? types[i].isPrimitive() : !java.lang.invoke.MethodType.methodType(types[i]).wrap().returnType().isInstance(arguments[i])) {
                return false;
            }
        }
        return true;
    }

    /** 매개변수와 반환형이 바뀐 메서드를 재정의하는 엔티티 */
    static class BasePig extends Pig {
        boolean callsSuper = true;

        BasePig(final Level level) {
            super(EntityTypes.PIG, level);
        }

        @Override
        public boolean addEffect(final MobEffectInstance effect, final Entity source) {
            CALLS.add("base addEffect");
            return this.callsSuper && super.addEffect(effect, source);
        }

        @Override
        public void remove(final Entity.RemovalReason reason) {
            CALLS.add("base remove");
            super.remove(reason);
        }

        @Override
        public void push(final double x, final double y, final double z) {
            CALLS.add("base push");
            if (this.callsSuper) {
                super.push(x, y, z);
            }
        }

        @Override
        public void knockback(final double power, final double x, final double z, final DamageSource source, final float damage) {
            CALLS.add("base knockback");
            super.knockback(power, x, z, source, damage);
        }

        @Override
        public void setTarget(final LivingEntity target) {
            CALLS.add("base setTarget");
            if (this.callsSuper) {
                super.setTarget(target);
            }
        }

        @Override
        public void saveWithoutId(final ValueOutput output) {
            CALLS.add("base save");
            super.saveWithoutId(output);
        }

        void handleOwnPortal() {
            this.handlePortal();
        }

        @Override
        protected PathNavigation createNavigation(final Level level) {
            return new GroundPathNavigation(this, level) {
                @Override
                public Path createPath(final BlockPos pos, final int reach) {
                    CALLS.add("path");
                    return super.createPath(pos, reach);
                }
            };
        }
    }

    /** 모드의 클래스를 다시 상속한 클래스 */
    static final class ChildPig extends BasePig {
        ChildPig(final Level level) {
            super(level);
        }

        @Override
        public boolean addEffect(final MobEffectInstance effect, final Entity source) {
            CALLS.add("child addEffect");
            return super.addEffect(effect, source);
        }

        @Override
        public void saveWithoutId(final ValueOutput output) {
            CALLS.add("child save");
            super.saveWithoutId(output);
        }
    }

    /** 원래 형태만 구현한 배치. 서버가 호출하는 형태는 추상 메서드이다. */
    record EveryOther() implements StructurePlacement {
        @Override
        public boolean isStructureChunk(final ChunkGeneratorStructureState state, final int x, final int z) {
            CALLS.add("isStructureChunk");
            return (x & 1) == 0 && this.applyAdditionalChunkRestrictions(x, z, 1L);
        }

        @Override
        public MapCodec<? extends StructurePlacement> codec() {
            return MapCodec.unit(this);
        }
    }

    static final class Spread extends RandomSpreadStructurePlacement {
        Spread() {
            super(1, 0, RandomSpreadType.LINEAR, 1);
        }

        @Override
        public boolean isStructureChunk(final ChunkGeneratorStructureState state, final int x, final int z) {
            CALLS.add("spread isStructureChunk");
            return super.isStructureChunk(state, x, z);
        }

        @Override
        public boolean applyAdditionalChunkRestrictions(final int x, final int z, final long seed) {
            CALLS.add("restrictions");
            return super.applyAdditionalChunkRestrictions(x, z, seed);
        }
    }

    static final class Tempt extends TemptGoal {
        Tempt(final Pig pig) {
            super(pig, 1.0, stack -> true, false);
        }

        void follow(final Player player) {
            this.player = player;
            this.navigateTowards(player);
        }

        @Override
        protected void navigateTowards(final Player player) {
            CALLS.add("navigateTowards");
        }

        Player player() {
            return this.player;
        }
    }

    private static MobEffectInstance speed() {
        return new MobEffectInstance(MobEffects.SPEED, 200);
    }

    private static boolean hasPosition(final TagValueOutput output) {
        return output.buildResult().contains("Pos");
    }

    private static TagValueOutput output(final ServerLevel level) {
        return TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
    }

    private static void run(final ServerLevel level) {
        test("server calls the override", () -> {
            final BasePig pig = new BasePig(level);
            same(true, pig.addEffect(speed())); // final 메서드. 서버의 형태를 호출한다
            calls("base addEffect");
            same(true, pig.hasEffect(MobEffects.SPEED));
        });
        test("override can cancel", () -> {
            final BasePig pig = new BasePig(level);
            pig.callsSuper = false;
            same(false, pig.addEffect(speed()));
            same(false, pig.hasEffect(MobEffects.SPEED));
        });
        test("direct call runs the override once", () -> {
            final BasePig pig = new BasePig(level);
            same(true, pig.addEffect(speed(), null));
            calls("base addEffect");
            same(true, pig.hasEffect(MobEffects.SPEED));
        });
        test("two levels of overrides", () -> {
            final ChildPig pig = new ChildPig(level);
            same(true, pig.addEffect(speed()));
            calls("child addEffect", "base addEffect");
            CALLS.clear();
            same(true, new ChildPig(level).addEffect(speed(), null));
            calls("child addEffect", "base addEffect");
        });
        test("additional arguments are kept", () -> {
            for (final BasePig pig : List.of(new BasePig(level), new ChildPig(level))) {
                final TagValueOutput part = output(level), whole = output(level), direct = output(level);
                server(Entity.class, "saveWithoutId", pig, new Object[]{part}, false, false, false);
                same(false, hasPosition(part));
                server(Entity.class, "saveWithoutId", pig, new Object[]{whole}, true, false, false);
                same(true, hasPosition(whole));
                pig.saveWithoutId(direct);
                same(true, hasPosition(direct));
            }
            calls("base save", "base save", "base save", "child save", "base save", "child save", "base save", "child save", "base save");
        });
        test("remove", () -> {
            final BasePig pig = new BasePig(level);
            pig.discard();
            calls("base remove");
            same(true, pig.isRemoved());
        });
        test("push", () -> {
            final BasePig pig = new BasePig(level), other = new BasePig(level);
            pig.setPos(0.0, 100.0, 0.0);
            other.setPos(0.3, 100.0, 0.3);
            pig.push(other);
            calls("base push", "base push");
            same(true, pig.getDeltaMovement().lengthSqr() > 0.0);
            pig.callsSuper = false;
            pig.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            pig.push(other);
            same(0.0, pig.getDeltaMovement().lengthSqr());
        });
        test("knockback", () -> {
            final BasePig pig = new BasePig(level);
            server(LivingEntity.class, "knockback", pig, new Object[]{1.0, 1.0, 0.0, level.damageSources().generic(), 1.0F}, null,
                Class.forName("io.papermc.paper.event.entity.EntityKnockbackEvent$Cause").getEnumConstants()[0]);
            calls("base knockback");
            same(true, pig.getDeltaMovement().lengthSqr() > 0.0);
        });
        test("return type has changed", () -> {
            final BasePig pig = new BasePig(level), other = new BasePig(level);
            same(true, server(net.minecraft.world.entity.Mob.class, "setTarget", pig, new Object[]{other}, new Object[]{null}));
            calls("base setTarget");
            same(other, pig.getTarget());
            CALLS.clear();
            pig.setTarget(null);
            calls("base setTarget");
            same(null, pig.getTarget());
        });
        test("anonymous class", () -> {
            final BasePig pig = new BasePig(level);
            pig.getNavigation().createPath(BlockPos.ZERO, 1);
            calls("path");
            CALLS.clear();
            server(PathNavigation.class, "createPath", pig.getNavigation(), new Object[]{BlockPos.ZERO}, null, 1);
            calls("path");
        });
        test("structure placement", () -> {
            final EveryOther placement = new EveryOther();
            same(true, server(StructurePlacement.class, "isStructureChunk", placement, new Object[]{null, 2, 0}, new Object[]{null}));
            same(false, server(StructurePlacement.class, "isStructureChunk", placement, new Object[]{null, 1, 0}, new Object[]{null}));
            calls("isStructureChunk", "isStructureChunk");
        });
        test("structure placement with super", () -> {
            final var sets = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
            final ChunkGeneratorStructureState state = ChunkGeneratorStructureState.createForNormal(
                level.getChunkSource().randomState(), 1L, new net.minecraft.world.level.ChunkPos(0, 0), level.getChunkSource().getGenerator().getBiomeSource(), sets);
            same(true, server(StructurePlacement.class, "isStructureChunk", new Spread(), new Object[]{state, 3, 4}, new Object[]{null}));
            calls("spread isStructureChunk", "restrictions");
        });
        test("chunk generator", () -> {
            final FlatLevelSource generator = new FlatLevelSource(((FlatLevelSource) level.getChunkSource().getGenerator()).settings()) {
                @Override
                public ChunkGeneratorStructureState createState(final HolderLookup<StructureSet> sets, final RandomState random, final long seed) {
                    CALLS.add("createState");
                    return super.createState(sets, random, seed);
                }
            };
            final var sets = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
            same(true, generator.createState(sets, level.getChunkSource().randomState(), 1L) != null);
            calls("createState");
            CALLS.clear();
            final Object config = level.getClass().getField("spigotConfig").get(level);
            same(true, server(net.minecraft.world.level.chunk.ChunkGenerator.class, "createState", generator,
                new Object[]{sets, level.getChunkSource().randomState(), 1L}, config) != null);
            calls("createState");
        });
        test("goals", () -> {
            final BasePig pig = new BasePig(level);
            final Tempt goal = new Tempt(pig);
            same(java.util.EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK), goal.getFlags());
            goal.follow(null);
            calls("navigateTowards");
            same(null, goal.player());
        });
        test("vanilla constructors", () -> {
            new LevelTicks<net.minecraft.world.level.block.Block>(pos -> true);
            for (final Class<?> type : List.of(net.minecraft.server.level.ServerEntity.class, net.minecraft.server.rcon.RconConsoleSource.class)) {
                same(true, Arrays.stream(type.getConstructors()).mapToInt(Constructor::getParameterCount).min().orElse(0) <= 5);
            }
        });
        test("fields of the region", () -> {
            final BlockPos pos = new BlockPos(4, 90, 4);
            level.captureBlockSnapshots = true;
            try {
                same(true, level.captureBlockSnapshots);
                level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                same(1, level.capturedBlockSnapshots.size());
            } finally {
                level.captureBlockSnapshots = false;
            }
            final var snapshot = level.capturedBlockSnapshots.get(0);
            level.capturedBlockSnapshots.clear();
            level.restoringBlockSnapshots = true;
            snapshot.restore();
            level.restoringBlockSnapshots = false;
            same(true, level.getBlockState(pos).isAir());
        });
        test("restored methods", () -> {
            final var players = level.getServer().getPlayerList();
            same(null, players.canPlayerLogin(new java.net.InetSocketAddress("127.0.0.1", 1), new net.minecraft.server.players.NameAndId(new java.util.UUID(1L, 2L), "Nobody")));
            same(java.util.EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK), new net.minecraft.world.entity.ai.goal.WrappedGoal(1, new Tempt(new BasePig(level))).getFlags());
            net.minecraft.server.level.ChunkMap.getChunkDataFixContextTag(Level.OVERWORLD, java.util.Optional.empty());
            final BasePig pig = new BasePig(level);
            pig.handleOwnPortal();
            final var stand = new net.minecraft.world.entity.decoration.ArmorStand(level, 4.0, 90.0, 4.0);
            stand.kill(level);
            same(true, stand.isRemoved());
        });
        test("enums of Bukkit with content of mods", () -> {
            // JIT 가 static final 배열을 상수로 바꾸면 values() 에 나중에 추가한 상수가 빠진다
            for (final Class<?> type : List.of(org.bukkit.Material.class, org.bukkit.Particle.class, org.bukkit.Statistic.class, org.bukkit.World.Environment.class,
                org.bukkit.entity.EntityType.class, org.bukkit.entity.Pose.class, org.bukkit.entity.SpawnCategory.class, org.bukkit.event.inventory.InventoryType.class, org.bukkit.potion.PotionType.class)) {
                same(type + " false", type + " " + java.lang.reflect.Modifier.isFinal(type.getDeclaredField("$VALUES").getModifiers()));
            }
            final var material = org.bukkit.Material.getMaterial("OVERRIDETEST_THING");
            same(material, org.bukkit.Material.values()[material.ordinal()]);
            // 플러그인이 호출하는 Material.values() 와 ordinal(). switch 문이 이 둘로 배열을 만든다
            final var values = org.bukkit.craftbukkit.util.CraftLegacy.modern_values();
            same(true, Arrays.asList(values).contains(material));
            for (int i = 0; i < values.length; ++i) {
                same(i, org.bukkit.craftbukkit.util.CraftLegacy.modern_ordinal(values[i]));
            }
            for (final Method method : org.bukkit.Material.class.getMethods()) {
                if (method.getParameterCount() == 0 && !Modifier.isStatic(method.getModifiers()) && (method.getName().startsWith("is") || method.getName().startsWith("get"))) {
                    try {
                        method.invoke(material);
                    } catch (final InvocationTargetException ex) {
                        same(method + " no index error", method + (ex.getCause() instanceof IndexOutOfBoundsException ? " " + ex.getCause() : " no index error"));
                    }
                }
            }
        });
        System.out.println("APITEST DONE passed " + passed + ", failed " + failed);
        passed = failed = 0;
    }
}
