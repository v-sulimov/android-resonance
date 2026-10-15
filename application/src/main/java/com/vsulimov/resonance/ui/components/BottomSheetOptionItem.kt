package com.vsulimov.resonance.ui.components

import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/** Opacity applied to header dividers inside modal option bottom sheets. */
internal const val BOTTOM_SHEET_DIVIDER_ALPHA = 0.5f

/** Maximum number of lines for action labels inside modal option bottom sheets. */
private const val OPTION_LABEL_MAX_LINES = 2

/**
 * Single action row shared across entity option modal bottom sheets.
 *
 * @param label Localized action title.
 * @param icon Leading vector icon.
 * @param onClick Callback invoked when the row is clicked.
 * @param modifier The modifier to be applied to the list item.
 * @param colors Color configuration for the [ListItem].
 * @param iconTint Optional explicit tint applied to the leading icon.
 * @param textColor Explicit color applied to the action label.
 * @param fontWeight Optional font weight applied to the action label.
 */
@Composable
internal fun BottomSheetOptionItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: ListItemColors = ListItemDefaults.colors(containerColor = Color.Transparent),
    iconTint: Color? = null,
    textColor: Color = Color.Unspecified,
    fontWeight: FontWeight? = null
) {
    ListItem(
        onClick = onClick,
        modifier = modifier,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint ?: LocalContentColor.current
            )
        },
        colors = colors
    ) {
        Text(
            text = label,
            color = textColor,
            fontWeight = fontWeight,
            maxLines = OPTION_LABEL_MAX_LINES,
            overflow = TextOverflow.Ellipsis
        )
    }
}
