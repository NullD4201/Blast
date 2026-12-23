package blast.gate;

import blast.mixin.MixinControl;
import blast.mixin.MixinRule;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.command.CommandSender;

/** Output of {@code /blast threads} and {@code /blast mixins}. */
public final class GateReport {

    private GateReport() {}

    public static void threads(final CommandSender sender, final String[] args) {
        if (args.length > 1 && args[1].equalsIgnoreCase("reset")) {
            GateOwners.all().forEach(GateOwner::resetStats);
            GateOwners.statsSince = System.nanoTime();
            sender.sendMessage("Blast: 게이트 통계를 초기화했습니다.");
            return;
        }
        final long time = Math.max(1L, System.nanoTime() - GateOwners.statsSince);
        sender.sendMessage(String.format(Locale.ROOT, "Blast: 최근 %d초 동안의 호환 게이트 사용량 (/blast threads reset 으로 초기화)", time / 1_000_000_000L));
        final List<GateOwner> owners = GateOwners.all();
        long total = 0L;
        for (final GateOwner owner : owners) {
            total += owner.heldNanos.sum();
            sender.sendMessage(String.format(
                Locale.ROOT, "%s %s [%s, %s] 점유 %.1f%% (최대 %.1fms), 호출 %d회, 대기 %.1fms, 다른 region 사용 %d회, 게이트 없이 접근 %d회",
                owner, owner.version, owner.parallel() ? "병렬" : "직렬", owner.reason(), 100.0 * owner.heldNanos.sum() / time,
                owner.longestHold.get() / 1.0E6, owner.calls.sum(), owner.waitedNanos.sum() / 1.0E6, owner.borrowedRegions.sum(), owner.escalations.sum()
            ));
        }
        sender.sendMessage(String.format(Locale.ROOT, "합계: 플러그인·모드 %d개, 게이트 점유 %.1f%%", owners.size(), 100.0 * total / time));
    }

    public static void mixins(final CommandSender sender, final String[] args) {
        final Collection<MixinControl.Applied> applied = MixinControl.applied();
        final String mod = args.length > 1 ? args[1] : null;
        if ("check".equals(mod)) {
            check(sender);
            return;
        }
        if (mod == null) {
            final Map<String, int[]> counts = new TreeMap<>();
            for (final MixinControl.Applied mixin : applied) {
                final int[] count = counts.computeIfAbsent(mixin.mod() + " " + mixin.modVersion(), key -> new int[3]);
                ++count[0];
                count[1] += mixin.handlers().size();
                count[2] += mixin.warnings().size();
            }
            sender.sendMessage("Blast: 코드를 삽입한 Mixin (모드별 상세 정보: /blast mixins <모드 id>)");
            counts.forEach((name, count) -> sender.sendMessage(String.format("%s: Mixin %d개, 메서드 %d개, 경고 %d개", name, count[0], count[1], count[2])));
        } else {
            for (final MixinControl.Applied mixin : applied) {
                if (!mixin.mod().equalsIgnoreCase(mod)) {
                    continue;
                }
                sender.sendMessage(mixin.mixin() + " -> " + String.join(", ", mixin.targets()));
                for (final MixinControl.Handler handler : mixin.handlers()) {
                    sender.sendMessage("  @" + handler.kind() + " " + handler.name() + ": " + describe(mixin.mod(), handler));
                }
                mixin.warnings().forEach(warning -> sender.sendMessage("  경고: " + warning));
            }
        }
        for (final MixinRule rule : MixinControl.rules()) {
            if (mod == null || rule.mod().equalsIgnoreCase(mod)) {
                sender.sendMessage(String.format("규칙 (%s): %s%s %s%s", rule.source(), rule.mixin(), rule.handler() == null ? "" : "#" + rule.handler(),
                    rule.action().name().toLowerCase(Locale.ROOT), rule.found() ? "" : " (해당하는 Mixin 이 없거나 아직 로드되지 않음)"));
            }
        }
    }

    /** Loads all classes that Mixins change. Otherwise a Mixin that does not fit fails when its class is first used. */
    private static void check(final CommandSender sender) {
        org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit();
        sender.sendMessage("Blast: 모든 Mixin 의 대상 클래스를 불러왔습니다. 적용하지 못한 Mixin 은 서버 로그에 표시됩니다.");
    }

    private static String describe(final String mod, final MixinControl.Handler handler) {
        return switch (handler.action()) {
            case DISABLE -> "비활성화 (" + handler.source() + ")";
            case SERIALIZE -> "직렬 (" + handler.source() + ")";
            case PARALLEL -> "병렬 (" + handler.source() + ")";
            case AUTO -> {
                final GateOwner owner = GateOwners.mod(mod);
                yield owner != null && owner.parallel() ? "병렬 (" + owner.reason() + ")" : "직렬 (자동)";
            }
        };
    }
}
