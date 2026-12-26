package apisecond;

import org.bukkit.plugin.java.JavaPlugin;

/** 여러 플러그인이 같은 것을 바꾸거나 플러그인이 꺼지는 경우를 시험하는 데 사용한다. */
public final class ApiSecond extends JavaPlugin {
}

// Loaded by name only after the same instance has been re-enabled.
final class AfterRestart {}
