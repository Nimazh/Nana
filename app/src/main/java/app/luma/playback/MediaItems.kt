package app.luma.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.luma.data.Track

fun Track.toMediaItem(): MediaItem {
    val u = Uri.parse(uri)
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(u)
        // The URI travels in request metadata because controllers strip localConfiguration.
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(u).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artworkUri?.let(Uri::parse))
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
}
