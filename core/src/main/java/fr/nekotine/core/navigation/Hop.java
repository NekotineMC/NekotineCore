package fr.nekotine.core.navigation;

/**
 * What the maker of a path knows of one {@link PathMove#PARKOUR} hop. True of
 * the blocks and the rule the path was searched with, which may have changed
 * since.
 *
 * <p>
 * Another maker of paths fills it in with
 * {@link fr.nekotine.core.navigation.physics.ParkourReach}, whose law
 * {@link PathWalker} judges it by.
 *
 * @param charged
 *            how far the body's box must fly, in blocks, to compare with the
 *            reach of a jump off a floor in
 *            {@link fr.nekotine.core.navigation.physics.ParkourReach}: the
 *            whole distance between the two cells where its line rubs on a wall
 *            or on the ground beside it, and off rungs the same share of that
 *            reach as the leap takes of a rung's shorter one; more than 0
 * @param apex
 *            how high above the floor it leaves the arc rises, in blocks: less
 *            than {@code ParkourReach.APEX} under a ceiling, and more than 0
 * @param takeOff
 *            what the body leaves from, one of {@code ParkourReach}'s
 *            {@code TAKE_OFF_} codes
 * @param band
 *            where the body comes down beside the landing's posts, on the
 *            take-off's side of them, across the longer axis of the hop, x
 *            where both are as long; {@code null} without posts only: a landing
 *            with a fence, a wall or a pane in its cell needs one, or the body
 *            flies at the middle of the cell
 * @param pillar
 *            a wall beside the hop's line, which the body may have to swing
 *            round, or {@code null}
 */
public record Hop(double charged, double apex, int takeOff, Band band, Pillar pillar) {

	/**
	 * @throws IllegalArgumentException
	 *             if {@code charged} or {@code apex} is not more than 0
	 */
	public Hop {
		if (!(charged > 0) || !(apex > 0)) {
			throw new IllegalArgumentException(
					"a hop flies and rises more than 0 blocks, got " + charged + " and " + apex);
		}
	}

	/**
	 * A stretch the body's centre keeps to along one axis, in world coordinates. A
	 * hop's is the room beside its landing's posts for a normal player's width:
	 * {@link PathWalker} moves it for another body's.
	 *
	 * @param acrossX
	 *            whether {@code from} and {@code to} are along x, else along z
	 */
	public record Band(boolean acrossX, double from, double to) {
	}

	/**
	 * A wall as high as the body, in the take-off's row along x or in its file
	 * along z. {@link PathFinder}s of this library name none in the file: their
	 * bodies were measured jumping onto it.
	 *
	 * @param x
	 *            the wall's column, with {@code z}
	 * @param openX
	 *            the column the body passes through, with {@code openZ}: the next
	 *            one across z from a wall in the row, across x from one in the
	 *            file, on the landing's side
	 */
	public record Pillar(int x, int z, int openX, int openZ) {

		/** Whether it stands in the take-off's row, else in its file. */
		public boolean inRow() {
			return x == openX;
		}
	}
}
