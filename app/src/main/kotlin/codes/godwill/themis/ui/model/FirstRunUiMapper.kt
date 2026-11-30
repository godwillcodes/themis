package codes.godwill.themis.ui.model

import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.ui.format.PercentFormat

/** Builds [FirstRunUi] from the core's [FirstRunPlan]. Pure. */
object FirstRunUiMapper {

    /**
     * [idOf] is the data layer's opaque id of a group (a keyed hash, never a name or number), the
     * one its answerGroup takes. A group without one yet is left out; the data layer gives every
     * group of a plan it has emitted an id, so in practice none is.
     */
    fun map(
        plan: FirstRunPlan,
        idOf: (FirstRunGroup) -> String?,
        nameOf: (FirstRunGroup) -> String?,
        /** The suggestions on offer, from the core's; by default every one that is a built-in category. */
        offered: (List<codes.godwill.themis.core.categories.CategoryId>) -> List<CategoryUi> = { Categories.suggestions(it) },
        targetBp: Int = FirstRunUi.TARGET_BP,
    ): FirstRunUi {
        val groups = plan.groups.mapNotNull { g ->
            val id = idOf(g) ?: return@mapNotNull null
            FirstRunGroupUi(
                id = id,
                name = nameOf(g)?.takeIf { it.isNotBlank() },
                isPerson = g.counterparty.kind == CounterpartyKind.PERSON,
                total = LedgerUiMapper.money(g.total),
                count = g.entries.size,
                suggestions = offered(g.suggestions),
            )
        }
        // The groups are biggest first, so coverage only rises with n: the first n that reaches it is the fewest.
        val more = (0..groups.size).firstOrNull { plan.coverageAfter(it) >= targetBp }
        return FirstRunUi(
            groups = groups,
            coveredBp = plan.coverageAfter(0),
            moreToTarget = more,
            reachableBp = plan.coverageAfter(groups.size),
            spending = LedgerUiMapper.money(plan.spending),
            targetBp = targetBp,
        )
    }

    /** The coverage line. Shares are rounded down, so "90%" is only said once it is true. */
    fun copy(ui: FirstRunUi): CoverageCopy {
        val covered = PercentFormat.progress(ui.coveredBp)
        return when {
            ui.reached -> CoverageCopy.Reached(covered)
            ui.moreToTarget != null -> CoverageCopy.Progress(covered, ui.moreToTarget, PercentFormat.progress(ui.targetBp))
            else -> CoverageCopy.Short(covered, PercentFormat.progress(ui.reachableBp))
        }
    }
}
