package org.umamo.geometry.weight

/**
 * A line segment that weights are measured from.  A segment whose ends coincide is a point.
 *
 * @property Double startX The start's x.
 * @property Double startY The start's y.
 * @property Double endX   The end's x.
 * @property Double endY   The end's y.
 */
public class WeightSegment(
	public val startX: Double,
	public val startY: Double,
	public val endX: Double,
	public val endY: Double,
) {
	/**
	 * How far along the segment its nearest point to a position lies.
	 *
	 * @param Double x The position's x.
	 * @param Double y The position's y.
	 * @return Double The share of the way from the start to the end, 0 to 1.
	 */
	internal fun nearestShare(x: Double, y: Double): Double {
		val alongX = endX - startX
		val alongY = endY - startY
		val lengthSquared = alongX * alongX + alongY * alongY

		return if (lengthSquared > 0.0) (((x - startX) * alongX + (y - startY) * alongY) / lengthSquared).coerceIn(0.0, 1.0) else 0.0
	}

	/**
	 * The x of the point a share of the way along the segment.
	 *
	 * @param Double share The share, 0 to 1.
	 * @return Double The point's x.
	 */
	internal fun xAt(share: Double): Double = startX + share * (endX - startX)

	/**
	 * The y of the point a share of the way along the segment.
	 *
	 * @param Double share The share, 0 to 1.
	 * @return Double The point's y.
	 */
	internal fun yAt(share: Double): Double = startY + share * (endY - startY)
}