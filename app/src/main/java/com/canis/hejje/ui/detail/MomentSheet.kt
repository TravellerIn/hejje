package com.canis.hejje.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.domain.Moment
import com.canis.hejje.domain.Moments
import com.canis.hejje.ui.components.HejjeIcons
import com.canis.hejje.ui.components.MomentIcons
import com.canis.hejje.ui.components.Pick
import com.canis.hejje.ui.components.ScreenPadding

/**
 * What a moment was, or a parked stop ([moment] is null then): one of the kinds, one of the user's own words from
 * before ([own]), or a new word, which is among them the next time. With it the place's name and a note.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MomentSheet(
    moment: Moment?, whenWhere: String, own: List<String>, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null,
    onSave: (kind: String, name: String, note: String) -> Unit,
) {
    var kind by rememberSaveable { mutableStateOf(moment?.kind.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(moment?.name.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(moment?.note.orEmpty()) }
    var other by rememberSaveable { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    // A word chosen before keeps its pill, also while it is the only moment with it.
    val words = remember(own, moment) { (listOfNotNull(moment?.kind?.takeIf { it.isNotEmpty() && it !in Moments.KINDS }) + own).distinctBy { it.lowercase() } }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.background) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = ScreenPadding).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.moment_what), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(whenWhere, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in Moments.KINDS + words) Pick(
                    selected = !other && kind == k, onClick = { other = false; kind = if (kind == k && !other) Moments.UNSAID else k },
                    label = { Text(MomentIcons.label(k)) }, leadingIcon = { Icon(MomentIcons.of(k), null, Modifier.size(20.dp)) },
                )
                Pick(
                    selected = other, onClick = { other = !other; kind = Moments.UNSAID }, label = { Text(stringResource(R.string.moment_other)) },
                    leadingIcon = { Icon(HejjeIcons.Plus, null, Modifier.size(20.dp)) },
                )
            }
            if (other) {
                OutlinedTextField(
                    kind, { kind = it.take(Moments.MAX_KIND) }, Modifier.fillMaxWidth().padding(top = 16.dp).focusRequester(field), singleLine = true,
                    label = { Text(stringResource(R.string.moment_own_word)) }, supportingText = { Text(stringResource(R.string.moment_own_note)) },
                )
                LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
            }
            OutlinedTextField(name, { name = it.take(Moments.MAX_NAME) }, Modifier.fillMaxWidth().padding(top = 16.dp), singleLine = true, label = { Text(stringResource(R.string.food_name_hint)) })
            OutlinedTextField(note, { note = it.take(Moments.MAX_NOTE) }, Modifier.fillMaxWidth().padding(top = 8.dp), maxLines = 5, label = { Text(stringResource(R.string.detail_note_hint)) })
            Text(stringResource(R.string.moment_private), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.moment_delete), color = colors.error) }
                Spacer(Modifier.weight(1f))
                TextButton(onDismiss) { Text(stringResource(R.string.action_cancel), color = colors.onSurfaceVariant) }
                // A moment may stay unsaid; a stop is only worth keeping once something was said.
                Button({ onSave(kind.trim(), name.trim(), note.trim()) }, Modifier.heightIn(min = 48.dp), enabled = if (other) kind.isNotBlank() else moment != null || kind.isNotBlank() || name.isNotBlank() || note.isNotBlank()) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}
