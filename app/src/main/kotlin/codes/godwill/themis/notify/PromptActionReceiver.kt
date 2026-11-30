package codes.godwill.themis.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.data.LedgerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A tap on one of a prompt's category buttons. Not exported: only the app's own PendingIntents
 * reach it. The intent carries the prompt's opaque token and a category ID, never a transaction
 * key; a token this database did not make, or a category not in the tree, does nothing.
 */
class PromptActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ANSWER) return
        val token = intent.getStringExtra(EXTRA_TOKEN) ?: return
        val category = intent.getStringExtra(EXTRA_CATEGORY)?.let(CategoryTree::resolve) ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, NO_ID).takeIf { it != NO_ID }
        val repository = (context.applicationContext as? GraphOwner)?.graph?.repository ?: return
        val pending = goAsync()
        scope.launch {
            try {
                answer(repository, token, category.value, notificationId)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_ANSWER = "codes.godwill.themis.action.ANSWER_PROMPT"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_CATEGORY = "category"
        /** The notification the button is on, so a button whose entry is gone can still take it away. */
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        private const val NO_ID = Int.MIN_VALUE

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Records the answer. A person answered from a notification is "ask each time" unless the
         * owner already chose a mode: one tap labels this payment only, so paying the same person
         * for something else later is asked about rather than labelled wrongly. The app's picker
         * offers "always this".
         *
         * A button never stays dead: when the token stands for nothing any more, or its entry is
         * gone (the ledger was rebuilt without it), the notification is taken away instead.
         */
        suspend fun answer(repository: LedgerRepository, token: String, category: String, notificationId: Int? = null): Boolean {
            val id = CategoryTree.resolve(category) ?: return false
            return repository.answerPrompt(token, id, notificationId, personDefault = PersonMode.ASK_EACH_TIME)
        }
    }
}
