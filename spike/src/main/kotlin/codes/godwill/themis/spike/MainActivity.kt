package codes.godwill.themis.spike

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.DateFormat
import java.util.Date

/** Senders the real app will read. Matched case-insensitively. */
private val ALLOWED = listOf("airtelmoney", "absabank", "pesalink", "kenya power")

private const val UNAVAILABLE = -1

data class Report(
    val canRead: Boolean,
    val canReceive: Boolean,
    val perSender: List<Pair<String, Int>>,
    val inboxTotal: Int?,
    val arrivals: Int,
    val lastArrival: Long,
    val installer: String,
)

class MainActivity : ComponentActivity() {

    private var report by mutableStateOf<Report?>(null)

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Screen(
                        report = report,
                        onAsk = {
                            askPermissions.launch(
                                arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
                            )
                        },
                        onRefresh = { refresh() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val canRead = granted(Manifest.permission.READ_SMS)
        val prefs = getSharedPreferences(SmsArrivedReceiver.PREFS, Context.MODE_PRIVATE)
        report = Report(
            canRead = canRead,
            canReceive = granted(Manifest.permission.RECEIVE_SMS),
            perSender = if (canRead) ALLOWED.map { it to countFrom(it) } else emptyList(),
            inboxTotal = if (canRead) countAll() else null,
            arrivals = prefs.getInt(SmsArrivedReceiver.KEY_COUNT, 0),
            lastArrival = prefs.getLong(SmsArrivedReceiver.KEY_LAST, 0L),
            installer = runCatching {
                packageManager.getInstallSourceInfo(packageName).installingPackageName
            }.getOrNull() ?: "no app store (USB or file install)",
        )
    }

    /** Counts inbound messages from one sender. Only the row id is read, never the text. */
    private fun countFrom(sender: String): Int = safeCount(
        "lower(trim(${Telephony.Sms.ADDRESS})) = ?", arrayOf(sender),
    )

    private fun countAll(): Int = safeCount(null, null)

    /** A permission revoked mid-query, or a missing provider, shows as unavailable instead of crashing. */
    private fun safeCount(selection: String?, args: Array<String>?): Int = try {
        contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms._ID), selection, args, null)
            ?.use { it.count } ?: UNAVAILABLE
    } catch (_: RuntimeException) {
        // Covers a permission revoked mid-query and provider errors alike.
        UNAVAILABLE
    }
}

@androidx.compose.runtime.Composable
private fun Screen(report: Report?, onAsk: () -> Unit, onRefresh: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Themis install spike", style = MaterialTheme.typography.headlineSmall)
        Text("Counts only. No message text is read or stored, and this app has no internet access.")
        if (report == null) return@Column

        HorizontalDivider()
        Line("Can read SMS", if (report.canRead) "Yes" else "No")
        Line("Can receive SMS", if (report.canReceive) "Yes" else "No")
        Line("Installed by", report.installer)

        if (!report.canRead || !report.canReceive) {
            Button(onClick = onAsk) { Text("Ask for SMS permission") }
            Text(
                "If nothing happens or the permission is refused: open Settings, Apps, Themis Spike, " +
                    "tap the three dots at the top right, choose Allow restricted settings, then come back."
            )
        }

        if (report.canRead) {
            HorizontalDivider()
            Text("Inbound messages per sender", style = MaterialTheme.typography.titleMedium)
            report.perSender.forEach { (sender, count) -> Line(sender, if (count == UNAVAILABLE) "unavailable" else count.toString()) }
            Line("Whole inbox", if (report.inboxTotal == null || report.inboxTotal == UNAVAILABLE) "unavailable" else report.inboxTotal.toString())
        }

        HorizontalDivider()
        Text("New messages noticed in the background", style = MaterialTheme.typography.titleMedium)
        Text("Counts only messages that arrived while the app was allowed to run. A force-stop or clearing its data resets or pauses this.")
        Line("Count since install", report.arrivals.toString())
        Line(
            "Most recent",
            if (report.lastArrival == 0L) "None yet"
            else DateFormat.getDateTimeInstance().format(Date(report.lastArrival)),
        )
        Button(onClick = onRefresh) { Text("Refresh") }
    }
}

@androidx.compose.runtime.Composable
private fun Line(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
