package com.vsulimov.resonance.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens

/** Minimum height of the sort sheet header row to preserve touch target clearance. */
private val HEADER_MIN_HEIGHT = 48.dp

/** Minimum height of each sort option row to satisfy Material 3 48dp touch targets. */
private val OPTION_ROW_MIN_HEIGHT = 48.dp

/** Maximum number of lines for sort option labels. */
private const val OPTION_LABEL_MAX_LINES = 2

/**
 * Immutable data model representing a selectable sorting criterion with a human-readable title resource.
 *
 * @param id Unique identifier or enum value for this sorting option.
 * @param labelResId String resource ID for the sorting option title.
 */
@Immutable
data class SortOption<T>(val id: T, @StringRes val labelResId: Int)

/**
 * Reusable Material 3 Modal Bottom Sheet for selecting sorting criteria and direction.
 *
 * @param options List of supported sorting criteria options.
 * @param selectedOption Active sorting option.
 * @param isAscending Active sorting direction flag (true for ascending, false for descending).
 * @param onOptionSelect Callback triggered when a sorting option is chosen.
 * @param onAscendingToggle Callback triggered when sorting direction is toggled.
 * @param onDismissRequest Callback triggered when closing the bottom sheet.
 * @param modifier The modifier to be applied to the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SortBottomSheet(
    options: List<SortOption<T>>,
    selectedOption: SortOption<T>,
    isAscending: Boolean,
    onOptionSelect: (SortOption<T>) -> Unit,
    onAscendingToggle: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isDismissed by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isDismissed) {
                isDismissed = true
                onDismissRequest()
            }
        },
        sheetState = sheetState,
        modifier = modifier
    ) {
        ConfigureBottomSheetSystemBars()

        val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
        val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = leftInset,
                    end = rightInset,
                    bottom = Dimens.paddingSmall
                )
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = HEADER_MIN_HEIGHT)
                    .padding(horizontal = Dimens.paddingMedium),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.sort_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                TextButton(onClick = onAscendingToggle) {
                    Icon(
                        imageVector = if (isAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(Dimens.paddingExtraSmall))
                    Text(
                        text = stringResource(if (isAscending) R.string.sort_ascending else R.string.sort_descending),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))
            HorizontalDivider(modifier = Modifier.padding(horizontal = Dimens.paddingMedium))
            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            Column(modifier = Modifier.selectableGroup()) {
                options.forEach { option ->
                    val isSelected = option.id == selectedOption.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = OPTION_ROW_MIN_HEIGHT)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!isDismissed) {
                                        isDismissed = true
                                        onOptionSelect(option)
                                        onDismissRequest()
                                    }
                                }
                            )
                            .padding(
                                horizontal = Dimens.paddingMedium,
                                vertical = Dimens.paddingSmall
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(Dimens.paddingMedium))
                        Text(
                            text = stringResource(option.labelResId),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = OPTION_LABEL_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
