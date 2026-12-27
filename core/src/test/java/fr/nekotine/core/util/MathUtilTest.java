package fr.nekotine.core.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MathUtilTest {

	@Test
	void yawCountsAsMinecraftDoes() {
		// assertEquals tells -0.0 from 0.0
		assertEquals(0f, MathUtil.yaw(0, 1), "south");
		assertEquals(90f, MathUtil.yaw(-2, 0), "west");
		assertEquals(-90f, MathUtil.yaw(2, 0), "east");
		assertEquals(-180f, MathUtil.yaw(0, -1), "north");
		assertEquals(-45f, MathUtil.yaw(3, 3), "south-east");
	}

	@Test
	void pitchCountsAsMinecraftDoes() {
		assertEquals(0f, MathUtil.pitch(0, 4), "level");
		assertEquals(-45f, MathUtil.pitch(2, 2), "up");
		assertEquals(45f, MathUtil.pitch(-2, 2), "down");
		assertEquals(90f, MathUtil.pitch(-100, 0), 1e-3f, "straight down");
	}
}
