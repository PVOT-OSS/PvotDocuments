// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.prauga.pvot.designsystem.components.button.PvotIconButton
import com.prauga.pvot.designsystem.components.button.PvotIconButtonDefaults
import com.prauga.pvot.designsystem.components.list.PvotListGroup
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.R

@Composable
internal fun SelectionToolbar(
    count: Int,
    onSelectAll: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotListGroup(modifier = modifier) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(PvotSpacing.L),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PvotSpacing.XS),
            ) {
                Text(
                    text = pluralStringResource(R.plurals.manage_selected_count, count, count),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                PvotIconButton(
                    icon = painterResource(R.drawable.ic_checkbox),
                    contentDescription = stringResource(R.string.manage_select_all),
                    onClick = onSelectAll,
                    size = PvotIconButtonDefaults.SmallSize,
                )
                PvotIconButton(
                    icon = painterResource(R.drawable.ic_share),
                    contentDescription = stringResource(R.string.manage_share_selected),
                    onClick = onShare,
                    size = PvotIconButtonDefaults.SmallSize,
                )
                PvotIconButton(
                    icon = painterResource(R.drawable.ic_trash),
                    contentDescription = stringResource(R.string.manage_delete_selected),
                    onClick = onDelete,
                    size = PvotIconButtonDefaults.SmallSize,
                )
                PvotIconButton(
                    icon = painterResource(R.drawable.ic_x),
                    contentDescription = stringResource(R.string.manage_cancel_selection),
                    onClick = onCancel,
                    size = PvotIconButtonDefaults.SmallSize,
                )
            }
        }
    }
}
