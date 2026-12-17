// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.richtext

import androidx.compose.ui.graphics.Color

/** The colors a run's text is drawn against and picked from. */
internal class RunColors(
    val background: Color,
    val default: Color,
    val link: Color,
    val ink: Color,
    val paper: Color,
)
