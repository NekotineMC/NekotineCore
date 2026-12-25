package fr.nekotine.core.navigation;

/**
 * What the maker of a path knows of one {@link PathMove#PARKOUR} hop.
 *
 * @param charged
 *            how far the body's box must fly, in blocks, as
 *            {@link fr.nekotine.core.navigation.astar.ParkourReach} counts it
 * @param apex
 *            how high above the floor it leaves the arc rises, in blocks: less
 *            than {@code ParkourReach.APEX} under a ceiling
 * @param takeOff
 *            what the body leaves from, one of {@code ParkourReach}'s
 *            {@code TAKE_OFF_} codes
 * @param band
 *            where the body comes down beside the landing's posts, or
 *            {@code null} without posts
 * @param pillar
 *            the wall the hop swings round, or {@code null}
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
	 * A wall as high as the body, in a column between the hop's two ends.
	 *
	 * @param x
	 *            the wall's column, with {@code z}
	 * @param openX
	 *            the column beside it the body passes through, with {@code openZ}
	 */
	public record Pillar(int x, int z, int openX, int openZ) {
	}
}
