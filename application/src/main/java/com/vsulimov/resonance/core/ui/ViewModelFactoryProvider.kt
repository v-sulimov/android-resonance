package com.vsulimov.resonance.core.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.vsulimov.resonance.ResonanceApplication
import com.vsulimov.resonance.core.di.AppContainer

/**
 * Extension to grab the [ResonanceApplication] from the Application context via [CreationExtras].
 *
 * @return The [ResonanceApplication] instance.
 * @throws IllegalStateException If the application instance is not a [ResonanceApplication].
 */
fun CreationExtras.resonanceApplication(): ResonanceApplication =
    (this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as? ResonanceApplication)
        ?: error("Application must be an instance of ResonanceApplication")

/**
 * Convenience property to access the [AppContainer] directly from [CreationExtras].
 *
 * @return The [AppContainer] provided by the application.
 */
val CreationExtras.appContainer: AppContainer
    get() = resonanceApplication().container

/**
 * Extension function to retrieve [AppContainer] from any [Context].
 *
 * @return The [AppContainer] instance associated with the application context.
 * @throws IllegalStateException If the application context is not a [ResonanceApplication].
 */
fun Context.getAppContainer(): AppContainer = (applicationContext as? ResonanceApplication)?.container
    ?: error("Application context must be an instance of ResonanceApplication")

/**
 * Helper composable to get the [AppContainer] anywhere in the UI tree without
 * needing to pass it down explicitly through parameters.
 *
 * @return The [AppContainer] instance from the current [LocalContext].
 */
@Composable
@ReadOnlyComposable
fun getAppContainer(): AppContainer = LocalContext.current.getAppContainer()
