package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.model.UnlabelledUi
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * Spending still without a label, newest first: what the "what was this for?" notifications
 * would have asked, for when they are off or were ignored. Tapping one opens the picker.
 */
@Composable
fun UnlabelledScreen(
    state: UnlabelledUi,
    onBack: () -> Unit,
    onLabel: (String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "top") { PageTopBar(stringResource(R.string.unlabelled_title), onBack = onBack) }
        if (state.rows.isEmpty()) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Check, stringResource(R.string.unlabelled_empty_title), stringResource(R.string.unlabelled_empty_body))
            }
        } else {
            item(key = "intro") {
                Text(
                    stringResource(R.string.unlabelled_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1).widthIn(max = Spacing.maxContentWidth),
                )
            }
        }
        items(state.rows, key = { it.key }) { row ->
            TransactionRow(row, onClick = { onLabel(row.key) })
        }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}
