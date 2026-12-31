package com.bonsai.departsync

/**
 * A target is near while the watch is no further than this from the target's
 * entrance, in a straight line.  On streets that is a walk of about 25
 * minutes.
 */
const val NEAR_METRES = 1500.0

/**
 * A dial that the user chose in the chooser stays for this long after the
 * app left the screen, also where its target is not near: the user may be on
 * the way to a stop that is further away.
 */
const val HAND_CHOICE_KEPT_MILLIS = 10 * 60_000L

/** The targets of [targets] that are near for a user at [position]. */
fun targetsNear(targets: List<Target>, position: Position): List<Target> =
    targets.filter { metresBetween(position, it.entrance) <= NEAR_METRES }

/** What the app has selected to show. */
data class Selection(
    /** The targets in the chooser's order. */
    val targets: List<Target>,
    /** The target whose dial is shown, or null: the chooser is shown. */
    val dial: Target?,
    /** The user chose [dial] in the chooser. */
    val byHand: Boolean = false,
    /**
     * The target that the chooser's list opens at: one that the user has
     * just set up.  Null: the list opens at its first stop.
     */
    val listAt: Target? = null,
    /**
     * The user's position that [targets] are in order for.  The chooser
     * shows how far each stop is from it.  Null: the position is not known.
     */
    val position: Position? = null,
) {
    /** The user has tapped [target] in the chooser. */
    fun chosen(target: Target) = copy(dial = target, byHand = true)

    /** The user has gone from the dial to the chooser. */
    fun inChooser() = copy(dial = null, byHand = false)

    /** The user has removed a target, and the app's targets are now [all].  The chooser is shown. */
    fun without(all: List<Target>) = Selection(inTheOrderShown(all), dial = null, position = position)

    /**
     * The user has given [old] a new name, under which it is [renamed], and
     * the app's targets are now [all].  The chooser is shown, with [renamed]
     * at the place of [old].
     */
    fun withRenamed(old: Target, renamed: Target, all: List<Target>) =
        Selection(copy(targets = targets.map { if (it == old) renamed else it }).inTheOrderShown(all), dial = null, position = position)

    /**
     * Some targets have new colours for their lines: [recoloured] holds each
     * of them under the target that it was.  What the app shows stays.
     */
    fun withRecoloured(recoloured: Map<Target, Target>) =
        copy(
            targets = targets.map { recoloured[it] ?: it },
            dial = dial?.let { recoloured[it] ?: it },
            listAt = listAt?.let { recoloured[it] ?: it },
        )

    /** This selection without the colours of its targets' lines; see [Target.withoutColours]. */
    fun withoutColours() =
        copy(targets = targets.map { it.withoutColours() }, dial = dial?.withoutColours(), listAt = listAt?.withoutColours())

    /** [all] in the order of [targets]; a target that [targets] do not hold comes after them. */
    private fun inTheOrderShown(all: List<Target>): List<Target> = targets.filter { it in all } + all.filter { it !in targets }
}

/**
 * The selection for a user at [position]; null stands for a position that is
 * not known.  With one target near, its dial is shown, and so it is when
 * [targets] hold one target in all.  Otherwise the chooser is shown, with
 * the nearest target first, or in the order of [targets] without a position.
 * That holds for no targets as well.
 */
fun selectionAt(targets: List<Target>, position: Position?): Selection = Selection(
    targets = if (position == null) targets else targets.sortedBy { metresBetween(position, it.entrance) },
    dial = targets.singleOrNull() ?: position?.let { targetsNear(targets, it).singleOrNull() },
    position = position,
)

/**
 * The selection after the user has set up [target] with the watch at
 * [position], when the app's targets are [all].  The dial of [target] is
 * shown as one that the user chose.  The chooser lists the targets as for a
 * user at [position], the nearest first, and its list opens at [target]: a
 * target that was set up for another place is then where the chooser has it
 * the next time, and the user sees it there.
 */
fun selectionWithNew(target: Target, all: List<Target>, position: Position): Selection =
    selectionAt(all, position).copy(dial = target, byHand = true, listAt = target)

/**
 * The selection when the app comes back to the screen showing [shown], after
 * [awayMillis] off the screen, with the user at [position].  A dial stays
 * while its target is near: the user may be on the way to the stop.  A dial
 * that the user chose stays for [HAND_CHOICE_KEPT_MILLIS] wherever the user
 * is.  Otherwise the app selects again, and from the chooser it always does.
 * Without a position, [shown] stays.
 */
fun selectionOnReturn(targets: List<Target>, shown: Selection, position: Position?, awayMillis: Long): Selection {
    if (position == null) return shown
    val again = selectionAt(targets, position)
    val dial = shown.dial ?: return again
    val stays = dial in targetsNear(targets, position) || (shown.byHand && awayMillis <= HAND_CHOICE_KEPT_MILLIS)
    // The chooser behind a dial that stays gets the order for the new position.
    return if (stays) again.copy(dial = dial, byHand = shown.byHand) else again
}
