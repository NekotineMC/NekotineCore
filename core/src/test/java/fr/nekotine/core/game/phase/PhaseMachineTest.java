package fr.nekotine.core.game.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The running flag and phase order of {@link PhaseMachine}, with no server. */
class PhaseMachineTest {

	private static final List<String> log = new ArrayList<>();

	/** Logs its setup and teardown under its simple class name. */
	private abstract static class Logged<P> extends Phase<P> {
		Logged(IPhaseMachine machine) {
			super(machine);
		}

		@Override
		protected void handleSetup(Object inputData) {
			log.add("setup " + getClass().getSimpleName());
		}

		@Override
		protected void handleTearDown() {
			log.add("teardown " + getClass().getSimpleName());
		}
	}

	/** Parent of both phases, built by the machine through this constructor. */
	public static class Root extends Logged<Void> {
		public Root(IPhaseMachine machine) {
			super(machine);
		}

		@Override
		public Class<Void> getParentType() {
			return Void.class;
		}
	}

	public static class First extends Logged<Root> {
		public First(IPhaseMachine machine) {
			super(machine);
		}

		@Override
		public Class<Root> getParentType() {
			return Root.class;
		}
	}

	public static class Second extends Logged<Root> {
		public Second(IPhaseMachine machine) {
			super(machine);
		}

		@Override
		public Class<Root> getParentType() {
			return Root.class;
		}
	}

	private static PhaseMachine machine() {
		log.clear();
		var machine = new PhaseMachine();
		machine.registerPhase(First.class, First::new);
		machine.registerPhase(Second.class, Second::new);
		return machine;
	}

	@Test
	void firstGoToStartsTheMachine() {
		var machine = machine();
		assertFalse(machine.isRunning());
		machine.goTo(First.class, null);
		assertTrue(machine.isRunning());
		assertNotNull(machine.getPhase(First.class));
		assertEquals(List.of("setup Root", "setup First"), log);
	}

	@Test
	void endTearsDownTheFirstPhaseAndItsParent() {
		var machine = machine();
		machine.goTo(First.class, null);
		machine.end();
		assertFalse(machine.isRunning());
		assertEquals(List.of("setup Root", "setup First", "teardown First", "teardown Root"), log);
	}

	@Test
	void completingTheFirstPhaseMovesToTheNext() {
		var machine = machine();
		machine.goTo(First.class, null);
		machine.getPhase(First.class).complete();
		assertTrue(machine.isRunning());
		assertNotNull(machine.getPhase(Second.class));
		assertEquals(List.of("setup Root", "setup First", "teardown First", "setup Second"), log);
	}

	@Test
	void aLoopingMachineWrapsFromTheLastPhaseToTheFirst() {
		var machine = machine();
		machine.setLooping(true);
		machine.goTo(Second.class, null);
		machine.getPhase(Second.class).complete();
		assertTrue(machine.isRunning());
		assertNotNull(machine.getPhase(First.class));
		assertEquals(List.of("setup Root", "setup Second", "teardown Second", "setup First"), log);
	}

	@Test
	void aMachineRestartsAfterEnd() {
		var machine = machine();
		machine.goTo(Second.class, null);
		machine.end();
		machine.goTo(First.class, null);
		assertTrue(machine.isRunning());
		machine.getPhase(First.class).complete();
		assertNotNull(machine.getPhase(Second.class));
	}

	@Test
	void completingAPhaseEnteredOutOfOrderFollowsTheRegisteredOrder() {
		var machine = machine();
		machine.goTo(Second.class, null);
		machine.getPhase(Second.class).complete();
		// Second is last and the machine does not loop: it ends
		assertFalse(machine.isRunning());
		assertEquals(List.of("setup Root", "setup Second", "teardown Second", "teardown Root"), log);
	}
}
