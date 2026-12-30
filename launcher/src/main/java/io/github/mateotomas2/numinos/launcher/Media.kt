package io.github.mateotomas2.numinos.launcher

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/** A photo or a video in a file of the chat. */
data class Media(val file: File) {

    val isVideo get() = file.extension == "mp4"
    val type get() = if (isVideo) "video/mp4" else "image/${if (file.extension == "jpg") "jpeg" else file.extension}"

    fun dataUrl() = "data:$type;base64,${Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)}"

    fun uri(context: Context): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    @Throws(IOException::class)
    fun copyTo(folder: File): Media {
        val copy = newFile(folder, file.extension)
        try {
            return Media(file.copyTo(copy))
        } catch (e: IOException) {
            copy.delete() // Half of it is no use.
            throw e
        }
    }

    /** Blocks. Null if the file can't be read. */
    fun thumbnail(size: Int): Bitmap? = try {
        if (isVideo) {
            MediaMetadataRetriever().run {
                setDataSource(file.path)
                getFrameAtTime(0).also { release() }
            }
        } else {
            decode(ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes())), size)
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** Blocks. */
    fun saveToGallery(context: Context) {
        val (shelf, folder) = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
        }
        val details = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "NuminOS ${file.name}")
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/NuminOS")
        }
        val place = context.contentResolver.insert(shelf, details) ?: throw IOException()
        (context.contentResolver.openOutputStream(place) ?: throw IOException()).use { to -> file.inputStream().use { it.copyTo(to) } }
    }

    companion object {
        /** Models shrink bigger photos anyway. */
        private const val PHOTO_SIZE = 1568

        fun newFile(folder: File, extension: String) = File(folder.apply { mkdirs() }, "${UUID.randomUUID()}.$extension")

        /** Copies a photo without its hidden details, such as where it was taken. Blocks. */
        fun importPhoto(context: Context, source: Uri, folder: File): Media {
            val photo = decode(ImageDecoder.createSource(context.contentResolver, source), PHOTO_SIZE)
            val file = newFile(folder, if (photo.hasAlpha()) "png" else "jpg")
            file.outputStream().use { photo.compress(if (photo.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, it) }
            return Media(file)
        }

        private fun decode(source: ImageDecoder.Source, size: Int) = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = size.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) {
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        }

        /** Copies a video at 480p, about 8 MB a minute, also without its hidden details. Call it on the main thread. */
        @OptIn(UnstableApi::class)
        suspend fun importVideo(context: Context, source: Uri, folder: File): Media = suspendCancellableCoroutine { waiting ->
            val target = newFile(folder, "mp4")
            val video = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(480))))
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.withAudioAndVideoFrom(listOf(video)))
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(1_000_000).build())
                        .build(),
                )
                .setMuxerFactory(InAppMp4Muxer.Factory { it.clear() })
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) = waiting.resume(Media(target))

                    override fun onError(composition: Composition, result: ExportResult, failure: ExportException) {
                        target.delete()
                        waiting.resumeWithException(IOException(failure))
                    }
                })
                .build()
            transformer.start(composition, target.path)
            waiting.invokeOnCancellation {
                transformer.cancel()
                target.delete()
            }
        }
    }
}
