package com.vsulimov.resonance.player.notification

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.player.MediaMetadataExtras
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor

/**
 * Custom Media3 [MediaNotification.Provider] styling the playback notification to match
 * Resonance's Material 3 visual identity across Android 7 through Android 17.
 *
 * Applies Resonance's monochrome status-bar icon, active theme colorization, sanitized track
 * metadata, transport controls, custom session actions (such as Favorite toggle), and race-safe
 * asynchronous album artwork loading with a themed fallback emblem.
 *
 * @property context Service or application context used for resources and notification channels.
 * @property artworkFallback Generator and cache for the themed fallback cover art.
 * @property themeColorsProvider Provider returning the active [NotificationThemeColors].
 */
@UnstableApi
class ResonanceMediaNotificationProvider(
    private val context: Context,
    private val artworkFallback: NotificationArtworkFallback,
    private val themeColorsProvider: () -> NotificationThemeColors
) : MediaNotification.Provider {

    /** Constants identifying the Resonance media playback notification and channel. */
    companion object {
        /** Notification ID reserved for active media playback (distinct from download service ID 1002). */
        const val NOTIFICATION_ID = 1001

        /** Notification channel ID for music playback controls. */
        const val CHANNEL_ID = "resonance_playback_channel"

        /** Maximum number of actions supported by Android MediaStyle in compact notification view. */
        private const val MAX_COMPACT_ACTIONS = 3

        /** Prime multiplier used in [ArtworkRequestKey.hashCode]. */
        private const val HASH_MULTIPLIER = 31

        /** Log tag for notification provider diagnostics. */
        private const val TAG = "ResonanceMediaNotification"
    }

    private val mainExecutor: Executor = ContextCompat.getMainExecutor(context)
    private var pendingArtworkCallback: ArtworkLoadCallback? = null
    private var pendingArtworkFuture: ListenableFuture<Bitmap>? = null
    private var pendingArtworkKey: ArtworkRequestKey? = null
    private var registeredChannelName: String? = null
    private var registeredChannelDescription: String? = null

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        ensureNotificationChannel()

        val player = mediaSession.player
        val metadata = player.mediaMetadata
        val themeColors = themeColorsProvider()

        val unknownTitle = context.getString(R.string.unknown_title)
        val unknownArtist = context.getString(R.string.unknown_artist)
        val sanitizedTitle = metadata.title?.toString().sanitizeForUi(unknownTitle)
        val sanitizedArtist = metadata.artist?.toString().sanitizeForUi(unknownArtist)
        val showPlayButton = Util.shouldShowPlayButton(player)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_resonance)
            .setColor(themeColors.notificationColor)
            .setColorized(true)
            .setContentTitle(sanitizedTitle)
            .setContentText(sanitizedArtist)
            .setContentIntent(mediaSession.sessionActivity)
            .setDeleteIntent(actionFactory.createMediaActionPendingIntent(mediaSession, Player.COMMAND_STOP))
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(!showPlayButton)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)

        val compactActionIndices = addMediaActions(
            mediaSession = mediaSession,
            playerCommands = player.availableCommands,
            mediaButtonPreferences = mediaButtonPreferences,
            showPlayButton = showPlayButton,
            builder = builder,
            actionFactory = actionFactory
        )

        val mediaStyle = MediaStyleNotificationHelper.MediaStyle(mediaSession)
        if (compactActionIndices.isNotEmpty()) {
            mediaStyle.setShowActionsInCompactView(*compactActionIndices)
        }
        builder.setStyle(mediaStyle)

        attachArtwork(
            mediaSession = mediaSession,
            themeColors = themeColors,
            builder = builder,
            onNotificationChangedCallback = onNotificationChangedCallback
        )

        return MediaNotification(NOTIFICATION_ID, builder.build())
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        MediaNotification.Provider.NotificationChannelInfo(
            CHANNEL_ID,
            context.getString(R.string.playback_notification_channel_name)
        )

    /**
     * Discards and cancels any in-flight asynchronous artwork request to avoid posting stale updates
     * or continuing background work after service teardown.
     */
    fun release() {
        pendingArtworkCallback?.discard()
        pendingArtworkCallback = null
        pendingArtworkFuture?.cancel(false)
        pendingArtworkFuture = null
        pendingArtworkKey = null
    }

    /**
     * Ensures the dedicated low-importance playback notification channel exists and reflects
     * the current system/app locale, skipping redundant IPC calls when the labels have not changed.
     */
    private fun ensureNotificationChannel() {
        val channelName = context.getString(R.string.playback_notification_channel_name)
        val channelDescription = context.getString(R.string.playback_notification_channel_description)
        if ((registeredChannelName == channelName) && (registeredChannelDescription == channelDescription)) {
            return
        }

        val channel = NotificationChannelCompat.Builder(
            CHANNEL_ID,
            NotificationManagerCompat.IMPORTANCE_LOW
        )
            .setName(channelName)
            .setDescription(channelDescription)
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
        registeredChannelName = channelName
        registeredChannelDescription = channelDescription
    }

    /**
     * Adds transport controls (Previous, Play/Pause, Next) and enabled custom session buttons
     * (such as Favorite toggle) to [builder], returning the indices to display in compact view.
     */
    private fun addMediaActions(
        mediaSession: MediaSession,
        playerCommands: Player.Commands,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        showPlayButton: Boolean,
        builder: NotificationCompat.Builder,
        actionFactory: MediaNotification.ActionFactory
    ): IntArray {
        val compactIndices = ArrayList<Int>(MAX_COMPACT_ACTIONS)
        var actionIndex = 0

        val previousCommand = resolvePreviousCommand(playerCommands)
        if (previousCommand != null) {
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(context, R.drawable.ic_skip_previous),
                    context.getString(R.string.cd_skip_previous),
                    previousCommand
                )
            )
            compactIndices.add(actionIndex)
            actionIndex++
        }

        if (playerCommands.contains(Player.COMMAND_PLAY_PAUSE)) {
            val iconRes = if (showPlayButton) R.drawable.ic_play_arrow else R.drawable.ic_pause
            val titleRes = if (showPlayButton) R.string.cd_play else R.string.cd_pause
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(context, iconRes),
                    context.getString(titleRes),
                    Player.COMMAND_PLAY_PAUSE
                )
            )
            compactIndices.add(actionIndex)
            actionIndex++
        }

        val nextCommand = resolveNextCommand(playerCommands)
        if (nextCommand != null) {
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(context, R.drawable.ic_skip_next),
                    context.getString(R.string.cd_skip_next),
                    nextCommand
                )
            )
            compactIndices.add(actionIndex)
        }

        for (button in mediaButtonPreferences) {
            if (button.isEnabled && (button.sessionCommand != null)) {
                builder.addAction(
                    actionFactory.createCustomActionFromCustomCommandButton(mediaSession, button)
                )
            }
        }

        return compactIndices.take(MAX_COMPACT_ACTIONS).toIntArray()
    }

    /**
     * Attaches album artwork synchronously when already available, or sets the themed fallback
     * immediately and asynchronously refreshes the notification once the real cover finishes loading.
     */
    private fun attachArtwork(
        mediaSession: MediaSession,
        themeColors: NotificationThemeColors,
        builder: NotificationCompat.Builder,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ) {
        val metadata = mediaSession.player.mediaMetadata
        val nextArtworkKey = ArtworkRequestKey(
            coverArtId = metadata.extras?.getString(MediaMetadataExtras.EXTRA_COVER_ART_ID),
            artworkUri = metadata.artworkUri?.toString(),
            artworkDataRef = metadata.artworkData,
            themeColors = themeColors
        )

        pendingArtworkCallback?.discard()
        pendingArtworkCallback = null

        val currentFuture = pendingArtworkFuture
        val reusableFuture = if (
            (pendingArtworkKey == nextArtworkKey) &&
            (currentFuture != null) &&
            !currentFuture.isCancelled &&
            !currentFuture.isDone
        ) {
            currentFuture
        } else {
            currentFuture?.cancel(false)
            pendingArtworkFuture = null
            pendingArtworkKey = null
            null
        }

        val artworkFuture = reusableFuture ?: mediaSession.bitmapLoader.loadBitmapFromMetadata(metadata)

        if (artworkFuture == null) {
            builder.setLargeIcon(artworkFallback.getCached(themeColors))
            return
        }

        if (artworkFuture.isDone) {
            pendingArtworkFuture = null
            pendingArtworkKey = null
            val loadedBitmap = extractCompletedBitmap(artworkFuture) ?: artworkFallback.getCached(themeColors)
            builder.setLargeIcon(loadedBitmap)
            return
        }

        val fallbackBitmap = artworkFallback.getCached(themeColors)
        builder.setLargeIcon(fallbackBitmap)
        val callback = ArtworkLoadCallback(
            builder = builder,
            fallbackBitmap = fallbackBitmap,
            onNotificationChangedCallback = onNotificationChangedCallback,
            onRequestFinished = {
                if (pendingArtworkFuture === artworkFuture) {
                    pendingArtworkCallback = null
                    pendingArtworkFuture = null
                    pendingArtworkKey = null
                }
            }
        )
        pendingArtworkCallback = callback
        pendingArtworkFuture = artworkFuture
        pendingArtworkKey = nextArtworkKey
        Futures.addCallback(artworkFuture, callback, mainExecutor)
    }

    /**
     * Safely reads a completed bitmap future without propagating cancellation or execution exceptions.
     */
    private fun extractCompletedBitmap(future: ListenableFuture<Bitmap>): Bitmap? = try {
        Futures.getDone(future)?.takeUnless { it.isRecycled }
    } catch (_: CancellationException) {
        null
    } catch (e: Exception) {
        Log.w(TAG, "Failed to read completed notification artwork (${e::class.java.simpleName})")
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "Out of memory reading notification artwork (${e::class.java.simpleName})")
        null
    }

    /**
     * Resolves the available previous-track command from [playerCommands], or `null` if unavailable.
     */
    private fun resolvePreviousCommand(playerCommands: Player.Commands): Int? = when {
        playerCommands.contains(Player.COMMAND_SEEK_TO_PREVIOUS) -> Player.COMMAND_SEEK_TO_PREVIOUS

        playerCommands.contains(
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        ) -> Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM

        else -> null
    }

    /**
     * Resolves the available next-track command from [playerCommands], or `null` if unavailable.
     */
    private fun resolveNextCommand(playerCommands: Player.Commands): Int? = when {
        playerCommands.contains(Player.COMMAND_SEEK_TO_NEXT) -> Player.COMMAND_SEEK_TO_NEXT
        playerCommands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) -> Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
        else -> null
    }

    /**
     * O(1) identity key identifying an in-flight notification artwork request across repeated
     * notification rebuilds without hashing raw embedded image byte arrays on the main thread.
     */
    private class ArtworkRequestKey(
        private val coverArtId: String?,
        private val artworkUri: String?,
        private val artworkDataRef: ByteArray?,
        private val themeColors: NotificationThemeColors
    ) {

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ArtworkRequestKey) return false
            return (coverArtId == other.coverArtId) &&
                (artworkUri == other.artworkUri) &&
                (artworkDataRef === other.artworkDataRef) &&
                (themeColors == other.themeColors)
        }

        override fun hashCode(): Int {
            var result = coverArtId?.hashCode() ?: 0
            result = (HASH_MULTIPLIER * result) + (artworkUri?.hashCode() ?: 0)
            result = (HASH_MULTIPLIER * result) + System.identityHashCode(artworkDataRef)
            result = (HASH_MULTIPLIER * result) + themeColors.hashCode()
            return result
        }
    }

    /**
     * Race-safe [FutureCallback] that updates the notification's large icon only if this request
     * has not been superseded by a newer notification update or service teardown.
     */
    private class ArtworkLoadCallback(
        private val builder: NotificationCompat.Builder,
        private val fallbackBitmap: Bitmap?,
        private val onNotificationChangedCallback: MediaNotification.Provider.Callback,
        private val onRequestFinished: () -> Unit
    ) : FutureCallback<Bitmap> {

        private var isDiscarded = false

        /** Marks this callback as superseded so late completions do not overwrite newer notifications. */
        fun discard() {
            isDiscarded = true
        }

        override fun onSuccess(result: Bitmap?) {
            if (isDiscarded) return
            onRequestFinished()
            if ((result == null) || result.isRecycled || (result === fallbackBitmap)) return
            builder.setLargeIcon(result)
            onNotificationChangedCallback.onNotificationChanged(
                MediaNotification(NOTIFICATION_ID, builder.build())
            )
        }

        override fun onFailure(t: Throwable) {
            if (isDiscarded) return
            onRequestFinished()
            if (t is CancellationException) return
            Log.w(TAG, "Failed to load notification artwork (${t::class.java.simpleName})")
        }
    }
}
