// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.manage

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.prauga.pvot.designsystem.components.PvotBottomSheet
import com.prauga.pvot.designsystem.components.PvotDialog
import com.prauga.pvot.designsystem.components.PvotDialogAction
import com.prauga.pvot.designsystem.components.PvotDialogActionStyle
import com.prauga.pvot.designsystem.components.PvotSheetItem
import com.prauga.pvot.designsystem.components.textfield.PvotTextField
import org.prauga.documents.R
import org.prauga.documents.library.data.ManagedDocument

@Composable
internal fun RenameDialog(
    managed: ManagedDocument,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var newName by remember(managed) { mutableStateOf(managed.document.name) }
    PvotDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.manage_rename_title),
        content = {
            PvotTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        PvotDialogAction(
            label = stringResource(R.string.manage_rename_cancel),
            onClick = onDismiss,
        )
        PvotDialogAction(
            label = stringResource(R.string.manage_rename_save),
            style = PvotDialogActionStyle.Primary,
            enabled = newName.isNotBlank(),
            onClick = { onRename(newName.trim()) },
        )
    }
}

@Composable
internal fun NewFileNameDialog(
    type: NewFileType,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember(type) { mutableStateOf("") }
    PvotDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(type.titleRes),
        content = {
            PvotTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.manage_new_filename_placeholder),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        PvotDialogAction(
            label = stringResource(R.string.manage_new_cancel),
            onClick = onDismiss,
        )
        PvotDialogAction(
            label = stringResource(R.string.manage_new_create),
            style = PvotDialogActionStyle.Primary,
            onClick = { onCreate(name.trim()) },
        )
    }
}

@Composable
internal fun NewDocumentSheet(
    onDismiss: () -> Unit,
    onPickType: (NewFileType) -> Unit,
) {
    PvotBottomSheet(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.manage_new_document),
    ) {
        NewFileType.entries.forEach { type ->
            PvotSheetItem(
                title = stringResource(type.titleRes),
                icon = {
                    Icon(
                        painterResource(R.drawable.ic_file_text),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onDismiss()
                    onPickType(type)
                },
            )
        }
    }
}
