package app.lawnchair.foldmotion

/**
 * What a widget or the Glance really draws, for the unfold's neighbour and overlap checks
 * (pure, see UnfoldContentTest).
 *
 * An app widget's host view, the Glance and its empty slot on the page all fill their cells, so
 * their bounds touch the next row at rest (gap 0) and any turn or scale counted as an overlap
 * (build 273: "overlapping at t=0: icon[1]/icon[2] 56.5 px", icon[1] being the Glance slot, an
 * empty View the full width of the page). Their content is the union of the views inside that
 * draw something: a child with a background or that is not a group is taken whole; a group
 * without one is looked into, [MAX_DEPTH] levels deep.
 */
object UnfoldContent {

    /** How many levels of groups without a background are looked into. */
    const val MAX_DEPTH = 4

    /**
     * One view: its bounds in its parent's coordinates, whether it is shown, whether it draws
     * anything of its own (a background, or a leaf view), and its children (a group).
     */
    class Node(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val visible: Boolean = true,
        val drawsItself: Boolean = false,
        val children: List<Node> = emptyList(),
    ) {
        val isGroup: Boolean get() = children.isNotEmpty()
    }

    /**
     * The union of what [root]'s children draw, in [root]'s own coordinates, clipped to its size;
     * null when nothing inside draws (an empty slot) or [root] draws itself as a whole.
     */
    fun drawnBounds(root: Node): FloatArray? {
        if (root.drawsItself || !root.isGroup) return null
        val out = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        collect(root, 0f, 0f, 0, out)
        if (out[0] > out[2] || out[1] > out[3]) return null
        val w = root.right - root.left
        val h = root.bottom - root.top
        out[0] = out[0].coerceIn(0f, w)
        out[1] = out[1].coerceIn(0f, h)
        out[2] = out[2].coerceIn(out[0], w)
        out[3] = out[3].coerceIn(out[1], h)
        if (out[2] - out[0] <= 0f || out[3] - out[1] <= 0f) return null
        return out
    }

    private fun collect(group: Node, ox: Float, oy: Float, depth: Int, out: FloatArray) {
        for (c in group.children) {
            if (!c.visible || c.right <= c.left || c.bottom <= c.top) continue
            val l = ox + c.left
            val t = oy + c.top
            if (c.drawsItself || !c.isGroup || depth + 1 >= MAX_DEPTH) {
                out[0] = minOf(out[0], l)
                out[1] = minOf(out[1], t)
                out[2] = maxOf(out[2], ox + c.right)
                out[3] = maxOf(out[3], oy + c.bottom)
            } else {
                collect(c, l, t, depth + 1, out)
            }
        }
    }

    /**
     * [inner] (bounds in a view of [fromW]×[fromH]) mapped onto a view of [toW]×[toH] by
     * proportion: the Glance drawn in its overlay has its slot's size, give or take a pixel.
     */
    fun scaled(inner: FloatArray, fromW: Float, fromH: Float, toW: Float, toH: Float): FloatArray {
        val sx = if (fromW > 0f) toW / fromW else 1f
        val sy = if (fromH > 0f) toH / fromH else 1f
        return floatArrayOf(inner[0] * sx, inner[1] * sy, inner[2] * sx, inner[3] * sy)
    }
}
