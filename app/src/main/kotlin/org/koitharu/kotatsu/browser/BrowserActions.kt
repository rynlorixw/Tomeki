package org.koitharu.kotatsu.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

@Composable
internal fun BookActions(
    saved: Boolean, saving: Boolean, resume: Boolean, available: Boolean?,
    add: () -> Unit, read: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        val narrow = maxWidth < 312.dp || LocalDensity.current.fontScale > 1.2f
        val addButton: @Composable (Modifier) -> Unit = { modifier ->
            TextButton(
                onClick = add, enabled = !saving,
                modifier = modifier.heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) {
                if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(painterResource(if (saved) R.drawable.ic_bookmark_checked else R.drawable.ic_bookmark_added),
                    null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (saved) R.string.tmk_in_library else R.string.tomeki_add_to_library))
            }
        }
        val readButton: @Composable (Modifier) -> Unit = { modifier ->
            if (available == false) {
                Text(stringResource(R.string.tmk_no_chapters), modifier.padding(8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Button(onClick = read, modifier = modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)) {
                    Text(stringResource(when {
                        resume -> R.string.tmk_continue_reading
                        available == null -> R.string.tmk_check_chapters
                        else -> R.string.tmk_read_first
                    }))
                }
            }
        }
        Surface(
            shape = if (narrow) RoundedCornerShape(24.dp) else CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.widthIn(max = 460.dp), shadowElevation = 2.dp,
        ) {
            if (narrow) Column(Modifier.padding(6.dp)) {
                addButton(Modifier.fillMaxWidth())
                readButton(Modifier.fillMaxWidth())
            } else Row(Modifier.padding(5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                addButton(Modifier.weight(1f))
                readButton(Modifier.weight(1f))
            }
        }
    }
}

internal enum class PageCommand { FORWARD, RELOAD, PIN, RECENT, READER, IDENTIFY, AUTO, ADS, EXTERNAL, SHARE, COPY, FIND }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageMenu(
    privateMode: Boolean, pinned: Boolean, loading: Boolean, forward: Boolean, automatic: Boolean,
    blocking: Boolean, dismiss: () -> Unit, run: (PageCommand) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            @Composable fun item(command: PageCommand, icon: Int, label: Int, selected: Boolean? = null) {
                DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = {
                    Icon(painterResource(icon), null, Modifier.size(22.dp))
                }, trailingIcon = if (selected != null) {
                    { Switch(checked = selected, onCheckedChange = null) }
                } else null, onClick = { dismiss(); run(command) })
            }
            if (forward) item(PageCommand.FORWARD, R.drawable.ic_arrow_forward, R.string.tmk_forward)
            if (loading) item(PageCommand.RELOAD, R.drawable.ic_stop, R.string.tmk_stop)
            else item(PageCommand.RELOAD, R.drawable.ic_sync, R.string.smart_reload)
            item(PageCommand.FIND, R.drawable.ic_search, R.string.tmk_find)
            if (!privateMode) {
                item(PageCommand.PIN, if (pinned) R.drawable.ic_bookmark_checked else R.drawable.ic_bookmark,
                    if (pinned) R.string.smart_unpin else R.string.smart_pin)
                item(PageCommand.RECENT, R.drawable.ic_history, R.string.smart_recent)
            }
            HorizontalDivider()
            item(PageCommand.IDENTIFY, R.drawable.ic_library_normal, R.string.tmk_recognize)
            item(PageCommand.READER, R.drawable.ic_menu_book, R.string.smart_reader)
            item(PageCommand.AUTO, R.drawable.ic_menu_book, R.string.smart_auto, automatic)
            item(PageCommand.ADS, R.drawable.ic_shield, R.string.smart_ads, blocking)
            HorizontalDivider()
            if (!privateMode) {
                item(PageCommand.SHARE, R.drawable.ic_share, R.string.share)
                item(PageCommand.COPY, R.drawable.ic_content_copy, R.string.tmk_copy_link)
            }
            item(PageCommand.EXTERNAL, R.drawable.ic_open_external, R.string.open_in_browser)
        }
    }
}
