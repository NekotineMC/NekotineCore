package fr.nekotine.botstesthost.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.core.bot.internal.BotBody;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.commands.Commands;
import org.junit.jupiter.api.Test;

/**
 * A bot waits for the server's command tree builds before it quits:
 * {@link BotBody#awaitCommandTrees()} returns once every build queued before
 * the call has finished. Deleted with that workaround once FastAsyncWorldEdit
 * ships https://github.com/IntellectualSites/FastAsyncWorldEdit/pull/3660.
 */
class BotCommandTreesIT {

	/** How long the slow tasks hold the pool, in milliseconds. */
	private static final long HOLD_MS = 200;

	@Test
	void anIdlePoolIsDoneAtOnce() throws Exception {
		assertTrue(PaperServer.onMain(BotBody::awaitCommandTrees), "an idle pool timed out");
	}

	@Test
	void itReturnsOnlyOnceEveryEarlierTaskFinished() throws Exception {
		var pool = (ThreadPoolExecutor) Commands.COMMAND_SENDING_POOL;
		int threads = pool.getCorePoolSize();
		var release = new CountDownLatch(1);
		var done = new AtomicInteger();
		var result = PaperServer.onMain(() -> {
			// A slow task on every core thread, queued before the call, as builds are
			for (int i = 0; i < threads; i++) {
				pool.execute(() -> {
					try {
						release.await();
						done.incrementAndGet();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
			}
			var releaser = new Thread(() -> {
				try {
					Thread.sleep(HOLD_MS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} finally {
					release.countDown();
				}
			});
			releaser.start();
			boolean finished = BotBody.awaitCommandTrees();
			return new int[]{finished ? 1 : 0, done.get()};
		});
		assertEquals(1, result[0], "the builds did not finish in time");
		assertEquals(threads, result[1], "returned before the earlier tasks finished");
	}
}
