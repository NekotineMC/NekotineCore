package fr.nekotine.botstesthost.it;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import fr.xxgoldenbluexx.paperjunitserver.PaperServer;

/**
 * What a task throws on the server's main thread fails the test that ran it.
 */
class PaperServerIT {

	private static void assertReachesCaller(Throwable failure, Executable call) {
		assertSame(failure, assertThrows(Throwable.class, call, () -> failure + " was lost"));
	}

	@SuppressWarnings("unchecked")
	private static <X extends Throwable> void raise(Throwable failure) throws X {
		throw (X) failure;
	}

	@Test
	void whatATaskThrowsReachesTheCaller() {
		for (var failure : List.of(new AssertionError("a check"), new StackOverflowError("an error"),
				new IllegalStateException("unchecked"), new Exception("checked"),
				new CompletionException(new Exception("a cause")), new Throwable("neither"))) {
			assertReachesCaller(failure, () -> PaperServer.onMain(() -> {
				PaperServerIT.<RuntimeException>raise(failure);
				return 1;
			}));
			assertReachesCaller(failure, () -> PaperServer.onMain((Callable<Void>) () -> {
				PaperServerIT.<RuntimeException>raise(failure);
				return null;
			}));
			assertReachesCaller(failure, () -> PaperServer.awaitUntil(() -> {
				PaperServerIT.<RuntimeException>raise(failure);
				return true;
			}, 5));
		}
	}

	/**
	 * The server may tick past the limit between a "no" and the look at the clock:
	 * threads that never rest make this one wait for its turn there.
	 */
	@Test
	void aConditionIsAskedAgainOnceItsTimeIsUp() throws Exception {
		var tested = Thread.currentThread();
		int priority = tested.getPriority();
		var over = new AtomicBoolean();
		tested.setPriority(Thread.MIN_PRIORITY);
		for (int i = 0; i < 2 * Runtime.getRuntime().availableProcessors(); i++) {
			Thread.ofPlatform().daemon().start(() -> {
				while (!over.get()) {
					Thread.onSpinWait();
				}
			});
		}
		try {
			for (int i = 0; i < 50; i++) {
				int limit = Bukkit.getCurrentTick() + 1;
				PaperServer.awaitUntil(() -> Bukkit.getCurrentTick() > limit, 1);
			}
		} finally {
			over.set(true);
			tested.setPriority(priority);
		}
	}

	@Test
	void aTaskReturnsItsValueFromTheMainThread() throws Exception {
		assertTrue(PaperServer.onMain(Bukkit::isPrimaryThread));
		assertNull(PaperServer.onMain(() -> null));
	}
}
