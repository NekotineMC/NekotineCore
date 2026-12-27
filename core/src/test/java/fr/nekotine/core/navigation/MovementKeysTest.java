package fr.nekotine.core.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MovementKeysTest {

	@Test
	void eachWithSetsItsOwnKeyAndLeavesTheOthers() {
		var none = MovementKeys.NONE;
		assertEquals(new MovementKeys(90f, false, false, false, false, false, false, false), none.withHeading(90f));
		assertEquals(new MovementKeys(null, true, false, false, false, false, false, false), none.withForward(true));
		assertEquals(new MovementKeys(null, false, true, false, false, false, false, false), none.withBackward(true));
		assertEquals(new MovementKeys(null, false, false, true, false, false, false, false), none.withLeft(true));
		assertEquals(new MovementKeys(null, false, false, false, true, false, false, false), none.withRight(true));
		assertEquals(new MovementKeys(null, false, false, false, false, true, false, false), none.withJump(true));
		assertEquals(new MovementKeys(null, false, false, false, false, false, true, false), none.withSneak(true));
		assertEquals(new MovementKeys(null, false, false, false, false, false, false, true), none.withSprint(true));
		var all = new MovementKeys(90f, true, true, true, true, true, true, true);
		assertEquals(all, all.withHeading(90f).withForward(true).withBackward(true).withLeft(true).withRight(true)
				.withJump(true).withSneak(true).withSprint(true));
	}

	@Test
	void aHeadingIsFiniteOrFollowsTheLook() {
		assertThrows(IllegalArgumentException.class, () -> MovementKeys.NONE.withHeading(Float.NaN));
		assertThrows(IllegalArgumentException.class, () -> MovementKeys.NONE.withHeading(Float.NEGATIVE_INFINITY));
		assertNull(MovementKeys.NONE.withHeading(90f).withHeading(null).heading());
	}
}
