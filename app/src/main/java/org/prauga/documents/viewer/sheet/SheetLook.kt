// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.sheet

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit

internal class SheetLook(
    val background: Color,
    val text: Color,
    val headerBackground: Color,
    val headerText: Color,
    val grid: Color,
    val ink: Color,
    val paper: Color,
    val textSize: TextUnit,
    val cellPadding: Dp,
)
