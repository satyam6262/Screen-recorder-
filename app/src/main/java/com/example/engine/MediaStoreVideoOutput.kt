package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.FileDescriptor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaStoreVideoOutput private constructor(
    private val context: Context,
    val uri: Uri,
    private val pfd: ParcelFileDescriptor,
) {
    private var closed = false

    val fileDescriptor: FileDescriptor
        get() = pfd.fileDescriptor

    fun finalizeRecording() {
        closeDescriptor()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.IS_PENDING, 0)
        }
        runCatching {
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun abortAndDelete() {
        closeDescriptor()
        runCatching {
            context.contentResolver.delete(uri, null, null)
        }
    }

    private fun closeDescriptor() {
        if (!closed) {
            closed = true
            runCatching { pfd.close() }
        }
    }

    companion object {
        const val RELATIVE_MOVIE_PATH = "Movies/MyScreenRecorder"

        fun create(context: Context): MediaStoreVideoOutput {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "ScreenRecording_$timestamp.mp4"

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_MOVIE_PATH)
                put(MediaStore.Video.Media.IS_PENDING, 1)
                put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000L)
                put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Unable to create MediaStore video entry.")

            val pfd = try {
                resolver.openFileDescriptor(uri, "rw")
                    ?: throw IllegalStateException("Unable to open video output descriptor.")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }

            return MediaStoreVideoOutput(context.applicationContext, uri, pfd)
        }
    }
}
