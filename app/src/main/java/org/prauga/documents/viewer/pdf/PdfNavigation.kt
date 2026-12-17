// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.prauga.pvot.designsystem.components.PvotBottomSheet
import com.prauga.pvot.designsystem.components.PvotDialog
import com.prauga.pvot.designsystem.components.PvotDialogAction
import com.prauga.pvot.designsystem.components.PvotDialogActionStyle
import com.prauga.pvot.designsystem.components.PvotSheetItem
import com.prauga.pvot.designsystem.components.list.PvotSwitchRow
import com.prauga.pvot.designsystem.components.pvotGlassSurface
import com.prauga.pvot.designsystem.components.textfield.PvotTextField
import com.prauga.pvot.designsystem.effects.LocalPvotGlassBackdrop
import com.prauga.pvot.designsystem.effects.PvotGlassDefaults
import com.prauga.pvot.designsystem.effects.PvotGlassMaterial
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.R

/** Thick glass for the same reason as [PdfSearchBar]: it sits over white pages. */
@Composable
fun PdfPageIndicator(
    state: PdfNavigationState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val page = state.currentPage + 1
    val description =
        stringResource(R.string.viewer_pdf_page_indicator_description, page, state.pageCount)
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(
                        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                    )
                )
                .padding(PvotSpacing.M),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.pvotGlassSurface(
                        backdrop = LocalPvotGlassBackdrop.current,
                        style = PvotGlassDefaults.materialStyle(PvotGlassMaterial.Thick),
                        onClick = onClick,
                    )
                    .semantics { contentDescription = description }
                    .padding(horizontal = PvotSpacing.L, vertical = PvotSpacing.S)
        ) {
            Text(
                text = stringResource(R.string.viewer_pdf_page_indicator, page, state.pageCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun GoToPageDialog(
    state: PdfNavigationState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember { mutableStateOf("") }
    val target = text.toIntOrNull()?.takeIf { it in 1..state.pageCount }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    fun go() {
        val page = target ?: return
        state.goToPage(page - 1)
        onDismiss()
    }

    PvotDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.viewer_pdf_go_to_title),
        modifier = modifier,
        content = {
            PvotTextField(
                value = text,
                onValueChange = { new -> text = new.filter(Char::isDigit).take(MAX_PAGE_DIGITS) },
                placeholder = stringResource(R.string.viewer_pdf_go_to_hint, state.pageCount),
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        },
    ) {
        PvotDialogAction(label = stringResource(R.string.viewer_pdf_cancel), onClick = onDismiss)
        PvotDialogAction(
            label = stringResource(R.string.viewer_pdf_go_to_action),
            style = PvotDialogActionStyle.Primary,
            enabled = target != null,
            onClick = ::go,
        )
    }
}

private const val MAX_PAGE_DIGITS = 6

@Composable
fun PdfContentsSheet(
    state: PdfNavigationState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotBottomSheet(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.viewer_pdf_contents),
        modifier = modifier,
    ) {
        state.outline.forEach { entry ->
            PvotSheetItem(
                title = entry.title,
                subtitle = stringResource(R.string.viewer_pdf_contents_page, entry.pageIndex + 1),
                onClick = {
                    state.goToPage(entry.pageIndex)
                    onDismiss()
                },
                modifier =
                    Modifier.padding(
                        start = PvotSpacing.L * entry.depth.coerceAtMost(MAX_INDENT_LEVELS)
                    ),
            )
        }
    }
}

/** Deeper levels stop indenting, so a deeply nested outline doesn't squeeze titles to nothing. */
private const val MAX_INDENT_LEVELS = 3

@Composable
fun PdfViewOptionsSheet(
    darkPages: Boolean,
    onDarkPagesChange: (Boolean) -> Unit,
    onPages: () -> Unit,
    onGoToPage: () -> Unit,
    onOpenElsewhere: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotBottomSheet(visible = true, onDismissRequest = onDismiss, modifier = modifier) {
        PvotSheetItem(
            title = stringResource(R.string.viewer_pdf_pages),
            subtitle = stringResource(R.string.viewer_pdf_pages_summary),
            icon = { Icon(painterResource(R.drawable.ic_layout_grid), contentDescription = null) },
            onClick = {
                onDismiss()
                onPages()
            },
        )
        PvotSheetItem(
            title = stringResource(R.string.viewer_pdf_go_to_title),
            subtitle = stringResource(R.string.viewer_pdf_go_to_summary),
            icon = { Icon(painterResource(R.drawable.ic_arrow_right), contentDescription = null) },
            onClick = {
                onDismiss()
                onGoToPage()
            },
        )
        PvotSheetItem(
            title = stringResource(R.string.viewer_open_elsewhere),
            subtitle = stringResource(R.string.viewer_open_elsewhere_summary),
            icon = {
                Icon(painterResource(R.drawable.ic_external_link), contentDescription = null)
            },
            onClick = {
                onDismiss()
                onOpenElsewhere()
            },
        )
        PvotSwitchRow(
            title = stringResource(R.string.viewer_pdf_dark_pages),
            summary = stringResource(R.string.viewer_pdf_dark_pages_summary),
            checked = darkPages,
            onCheckedChange = onDarkPagesChange,
            icon = { Icon(painterResource(R.drawable.ic_moon), contentDescription = null) },
        )
    }
}
