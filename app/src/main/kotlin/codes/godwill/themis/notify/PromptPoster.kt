package codes.godwill.themis.notify

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import codes.godwill.themis.MainActivity
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.RIDE_HAILING
import codes.godwill.themis.lock.LockSettingsStore

/**
 * One "what was this for?" notification. Carries the prompt's opaque [token], never the
 * transaction key. Holds a name and an amount, so [toString] hides them.
 */
data class PromptNotification(
    val id: Int,
    val token: String,
    /** Who was paid or who paid, as printed; null when the messages name nobody. */
    val title: String?,
    val amount: Money,
    val suggestions: List<CategoryId>,
    /** Whether the money went out ("KSh 500 to …") or came in ("KSh 500 from …"). */
    val direction: MoneyDirection = MoneyDirection.OUT,
    /** Money to someone never paid before: the prompt asks "Was this a ride?" first ([codes.godwill.themis.core.categories.isNewRecipient]). */
    val ride: Boolean = false,
    /** Whether posting it makes a sound and pops up. */
    val alert: PromptAlert = PromptAlert.FIRST,
    /** A reminder: the same prompt, asked again with a nudge in its words. */
    val reminder: Boolean = false,
) {
    override fun toString(): String = "PromptNotification(id=$id, suggestions=$suggestions)"
}

/** How a prompt's posting sounds. */
enum class PromptAlert {
    /** A new prompt: pops up and sounds once. Updates to it later are silent. */
    FIRST,

    /** A reminder: pops up and sounds again, though it is the same notification. */
    AGAIN,

    /** No sound and no pop-up: a Gentle prompt, or one posted again because the app lock changed. */
    SILENT,
}

/** Posts and removes prompts. The app uses [AndroidPromptPoster]; tests may record instead. */
interface PromptPoster {
    /** True when a posted notification would be shown: the permission is granted and notifications are on. */
    fun canPost(): Boolean

    fun post(notification: PromptNotification)

    fun cancel(ids: Collection<Int>)

    /** Takes away every prompt on show, whatever its id: their tokens no longer stand for anything. */
    fun cancelAllPrompts()

    /** The ids of the prompts on show now, so they can be posted again when the app lock changes. */
    fun shownPromptIds(): List<Int> = emptyList()

    /**
     * The round-up: "[count] payments still need a label", which opens the unlabelled list. [alert]
     * pops it up (the evening round-up); otherwise it is posted or updated silently. [standing]
     * makes it stay in the shade until everything is labelled (Relentless).
     */
    fun postRoundUp(count: Int, alert: Boolean, standing: Boolean) = Unit

    /** True when the round-up is on show. */
    fun roundUpShown(): Boolean = false

    /** The summary that groups two or more prompts in the shade; [count] is how many wait for a label. Silent. */
    fun postGroupSummary(count: Int) = Unit

    /** Takes away the group summary. */
    /** Takes the round-up alone away; the group summary stays. */
    fun cancelRoundUp() = Unit

    fun cancelGroupSummary() = Unit

    /** Takes away the round-up and the group summary: nothing is waiting any more. */
    fun cancelRoundUps() = Unit
}

/**
 * Posts prompts on the "What was this for?" channel.
 *
 * Android shows at most three action buttons on a notification (developer.android.com,
 * "Create a notification", Add action buttons), so a prompt carries the two most likely
 * categories and "Other…", which opens the full picker; tapping the notification opens it too.
 * "Other" itself is never one of the two buttons: "Other…" already leads to every category.
 *
 * Unlocked, a prompt shows who and how much, with the direction ("KSh 500 to JANE EXAMPLE").
 * On the lock screen it shows nothing at all: both the channel's lock-screen visibility and each
 * prompt's visibility are [NotificationCompat.VISIBILITY_SECRET], so not even "a payment to
 * label" appears (the public version is kept only as a stand-in that holds no name and no
 * amount). Each prompt is local only ([NotificationCompat.Builder.setLocalOnly]), so it is never
 * bridged to a watch or another paired device.
 *
 * While the app lock is on and the phone has a screen lock ([redact], see [NotificationPrivacy]),
 * the notification shade of an unlocked phone must not show what the locked app hides: the
 * prompt is then only "A payment to label", with no amount, no name and no category buttons.
 * A tap opens the app behind its lock, and the picker opens once it is unlocked.
 */
class AndroidPromptPoster(context: Context, private val redact: () -> Boolean = { NotificationPrivacy.redact(context) }) : PromptPoster {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    override fun canPost(): Boolean = manager.areNotificationsEnabled() && permitted() &&
        manager.getNotificationChannel(CHANNEL_PROMPTS)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun permitted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun post(notification: PromptNotification) {
        ensureChannels(context)
        if (!permitted()) return
        manager.notify(notification.id, build(notification))
    }

    override fun cancel(ids: Collection<Int>) {
        ids.forEach { manager.cancel(it) }
    }

    override fun cancelAllPrompts() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.activeNotifications.filter { it.notification.channelId == CHANNEL_PROMPTS }.forEach { manager.cancel(it.tag, it.id) }
    }

    override fun shownPromptIds(): List<Int> {
        val system = context.getSystemService(NotificationManager::class.java) ?: return emptyList()
        return system.activeNotifications
            .filter { it.notification.channelId == CHANNEL_PROMPTS && it.tag == null && it.id !in COUNT_IDS }
            .map { it.id }
    }

    override fun postRoundUp(count: Int, alert: Boolean, standing: Boolean) {
        ensureChannels(context)
        if (!permitted() || count <= 0) return
        val n = countNotification(count, ROUND_UP_ID, group = false).setOngoing(standing).setOnlyAlertOnce(!alert).setSilent(!alert)
        manager.notify(ROUND_UP_ID, n.build())
    }

    override fun roundUpShown(): Boolean =
        context.getSystemService(NotificationManager::class.java)?.activeNotifications?.any { it.id == ROUND_UP_ID && it.tag == null } == true

    override fun postGroupSummary(count: Int) {
        ensureChannels(context)
        if (!permitted() || count <= 0) return
        val n = countNotification(count, SUMMARY_ID, group = true)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setSilent(true)
        manager.notify(SUMMARY_ID, n.build())
    }

    override fun cancelGroupSummary() = manager.cancel(SUMMARY_ID)

    override fun cancelRoundUp() = manager.cancel(ROUND_UP_ID)

    override fun cancelRoundUps() {
        manager.cancel(ROUND_UP_ID)
        manager.cancel(SUMMARY_ID)
    }

    /**
     * "3 payments still need a label": a count only, never an amount or a name, so it reads the
     * same with the app lock on. Opens the unlabelled list. Carries the count as the badge number.
     */
    private fun countNotification(count: Int, id: Int, group: Boolean): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            context, requestCode(id, OPEN_SLOT),
            Intent(context, MainActivity::class.java).setAction(ACTION_UNLABELLED).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.resources.getQuantityString(R.plurals.notify_roundup_title, count, count)
        val public = NotificationCompat.Builder(context, CHANNEL_PROMPTS)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(context.getString(R.string.notify_prompt_public_title))
            .setLocalOnly(true)
            .build()
        return NotificationCompat.Builder(context, CHANNEL_PROMPTS)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notify_roundup_text))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setNumber(count)
            .setContentIntent(open)
            .apply { if (group) setGroup(GROUP_PROMPTS) }
    }

    internal fun build(n: PromptNotification): android.app.Notification {
        val public = NotificationCompat.Builder(context, CHANNEL_PROMPTS)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(context.getString(R.string.notify_prompt_public_title))
            .setLocalOnly(true)
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL_PROMPTS)
            .setSmallIcon(SMALL_ICON)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(GROUP_PROMPTS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(n.alert != PromptAlert.AGAIN)
            .setSilent(n.alert == PromptAlert.SILENT)
            .setContentIntent(openPicker(n))
        if (redact()) {
            // The app lock is on: no amount, no name, no buttons (a button would label it unseen).
            return builder.setContentTitle(context.getString(R.string.notify_prompt_public_title)).build()
        }
        // The fact first ("KSh 450 to Example Shop"), then the question.
        builder.setContentTitle(NotificationText.line(context, n))
        if (n.ride) {
            // Someone never paid before: most likely a driver. One tap says so; "No" asks the usual question.
            builder.setContentText(context.getString(if (n.reminder) R.string.notify_ride_reminder else R.string.notify_ride_question))
            builder.addAction(0, context.getString(R.string.notify_ride_yes), answer(n, RIDE_HAILING, 0))
            builder.addAction(0, context.getString(R.string.notify_ride_no), notRide(n))
            return builder.build()
        }
        builder.setContentText(context.getString(if (n.reminder) R.string.notify_prompt_reminder else R.string.notify_prompt_question))
        buttons(n.suggestions).forEachIndexed { i, id ->
            val name = CategoryTree.byId(id)?.name ?: return@forEachIndexed
            builder.addAction(0, name, answer(n, id, i))
        }
        builder.addAction(0, context.getString(R.string.notify_prompt_other), openPicker(n))
        return builder.build()
    }

    private fun answer(n: PromptNotification, category: CategoryId, index: Int): PendingIntent {
        val intent = Intent(context, PromptActionReceiver::class.java)
            .setAction(PromptActionReceiver.ACTION_ANSWER)
            .putExtra(PromptActionReceiver.EXTRA_TOKEN, n.token)
            .putExtra(PromptActionReceiver.EXTRA_CATEGORY, category.value)
            .putExtra(PromptActionReceiver.EXTRA_NOTIFICATION_ID, n.id)
        return PendingIntent.getBroadcast(context, requestCode(n.id, index), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notRide(n: PromptNotification): PendingIntent {
        val intent = Intent(context, PromptActionReceiver::class.java)
            .setAction(PromptActionReceiver.ACTION_NOT_RIDE)
            .putExtra(PromptActionReceiver.EXTRA_TOKEN, n.token)
            .putExtra(PromptActionReceiver.EXTRA_NOTIFICATION_ID, n.id)
        return PendingIntent.getBroadcast(context, requestCode(n.id, NOT_RIDE_SLOT), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun openPicker(n: PromptNotification): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_LABEL)
            .putExtra(EXTRA_LABEL_TOKEN, n.token)
            .putExtra(EXTRA_NOTIFICATION_ID, n.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, requestCode(n.id, OPEN_SLOT), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        /**
         * The payment questions. A new id (it was "prompts") so the channel is created at high
         * importance, which pops prompts up: Android never raises the importance of a channel that
         * exists, and the owner's old settings for it would hold the firmer prompts back. The old
         * channel is deleted ([LEGACY_CHANNEL_PROMPTS]); if the owner had switched it off, the new
         * one starts off too.
         */
        const val CHANNEL_PROMPTS = "payment_questions"
        const val LEGACY_CHANNEL_PROMPTS = "prompts"
        const val CHANNEL_WEEKLY = "weekly_summary"
        const val CHANNEL_DAILY = "daily_update"
        const val CHANNEL_BALANCE = "balance_check"
        const val GROUP_PROMPTS = "codes.godwill.themis.group.PROMPTS"
        const val ACTION_LABEL = "codes.godwill.themis.action.LABEL"
        const val ACTION_INSIGHTS = "codes.godwill.themis.action.INSIGHTS"
        const val ACTION_UNLABELLED = "codes.godwill.themis.action.UNLABELLED"
        const val ACTION_TODAY = "codes.godwill.themis.action.TODAY"
        const val ACTION_BALANCE = "codes.godwill.themis.action.BALANCE"
        const val EXTRA_ACCOUNT = "codes.godwill.themis.extra.ACCOUNT"
        const val EXTRA_LABEL_TOKEN = "codes.godwill.themis.extra.LABEL_TOKEN"
        const val EXTRA_NOTIFICATION_ID = "codes.godwill.themis.extra.NOTIFICATION_ID"
        const val SUGGESTION_BUTTONS = 2
        private const val OPEN_SLOT = 7
        private const val NOT_RIDE_SLOT = 6

        /** The round-up and the group summary: counts, never a payment. Below the weekly summary's id. */
        const val ROUND_UP_ID = Int.MAX_VALUE - 2
        const val SUMMARY_ID = Int.MAX_VALUE - 3
        private val COUNT_IDS = setOf(ROUND_UP_ID, SUMMARY_ID)

        /** The app's monochrome status-bar icon: a white tag on transparent (res/drawable/ic_stat_label.xml). */
        val SMALL_ICON: Int = R.drawable.ic_stat_label

        /** The categories offered as buttons: the likeliest named ones, never "Other" (the "Other…" button covers it). */
        internal fun buttons(suggestions: List<CategoryId>): List<CategoryId> =
            suggestions.filter { it != CategoryTree.OTHER && CategoryTree.byId(it) != null }.take(SUGGESTION_BUTTONS)

        /** Each prompt's pending intents get their own request code, so one never replaces another's extras. */
        internal fun requestCode(id: Int, slot: Int): Int = id * 8 + slot

        /**
         * Creates the channels and deletes the old prompts channel; safe to call again (Android
         * keeps the owner's changes to a channel that exists). Deleting the old channel takes its
         * prompts away; their payments stay on the unlabelled list and the round-up counts them.
         */
        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            // An owner who had switched the old questions off keeps them off: the move raises how
            // firmly Themis asks, never overrides a "no".
            val legacy = manager.getNotificationChannel(LEGACY_CHANNEL_PROMPTS)
            val blocked = legacy?.importance == NotificationManager.IMPORTANCE_NONE && manager.getNotificationChannel(CHANNEL_PROMPTS) == null
            if (legacy != null) manager.deleteNotificationChannel(LEGACY_CHANNEL_PROMPTS)
            val importance = if (blocked) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_HIGH
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_PROMPTS, context.getString(R.string.notify_channel_prompts), importance).apply {
                    description = context.getString(R.string.notify_channel_prompts_description)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                    setShowBadge(true)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_DAILY, context.getString(R.string.notify_channel_daily), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.notify_channel_daily_description)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_BALANCE, context.getString(R.string.notify_channel_balance), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.notify_channel_balance_description)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_WEEKLY, context.getString(R.string.notify_channel_weekly), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.notify_channel_weekly_description)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                },
            )
        }
    }
}

/**
 * Whether notifications must hold back amounts and names: the app lock is on and the phone has a
 * screen lock, which is exactly when the app itself locks ([codes.godwill.themis.lock.LockMachine]).
 * A phone without a keyguard service counts as having no screen lock, as for the lock.
 */
object NotificationPrivacy {
    fun redact(context: Context): Boolean {
        val app = context.applicationContext
        if (!LockSettingsStore.forDevice(app).policy().enabled) return false
        return app.getSystemService(KeyguardManager::class.java)?.isDeviceSecure ?: false
    }
}

/** Plain text for notifications. Locale-free, as on the screens: "KSh 1,250", "USD 12.50". */
object NotificationText {
    /**
     * The prompt's title: "KSh 500 to Jane Example", "KSh 500 from Jane Example", or "KSh 500 paid"
     * / "received" with no name. The name is shown in title case ([displayName]); the stored name
     * is untouched.
     */
    fun line(context: Context, n: PromptNotification): String {
        val amount = amount(n.amount)
        val name = n.title?.trim()?.takeIf { it.isNotEmpty() }?.let(::displayName)
        return when (n.direction) {
            MoneyDirection.OUT -> name?.let { context.getString(R.string.notify_prompt_text_out, amount, it) }
                ?: context.getString(R.string.notify_prompt_text_out_unnamed, amount)
            MoneyDirection.IN -> name?.let { context.getString(R.string.notify_prompt_text_in, amount, it) }
                ?: context.getString(R.string.notify_prompt_text_in_unnamed, amount)
        }
    }

    private const val NBSP = ' '

    fun amount(money: Money): String {
        val minor = money.minorUnits
        val magnitude = if (minor < 0) -minor else minor
        val whole = magnitude / 100
        val cents = (magnitude % 100).toInt()
        val digits = whole.toString()
        val grouped = buildString {
            val first = digits.length % 3
            digits.forEachIndexed { i, c ->
                if (i > 0 && (i - first) % 3 == 0) append(',')
                append(c)
            }
        }
        val prefix = if (money.currency == "KES") "KSh" else money.currency
        val sign = if (minor < 0) "−" else ""
        return sign + prefix + NBSP + grouped + if (cents != 0) "." + cents.toString().padStart(2, '0') else ""
    }
}
