// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.manage

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.prauga.pvot.designsystem.components.button.PvotIconButton
import com.prauga.pvot.designsystem.components.button.PvotIconButtonDefaults
import com.prauga.pvot.designsystem.components.list.PvotListRow
import org.prauga.documents.R
import org.prauga.documents.common.documentKind
import org.prauga.documents.common.formatFileSize
import org.prauga.documents.library.data.ManagedDocument

@Composable
internal fun DocumentListRow(
    managed: ManagedDocument,
    selected: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val document = managed.document
    PvotListRow(
        title = document.name,
        supportingText = formatFileSize(document.sizeBytes),
        selected = selected,
        leading = {
            Icon(
                painterResource(
                    if (selected) R.drawable.ic_check_circle_filled else R.drawable.ic_file_text
                ),
                contentDescription = null,
                tint =
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        documentKind(document.name, document.mimeType).color()
                    },
            )
        },
        trailing =
            if (!inSelectionMode) {
                {
                    PvotIconButton(
                        icon = painterResource(R.drawable.ic_more),
                        contentDescription =
                            stringResource(R.string.manage_document_actions, document.name),
                        onClick = onMore,
                        size = PvotIconButtonDefaults.SmallSize,
                    )
                }
            } else {
                null
            },
        onClick = onClick,
        onLongClick = onLongClick,
    )
}
