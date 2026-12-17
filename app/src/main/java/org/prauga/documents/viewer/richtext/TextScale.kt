// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.richtext

import androidx.compose.ui.unit.TextUnit

/**
 * What a paragraph's text is measured against: the document's own body size in points, and the
 * on-screen size it maps to, so a 16pt heading in an 11pt document is drawn 16/11 as big.
 */
internal class TextScale(val bodyPt: Float, val bodySize: TextUnit)
