package fr.nekotine.core.navigation;

/**
 * What the maker of a path knows of one {@link PathMove#PARKOUR} hop. True of
 * the blocks and the rule the path was searched with, which may have changed
 * since.
 *
 * @param charged
 *            how far the body's box must fly, in blocks, to compare with the
 *            reach of a jump off a floor in
 *            {@link fr.nekotine.core.navigation.astar.ParkourReach}: the whole
 *            distance between the two cells where its line rubs on a wall or on
 *            the ground beside it, and off rungs the same share of that reach
 *            as the leap takes of a rung's shorter one
 * @param apex
 *            how high above the floor it leaves the arc rises, in blocks: less
 *            than {@code ParkourReach.APEX} under a ceiling
 * @param takeOff
 *            what the body leaves from, one of {@code ParkourReach}'s
 *            {@code TAKE_OFF_} codes
 * @param band
 *            where the body comes down beside the landing's posts, on the
 *            take-off's side of them, or {@code null} without posts; across the
 *            longer axis of the hop, x where both are as long
 * @param pillar
 *            a wall beside the hop's line, which the body may have to swing
 *            round, or {@code null}
 */
public record Hop(double charged, double apex, int takeOff, Band band, Pillar pillar) {

	/**
	 * Where the body's centre has room beside posts, in world coordinates.
	 *
	 * @param acrossX
	 *            whether {@code from} and {@code to} are along x, else along z
	 */
	public record Band(boolean acrossX, double from, double to) {
	}

	/**
	 * A wall as high as the body, in the take-off's row along x.
	 *
	 * @param x
	 *            the wall's column, with {@code z}
	 * @param openX
	 *            the column beside it the body passes through, with {@code openZ}
	 */
	public record Pillar(int x, int z, int openX, int openZ) {
	}
}
