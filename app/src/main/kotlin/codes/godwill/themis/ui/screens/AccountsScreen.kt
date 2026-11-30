package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.theme.Spacing

/** What a valid answer looks like. The engine needs at least three digits of an ending and nine of a number. */
internal object AccountsInput {
    fun absaValid(text: String): Boolean = text.isEmpty() || text.length in 3..6
    fun airtelValid(text: String): Boolean = text.isEmpty() || text.count { it.isDigit() } in 9..12
    /** Asked the first time, at least one is needed (else it is a skip). Edited later, both may be cleared. */
    fun canSave(absa: String, airtel: String, isEdit: Boolean = false): Boolean =
        (isEdit || absa.isNotEmpty() || airtel.isNotEmpty()) && absaValid(absa) && airtelValid(airtel)
}

/**
 * Asked once, after SMS access: the owner's Absa account ending and Airtel Money number, so a
 * move between their own accounts is not counted as spending. Both optional; skipping is one tap.
 * Opened again from the month screen ([AccountsPromptUi.isEdit]) it is prefilled, [onSkip]
 * cancels, and saving recounts the ledger with the new accounts.
 */
@Composable
fun AccountsScreen(
    state: AccountsPromptUi,
    onSave: (absaEnding: String, airtelNumber: String) -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    var absa by rememberSaveable(state.isEdit) { mutableStateOf(state.absaEnding) }
    var airtel by rememberSaveable(state.isEdit) { mutableStateOf(state.airtelNumber) }
    Box(modifier.fillMaxSize().padding(contentPadding).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = Spacing.maxContentWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.x3, vertical = Spacing.x4),
        ) {
            Text(
                stringResource(if (state.isEdit) R.string.accounts_edit_title else R.string.accounts_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(if (state.isEdit) R.string.accounts_edit_body else R.string.accounts_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x3))
            OutlinedTextField(
                value = absa,
                onValueChange = { v -> absa = v.filter { it.isDigit() }.take(6) },
                label = { Text(stringResource(R.string.accounts_absa_label)) },
                supportingText = { Text(stringResource(R.string.accounts_absa_hint)) },
                isError = !AccountsInput.absaValid(absa),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.x1))
            OutlinedTextField(
                value = airtel,
                onValueChange = { v -> airtel = v.filter { it.isDigit() || it == ' ' || it == '+' }.take(16) },
                label = { Text(stringResource(R.string.accounts_airtel_label)) },
                supportingText = { Text(stringResource(R.string.accounts_airtel_hint)) },
                isError = !AccountsInput.airtelValid(airtel),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.x3))
            Button(
                onClick = { onSave(absa, airtel.trim()) },
                enabled = AccountsInput.canSave(absa, airtel, state.isEdit),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.accounts_save)) }
            Spacer(Modifier.height(Spacing.x1))
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)) {
                Text(stringResource(if (state.isEdit) R.string.accounts_cancel else R.string.accounts_skip))
            }
        }
    }
}
