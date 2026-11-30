package fr.nekotine.core.util;

import java.time.Duration;
import org.bukkit.Bukkit;

public class TimeUtil {

	/**
	 * Game time in milliseconds: server ticks times 50, as at 20 TPS. It follows
	 * the server's tick rate ({@code /tick rate}, a lagging server), unlike the
	 * wall clock.
	 *
	 * @return the current tick, in game milliseconds
	 */
	public static long gameMillis() {
		return Bukkit.getCurrentTick() * 50L;
	}

	/**
	 * @param started
	 *            a {@link #gameMillis()} value
	 * @return Le temps de jeu passé en ms depuis started
	 */
	public static long elapsedFromMillis(long started) {
		return gameMillis() - started;
	}

	public static Duration fromSeconds(double seconds) {
		return Duration.ofMillis((long) (seconds * 1000));
	}
}
