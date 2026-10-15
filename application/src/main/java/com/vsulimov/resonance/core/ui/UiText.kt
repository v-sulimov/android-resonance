package com.vsulimov.resonance.core.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/**
 * Sealed class representing UI text backed by a localized string resource,
 * a plural string resource, or a dynamic string.
 */
@Immutable
sealed class UiText {

    /**
     * Represented by a string resource ID with optional format arguments.
     *
     * @property resId Android string resource identifier.
     * @property args Optional positional format arguments (nested [UiText] instances are resolved automatically).
     */
    @Immutable
    data class StringResource(@StringRes val resId: Int, val args: List<Any> = emptyList()) : UiText()

    /**
     * Represented by a plural string resource ID with quantity and optional format arguments.
     *
     * @property resId Android plurals resource identifier.
     * @property quantity Count used for pluralization rules.
     * @property args Optional positional format arguments (nested [UiText] instances are resolved automatically).
     */
    @Immutable
    data class PluralResource(@PluralsRes val resId: Int, val quantity: Int, val args: List<Any> = emptyList()) :
        UiText()

    /**
     * Represented by a raw dynamic string value.
     *
     * @property value Pre-formatted string value, typically from server metadata.
     */
    @Immutable
    data class DynamicString(val value: String) : UiText()

    /**
     * Resolves the string value within a Composable context using Android resources.
     *
     * @return Resolved string value.
     */
    @Composable
    @ReadOnlyComposable
    fun asString(): String = when (this) {
        is StringResource -> if (args.isEmpty()) {
            stringResource(resId)
        } else {
            stringResource(resId, *args.resolveComposable())
        }

        is PluralResource -> if (args.isEmpty()) {
            pluralStringResource(resId, quantity)
        } else {
            pluralStringResource(resId, quantity, *args.resolveComposable())
        }

        is DynamicString -> value
    }

    /**
     * Resolves the string value using an Android [Context].
     *
     * @param context Application or UI context.
     * @return Resolved string value.
     */
    fun asString(context: Context): String = when (this) {
        is StringResource -> if (args.isEmpty()) {
            context.getString(resId)
        } else {
            context.getString(resId, *args.resolveWithContext(context))
        }

        is PluralResource -> if (args.isEmpty()) {
            context.resources.getQuantityString(resId, quantity)
        } else {
            context.resources.getQuantityString(resId, quantity, *args.resolveWithContext(context))
        }

        is DynamicString -> value
    }

    /**
     * Resolves any nested [UiText] elements in this argument list within a Composable context.
     */
    @Composable
    @ReadOnlyComposable
    private fun List<Any>.resolveComposable(): Array<Any> = Array(size) { index ->
        val arg = this[index]
        if (arg is UiText) arg.asString() else arg
    }

    /**
     * Resolves any nested [UiText] elements in this argument list using the provided [context].
     */
    private fun List<Any>.resolveWithContext(context: Context): Array<Any> = Array(size) { index ->
        val arg = this[index]
        if (arg is UiText) arg.asString(context) else arg
    }
}
