package codes.godwill.themis.data

import codes.godwill.themis.core.TransactionKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a notification asked the app to go. The screens show it, then call [DeepLinks.consume]. */
sealed interface DeepLink {
    /** Open the category picker for [key] ("Other…" on a prompt, or a tap on its body). */
    data class Label(val key: TransactionKey) : DeepLink {
        override fun toString(): String = "DeepLink.Label(hidden)"
    }

    /** Open the insights screen (the weekly summary). */
    data object Insights : DeepLink

    /** Open the AI digest page (a morning summary; the connected build only). */
    data object Digest : DeepLink

    /** Open the payments waiting for a label (the round-up). */
    data object Unlabelled : DeepLink

    /** Open today's payments (the daily update). */
    data object Today : DeepLink

    /** Open the month of a past [date] on the month tab (a daily update about yesterday). */
    data class Day(val date: java.time.LocalDate) : DeepLink

    /** Open [account]'s balance, asking for the right figure ("Not quite" on a balance check). */
    data class Balance(val account: codes.godwill.themis.core.Provider) : DeepLink

    /** Open Ask Themis (the daily coach's reading; the connected build only). */
    data object Chat : DeepLink
}

/**
 * The one pending deep link of the process. MainActivity sets it from the intent that started or
 * resumed it, after resolving a prompt's opaque token to its entry; the screens read [pending].
 */
class DeepLinks {
    private val state = MutableStateFlow<DeepLink?>(null)

    val pending: StateFlow<DeepLink?> = state.asStateFlow()

    fun open(link: DeepLink) {
        state.value = link
    }

    /** The screens handled [link]; a newer link set meanwhile is kept. */
    fun consume(link: DeepLink) {
        state.compareAndSet(link, null)
    }
}
