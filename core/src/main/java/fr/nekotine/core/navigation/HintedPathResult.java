package fr.nekotine.core.navigation;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;

/**
 * A {@link PathResult} that also tells how each point is reached. Walkers may
 * use the hints but must work without them, on any {@link PathResult}.
 */
public interface HintedPathResult extends PathResult {

	/**
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return how the body reaches that point from the one before it;
	 *         {@link PathMove#START} for index 0
	 * @throws IndexOutOfBoundsException
	 *             if there is no point at that index
	 */
	PathMove getMove(int index);

	/**
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return the hop that reaches that point, or {@code null} where the point is
	 *         not reached by a parkour hop. A path that names a
	 *         {@link PathMove#PARKOUR} hop describes it: {@link PathWalker} refuses
	 *         one that does not
	 */
	default Hop getHop(int index) {
		return null;
	}

	/**
	 * What a parkour hop's flight was charged under {@code ParkourReach}, the
	 * distance its body must carry: {@code 0} where the point is not reached by a
	 * hinted parkour hop, or the path's maker records none. A walker without the
	 * number measures the hop itself, less precisely.
	 *
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return the hop's charged reach, or {@code 0} where nothing is known
	 */
	default double parkourCharged(int index) {
		return 0;
	}

	/**
	 * How far above the floor it left a parkour hop's arc rose, which a ceiling
	 * caps; {@code 0} where the point is not a hinted parkour hop or nothing is
	 * known, as {@link #parkourCharged} explains.
	 *
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return the hop's apex, or {@code 0} where nothing is known
	 */
	default double parkourApex(int index) {
		return 0;
	}

	/**
	 * What a parkour hop left from: one of {@code ParkourReach}'s take-off codes
	 * ({@code TAKE_OFF_BLOCK}, {@code TAKE_OFF_FAR_PLATE}, {@code
	 * TAKE_OFF_NEAR_PLATE} or {@code TAKE_OFF_SIDE_PLATE}), where {@code 0} says a
	 * full block - and so also everything the walker may assume of an unhinted
	 * path: it seams such a hop at its usual {@code GAP_TAKEOFF} past the block's
	 * centre, while the plate of a leaf on the near edge pulls that seam into the
	 * plate's band.
	 *
	 * @param index
	 *            index of a point in {@link #getPoints()}
	 * @return the hop's take-off side code, {@code 0} where nothing is known
	 */
	default int parkourTakeOff(int index) {
		return 0;
	}
}
