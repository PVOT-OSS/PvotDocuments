// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.prauga.pvot.designsystem.components.PvotCard
import com.prauga.pvot.designsystem.components.PvotCardDefaults
import com.prauga.pvot.designsystem.components.button.PvotIconButton
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.R
import org.prauga.documents.common.documentKind
import org.prauga.documents.common.formatFileSize
import org.prauga.documents.library.data.ManagedDocument

/**
 * Keeps every action of the list row's overflow menu; in selection mode that corner button becomes
 * the selection mark instead.
 */
@Composable
internal fun DocumentGridCard(
    managed: ManagedDocument,
    selected: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val document = managed.document
    PvotCard(
        onClick = onClick,
        modifier = Modifier.width(dimensionResource(R.dimen.manage_grid_card_width)),
        colors =
            if (selected) {
                PvotCardDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                )
            } else {
                PvotCardDefaults.colors()
            },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(PvotSpacing.S),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GridCardCorner(
                documentName = document.name,
                selected = selected,
                inSelectionMode = inSelectionMode,
                onMore = onMore,
                modifier = Modifier.fillMaxWidth(),
            )
            Icon(
                painterResource(R.drawable.ic_file_text),
                contentDescription = null,
                tint = documentKind(document.name, document.mimeType).color(),
                modifier = Modifier.size(dimensionResource(R.dimen.manage_grid_icon_size)),
            )
            Text(
                text = document.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = PvotSpacing.XS),
            )
            Text(
                text = formatFileSize(document.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GridCardCorner(
    documentName: String,
    selected: Boolean,
    inSelectionMode: Boolean,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.End) {
        if (inSelectionMode) {
            Icon(
                painterResource(
                    if (selected) R.drawable.ic_check_circle_filled else R.drawable.ic_checkbox
                ),
                contentDescription = null,
                tint =
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                modifier = Modifier.size(dimensionResource(R.dimen.manage_grid_check_size)),
            )
        } else {
            PvotIconButton(
                icon = painterResource(R.drawable.ic_more),
                contentDescription = stringResource(R.string.manage_document_actions, documentName),
                onClick = onMore,
                size = dimensionResource(R.dimen.icon_button_compact),
            )
        }
    }
}
